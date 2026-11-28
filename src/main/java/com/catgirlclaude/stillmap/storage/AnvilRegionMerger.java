package com.catgirlclaude.stillmap.storage;

import com.catgirlclaude.stillmap.config.MergeConflictPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.DeflaterOutputStream;

/**
 * Pure-Java Anvil {@code .mca} region reader, writer, and merger.
 * <p>
 * Operates on raw compressed chunk payloads inside {@code r.<rx>.<rz>.mca} files so chunks from
 * multiple Bobby caches or server captures can be combined safely at per-chunk granularity without
 * modifying any source files or creating empty regions between sparse islands.
 */
public final class AnvilRegionMerger {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/RegionMerger");
	public static final int SECTOR_BYTES = 4096;
	public static final int HEADER_BYTES = 8192;
	public static final byte COMPRESSION_ZLIB = 2;

	private AnvilRegionMerger() {
	}

	/**
	 * Raw compressed chunk payload ready for Anvil storage.
	 *
	 * @param compressionType Anvil compression type byte (1=GZip, 2=Zlib, 3=None, 4=LZ4)
	 * @param compressedData  compressed NBT payload bytes (excluding the 5-byte length+type prefix)
	 * @param timestampSeconds Unix timestamp in seconds stored in the region header
	 */
	public record RawChunkPayload(byte compressionType, byte[] compressedData, int timestampSeconds) {
		public static RawChunkPayload compressZlib(byte[] uncompressedNbt, int timestampSeconds) throws IOException {
			ByteArrayOutputStream baos = new ByteArrayOutputStream();
			try (DeflaterOutputStream dos = new DeflaterOutputStream(baos)) {
				dos.write(uncompressedNbt);
			}
			return new RawChunkPayload(COMPRESSION_ZLIB, baos.toByteArray(), timestampSeconds);
		}
	}

	public record MergeStats(int chunksWritten, int chunksSkippedDuplicate, int chunksOverwritten, int regionsTouched) {
	}

	/**
	 * Reads all valid raw chunk payloads from an existing {@code .mca} file into a map keyed by local slot index (0..1023).
	 * Corrupted entries are skipped safely.
	 */
	public static Map<Integer, RawChunkPayload> readRegionPayloads(Path regionFile) {
		Map<Integer, RawChunkPayload> result = new HashMap<>();
		if (regionFile == null || !Files.isRegularFile(regionFile)) {
			return result;
		}
		long fileSize;
		try {
			fileSize = Files.size(regionFile);
		} catch (IOException e) {
			LOGGER.warn("Cannot read size of {}: {}", regionFile, e.getMessage());
			return result;
		}
		if (fileSize < HEADER_BYTES) {
			return result;
		}

		try (FileChannel channel = FileChannel.open(regionFile, StandardOpenOption.READ)) {
			ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES);
			if (!readFully(channel, header, 0)) {
				return result;
			}
			header.flip();

			ByteBuffer prefix = ByteBuffer.allocate(5);
			for (int slot = 0; slot < 1024; slot++) {
				int location = header.getInt(slot * 4);
				if (location == 0) {
					continue;
				}
				int sectorOffset = (location >>> 8) & 0xFFFFFF;
				int sectorCount = location & 0xFF;
				if (sectorOffset < 2 || sectorCount == 0) {
					continue;
				}

				long byteOffset = (long) sectorOffset * SECTOR_BYTES;
				if (byteOffset + 5 > fileSize) {
					LOGGER.warn("Skipping out-of-bounds chunk slot {} in {}", slot, regionFile.getFileName());
					continue;
				}

				prefix.clear();
				if (!readFully(channel, prefix, byteOffset)) {
					continue;
				}
				prefix.flip();
				int declaredLength = prefix.getInt();
				byte compressionType = prefix.get();

				// Bit 7 set means external .mcc file; skip if external file missing or handle gracefully
				if ((compressionType & 0x80) != 0) {
					LOGGER.warn("Skipping external-stream chunk slot {} in {} (not inline in .mca)", slot, regionFile.getFileName());
					continue;
				}

				int payloadLen = declaredLength - 1;
				if (payloadLen <= 0 || byteOffset + 5L + payloadLen > fileSize) {
					LOGGER.warn("Skipping corrupted chunk length {} at slot {} in {}", declaredLength, slot, regionFile.getFileName());
					continue;
				}

				ByteBuffer dataBuf = ByteBuffer.allocate(payloadLen);
				if (!readFully(channel, dataBuf, byteOffset + 5L)) {
					continue;
				}
				int timestamp = header.getInt(4096 + slot * 4);
				result.put(slot, new RawChunkPayload(compressionType, dataBuf.array(), timestamp));
			}
		} catch (IOException e) {
			LOGGER.warn("Error reading region file {}: {}", regionFile, e.getMessage());
		}

