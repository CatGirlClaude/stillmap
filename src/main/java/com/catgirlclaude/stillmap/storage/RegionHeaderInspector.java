package com.catgirlclaude.stillmap.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Reads only the 8 KiB Anvil header (4 KiB location table + 4 KiB timestamp table) of {@code .mca}
 * region files to quickly discover present chunks without decompressing any NBT payloads.
 * <p>
 * Corrupted, empty, or truncated region files are skipped with a warning instead of throwing.
 */
public final class RegionHeaderInspector {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/Storage");
	public static final int HEADER_BYTES = 8192;
	public static final int SECTOR_BYTES = 4096;
	public static final int CHUNKS_PER_REGION = 1024;

	private RegionHeaderInspector() {
	}

	public record RegionScanResult(
			RegionCoord region,
			Set<Long> packedChunkCoords,
			Map<Long, Integer> timestamps,
			boolean validHeader,
			long fileSizeBytes
	) {
		public int chunkCount() {
			return packedChunkCoords.size();
		}
	}

	public record DirectoryScanSummary(
			int regionFileCount,
			int validRegionCount,
			int corruptedRegionCount,
			Set<Long> packedRegions,
			Set<Long> packedChunks,
			long totalBytes,
			long lastModifiedMillis
	) {
	}

	/**
	 * Inspects a single {@code r.<rx>.<rz>.mca} file header.
	 */
	public static Optional<RegionScanResult> inspectRegionFile(Path regionFile) {
		Optional<RegionCoord> maybeCoord = RegionCoord.parsePath(regionFile);
		if (maybeCoord.isEmpty()) {
			return Optional.empty();
		}
		RegionCoord region = maybeCoord.get();
		Set<Long> chunks = new HashSet<>();
		Map<Long, Integer> timestamps = new HashMap<>();

		long size;
		try {
			size = Files.size(regionFile);
		} catch (IOException e) {
			LOGGER.warn("Unable to stat region file {}: {}", regionFile, e.getMessage());
			return Optional.of(new RegionScanResult(region, chunks, timestamps, false, 0L));
		}

		if (size < HEADER_BYTES) {
			if (size > 0) {
				LOGGER.warn("Region file {} is truncated ({} bytes < {}); skipping.", regionFile, size, HEADER_BYTES);
			}
			return Optional.of(new RegionScanResult(region, chunks, timestamps, false, size));
		}

		ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES);
		try (FileChannel channel = FileChannel.open(regionFile, StandardOpenOption.READ)) {
			while (header.hasRemaining()) {
				int read = channel.read(header);
				if (read < 0) {
					break;
				}
			}
		} catch (IOException e) {
			LOGGER.warn("Failed to read Anvil header from {}: {}", regionFile, e.getMessage());
			return Optional.of(new RegionScanResult(region, chunks, timestamps, false, size));
		}

		if (header.position() < HEADER_BYTES) {
			LOGGER.warn("Short read on Anvil header from {}; skipping.", regionFile);
			return Optional.of(new RegionScanResult(region, chunks, timestamps, false, size));
		}

		header.flip();
		long totalSectors = (size + SECTOR_BYTES - 1) / SECTOR_BYTES;
		int baseX = region.minChunkX();
		int baseZ = region.minChunkZ();

		for (int i = 0; i < CHUNKS_PER_REGION; i++) {
			int location = header.getInt(i * 4);
			if (location == 0) {
				continue;
			}
			int sectorOffset = (location >>> 8) & 0xFFFFFF;
			int sectorCount = location & 0xFF;
			if (sectorOffset < 2 || sectorCount == 0) {
				continue;
			}
			// Guard against corrupt pointers pointing past EOF (allow external .mcc chunks where sectorCount == 255)
			if (sectorCount < 255 && (long) sectorOffset >= totalSectors) {
				continue;
			}

			int localX = i & 31;
			int localZ = (i >>> 5) & 31;
			long packed = ChunkCoord.pack(baseX + localX, baseZ + localZ);
			chunks.add(packed);
			int timestamp = header.getInt(4096 + i * 4);
			timestamps.put(packed, timestamp);
		}

		return Optional.of(new RegionScanResult(region, chunks, timestamps, true, size));
	}

	/**
	 * Scans all {@code r.<rx>.<rz>.mca} files directly inside {@code regionDirectory}.
	 */
	public static DirectoryScanSummary scanDirectory(Path regionDirectory) {
		Set<Long> regions = new HashSet<>();
		Set<Long> chunks = new HashSet<>();
		int regionFileCount = 0;
		int validRegions = 0;
		int corruptRegions = 0;
		long totalBytes = 0L;
		long latestModified = 0L;

		if (regionDirectory == null || !Files.isDirectory(regionDirectory)) {
			return new DirectoryScanSummary(0, 0, 0, regions, chunks, 0L, 0L);
		}

		try (Stream<Path> stream = Files.list(regionDirectory)) {
			for (Path path : (Iterable<Path>) stream::iterator) {
				if (!Files.isRegularFile(path)) {
					continue;
				}
				Optional<RegionScanResult> maybe = inspectRegionFile(path);
				if (maybe.isEmpty()) {
					continue;
				}
				RegionScanResult result = maybe.get();
				regionFileCount++;
				totalBytes += result.fileSizeBytes();
				try {
					long mtime = Files.getLastModifiedTime(path).toMillis();
					if (mtime > latestModified) {
						latestModified = mtime;
					}
				} catch (IOException ignored) {
				}

				if (result.validHeader()) {
					validRegions++;
					if (!result.packedChunkCoords().isEmpty()) {
						regions.add(result.region().toLong());
						chunks.addAll(result.packedChunkCoords());
					}
				} else {
					corruptRegions++;
				}
			}
		} catch (IOException e) {
			LOGGER.warn("Failed to list region directory {}: {}", regionDirectory, e.getMessage());
		}

		return new DirectoryScanSummary(
				regionFileCount,
				validRegions,
				corruptRegions,
				regions,
				chunks,
				totalBytes,
				latestModified
		);
	}
}