		return result;
	}

	/**
	 * Writes a complete, compact Anvil {@code .mca} file atomically from a map of slot index (0..1023) to payload.
	 * If {@code payloads} is empty, no file is created.
	 */
	public static void writeRegionPayloads(Path targetRegionFile, Map<Integer, RawChunkPayload> payloads) throws IOException {
		if (payloads == null || payloads.isEmpty()) {
			return;
		}
		Path parent = targetRegionFile.getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}

		ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES);
		ByteArrayOutputStream sectorStream = new ByteArrayOutputStream();
		int nextSector = 2;

		for (Map.Entry<Integer, RawChunkPayload> entry : payloads.entrySet()) {
			int slot = entry.getKey();
			if (slot < 0 || slot >= 1024) {
				continue;
			}
			RawChunkPayload payload = entry.getValue();
			int recordBytes = 4 + 1 + payload.compressedData().length;
			int sectorsNeeded = (recordBytes + SECTOR_BYTES - 1) / SECTOR_BYTES;
			if (sectorsNeeded > 255) {
				LOGGER.warn("Chunk at slot {} exceeds max inline Anvil size (255 sectors); skipping.", slot);
				continue;
			}

			int location = ((nextSector & 0xFFFFFF) << 8) | (sectorsNeeded & 0xFF);
			header.putInt(slot * 4, location);
			header.putInt(4096 + slot * 4, payload.timestampSeconds());

			// Write 4-byte length (1 + compressedData.length), 1-byte compression type, payload, and zero padding to sector boundary
			int declaredLength = 1 + payload.compressedData().length;
			ByteBuffer prefix = ByteBuffer.allocate(5);
			prefix.putInt(declaredLength);
			prefix.put(payload.compressionType());
			sectorStream.write(prefix.array());
			sectorStream.write(payload.compressedData());

			int padding = (sectorsNeeded * SECTOR_BYTES) - recordBytes;
			if (padding > 0) {
				sectorStream.write(new byte[padding]);
			}
			nextSector += sectorsNeeded;
		}

		Path tempFile = targetRegionFile.resolveSibling(targetRegionFile.getFileName() + ".tmp");
		try (FileChannel out = FileChannel.open(tempFile,
				StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
			header.rewind();
			while (header.hasRemaining()) {
				out.write(header);
			}
			ByteBuffer body = ByteBuffer.wrap(sectorStream.toByteArray());
			while (body.hasRemaining()) {
				out.write(body);
			}
			out.force(true);
		}

		try {
			Files.move(tempFile, targetRegionFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException atomicFallback) {
			Files.move(tempFile, targetRegionFile, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	/**
	 * Merges a batch of chunks (keyed by {@link ChunkCoord}) into a target region directory.
	 * Only region files that receive at least one chunk are created or updated.
	 */
	public static MergeStats mergeChunksIntoDirectory(
			Path targetRegionDir,
			Map<ChunkCoord, RawChunkPayload> incomingChunks,
			MergeConflictPolicy conflictPolicy
	) throws IOException {
		if (incomingChunks == null || incomingChunks.isEmpty()) {
			return new MergeStats(0, 0, 0, 0);
		}

		Map<RegionCoord, Map<Integer, RawChunkPayload>> groupedByRegion = new HashMap<>();
		for (Map.Entry<ChunkCoord, RawChunkPayload> entry : incomingChunks.entrySet()) {
			ChunkCoord coord = entry.getKey();
			RegionCoord region = coord.region();
			int slot = (coord.localX() & 31) | ((coord.localZ() & 31) << 5);
			groupedByRegion.computeIfAbsent(region, ignored -> new HashMap<>()).put(slot, entry.getValue());
		}

		int written = 0;
		int skipped = 0;
		int overwritten = 0;
		int regionsTouched = 0;

		for (Map.Entry<RegionCoord, Map<Integer, RawChunkPayload>> regionEntry : groupedByRegion.entrySet()) {
			RegionCoord region = regionEntry.getKey();
			Path regionFile = targetRegionDir.resolve(region.fileName());
			Map<Integer, RawChunkPayload> merged = Files.isRegularFile(regionFile)
					? readRegionPayloads(regionFile)
					: new HashMap<>();

			boolean modified = false;
			for (Map.Entry<Integer, RawChunkPayload> slotEntry : regionEntry.getValue().entrySet()) {
				int slot = slotEntry.getKey();
				RawChunkPayload incoming = slotEntry.getValue();
				boolean existed = merged.containsKey(slot);

				if (existed && conflictPolicy == MergeConflictPolicy.KEEP_EXISTING) {
					skipped++;
					continue;
				}

				merged.put(slot, incoming);
				modified = true;
				if (existed) {
					overwritten++;
				} else {
					written++;
				}
			}

			if (modified && !merged.isEmpty()) {
				writeRegionPayloads(regionFile, merged);
				regionsTouched++;
			}
		}

		return new MergeStats(written, skipped, overwritten, regionsTouched);
	}

	/**
	 * Merges all {@code .mca} files from {@code sourceRegionDir} into {@code targetRegionDir}
	 * without modifying {@code sourceRegionDir}.
	 */
	public static MergeStats mergeRegionDirectory(
			Path sourceRegionDir,
			Path targetRegionDir,
			MergeConflictPolicy conflictPolicy
	) throws IOException {
		if (sourceRegionDir == null || !Files.isDirectory(sourceRegionDir)) {
			return new MergeStats(0, 0, 0, 0);
		}
		int written = 0;
		int skipped = 0;
		int overwritten = 0;
		int regionsTouched = 0;

		try (var stream = Files.list(sourceRegionDir)) {
			for (Path sourceFile : (Iterable<Path>) stream::iterator) {
				if (!Files.isRegularFile(sourceFile)) {
					continue;
				}
				var maybeRegion = RegionCoord.parsePath(sourceFile);
				if (maybeRegion.isEmpty()) {
					continue;
				}
				Map<Integer, RawChunkPayload> incoming = readRegionPayloads(sourceFile);
				if (incoming.isEmpty()) {
					continue;
				}
				Path targetFile = targetRegionDir.resolve(maybeRegion.get().fileName());
				if (!Files.exists(targetFile)) {
					// Fast path: direct copy preserves original file untouched and avoids re-packing
					Files.createDirectories(targetRegionDir);
					Files.copy(sourceFile, targetFile, StandardCopyOption.COPY_ATTRIBUTES);
					written += incoming.size();
					regionsTouched++;
				} else {
					Map<Integer, RawChunkPayload> existing = readRegionPayloads(targetFile);
					boolean modified = false;
					for (Map.Entry<Integer, RawChunkPayload> entry : incoming.entrySet()) {
						int slot = entry.getKey();
						boolean existed = existing.containsKey(slot);
						if (existed && conflictPolicy == MergeConflictPolicy.KEEP_EXISTING) {
							skipped++;
							continue;
						}
						existing.put(slot, entry.getValue());
						modified = true;
						if (existed) {
							overwritten++;
						} else {
							written++;
						}
					}
					if (modified && !existing.isEmpty()) {
						writeRegionPayloads(targetFile, existing);
						regionsTouched++;
					}
				}
			}
		}

		return new MergeStats(written, skipped, overwritten, regionsTouched);
	}

	private static boolean readFully(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
		long pos = position;
		while (buffer.hasRemaining()) {
			int read = channel.read(buffer, pos);
			if (read < 0) {
				return false;
			}
			pos += read;
		}
		return true;
	}
}
