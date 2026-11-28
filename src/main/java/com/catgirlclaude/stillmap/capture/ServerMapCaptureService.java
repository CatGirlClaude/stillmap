package com.catgirlclaude.stillmap.capture;

import com.catgirlclaude.stillmap.bobby.BobbyCacheScanner;
import com.catgirlclaude.stillmap.bobby.CaptureMetadata;
import com.catgirlclaude.stillmap.config.MergeConflictPolicy;
import com.catgirlclaude.stillmap.mixin.BiomeManagerAccessor;
import com.catgirlclaude.stillmap.storage.AnvilRegionMerger;
import com.catgirlclaude.stillmap.storage.ChunkCoord;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Captures chunks currently loaded on the client (e.g. from a multiplayer server such as Hypixel SkyBlock)
 * and merges them into Bobby's {@code .bobby} cache layout so they appear natively in Stillmap's world list.
 * <p>
 * Supports combining multiple sub-servers or instances under one world name with user-provided source labels
 * (e.g. {@code "Hub - hub 3"}, {@code "Private Island"}) and configurable duplicate chunk resolution.
 */
public final class ServerMapCaptureService {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/Capture");

	private ServerMapCaptureService() {
	}

	public record CaptureRequest(
			String worldName,
			String sourceLabel,
			MergeConflictPolicy conflictPolicy,
			boolean includeEmptyAirChunks
	) {
	}

	public record CaptureResult(
			String worldName,
			String sourceLabel,
			String dimensionId,
			Path targetDimensionDir,
			int scannedChunks,
			int chunksCaptured,
			int chunksAdded,
			int chunksOverwritten,
			int chunksSkippedDuplicate,
			int regionsTouched
	) {
	}

	/**
	 * Captures all currently loaded chunks from the active {@link ClientLevel} and merges them into
	 * {@code <bobbyRoot>/<worldFolder>/<seedHash>/<namespace>/<dimPath>/}.
	 * <p>
	 * Must be called on the client render thread when reading chunk state, or given an already-collected chunk snapshot.
	 */
	public static CaptureResult captureCurrentLevel(
			Minecraft minecraft,
			Path bobbyRootDir,
			CaptureRequest request
	) throws IOException {
		ClientLevel level = minecraft.level;
		if (level == null) {
			throw new IOException("No active world loaded to capture.");
		}
		if (request.worldName() == null || request.worldName().isBlank()) {
			throw new IOException("World name cannot be empty.");
		}

		String trimmedWorldName = request.worldName().trim();
		String folderName = BobbyCacheScanner.sanitizeFolderName(trimmedWorldName);
		Path worldRootDir = bobbyRootDir.resolve(folderName);

		String serverAddress = detectServerAddress(minecraft);
		Identifier dimIdentifier = level.dimension().identifier();
		String dimensionId = dimIdentifier.toString();

		// Reuse canonical seedHash when merging multiple sub-servers/instances into the same world
		Optional<CaptureMetadata> existingMeta = CaptureMetadata.read(worldRootDir);
		CaptureMetadata metadata = existingMeta.orElseGet(() -> {
			CaptureMetadata created = new CaptureMetadata();
			created.worldName = trimmedWorldName;
			created.serverAddress = serverAddress;
			created.seedHash = Long.toString(((BiomeManagerAccessor) level.getBiomeManager()).stillmap$getBiomeZoomSeed());
			created.createdAtIso = Instant.now().toString();
			return created;
		});
		if (metadata.seedHash == null || metadata.seedHash.isBlank()) {
			metadata.seedHash = "0";
		}

		Path targetDimensionDir = worldRootDir
				.resolve(metadata.seedHash)
				.resolve(BobbyCacheScanner.sanitizeFolderName(dimIdentifier.getNamespace()))
				.resolve(BobbyCacheScanner.sanitizeFolderName(dimIdentifier.getPath()));

		List<LevelChunk> loadedChunks = collectLoadedClientChunks(level);
		LevelLightEngine lightEngine = level.getChunkSource().getLightEngine();
		int nowEpochSeconds = (int) Instant.now().getEpochSecond();

		Map<ChunkCoord, AnvilRegionMerger.RawChunkPayload> payloads = new HashMap<>();
		for (LevelChunk chunk : loadedChunks) {
			if (!request.includeEmptyAirChunks() && ClientChunkSerializer.isCompletelyEmpty(chunk)) {
				continue;
			}
			try {
				CompoundTag nbt = ClientChunkSerializer.serializeToNbt(chunk, lightEngine);
				AnvilRegionMerger.RawChunkPayload payload = ClientChunkSerializer.encodePayload(nbt, nowEpochSeconds);
				ChunkPos pos = chunk.getPos();
				payloads.put(new ChunkCoord(pos.x(), pos.z()), payload);
			} catch (Exception e) {
				ChunkPos pos = chunk.getPos();
				LOGGER.warn("Failed to serialize chunk ({}, {}) during capture: {}", pos.x(), pos.z(), e.getMessage());
			}
		}

		if (payloads.isEmpty()) {
			throw new IOException("No non-empty loaded chunks were found to capture in " + dimensionId + ".");
		}

		AnvilRegionMerger.MergeStats stats = AnvilRegionMerger.mergeChunksIntoDirectory(
				targetDimensionDir,
				payloads,
				request.conflictPolicy()
		);

		String label = (request.sourceLabel() == null || request.sourceLabel().isBlank())
				? buildDefaultSourceLabel(minecraft, dimensionId)
				: request.sourceLabel().trim();

		CaptureMetadata.CaptureSourceRecord record = new CaptureMetadata.CaptureSourceRecord();
		record.label = label;
		record.serverAddress = serverAddress;
		record.dimension = dimensionId;
		record.capturedAtIso = Instant.now().toString();
		record.chunksCaptured = payloads.size();
		record.chunksAdded = stats.chunksWritten();
		record.chunksOverwritten = stats.chunksOverwritten();
		record.chunksSkippedDuplicate = stats.chunksSkippedDuplicate();
		if (minecraft.player != null) {
			record.centerChunkX = minecraft.player.chunkPosition().x();
			record.centerChunkZ = minecraft.player.chunkPosition().z();
		}

		metadata.worldName = trimmedWorldName;
		if (metadata.serverAddress == null || metadata.serverAddress.isBlank()) {
			metadata.serverAddress = serverAddress;
		}
		metadata.sources.add(record);
		CaptureMetadata.write(worldRootDir, metadata);

		LOGGER.info("Captured '{}' [source='{}', dim={}, policy={}]: {} chunks (+{} new, {} updated, {} kept) across {} region(s) -> {}",
				trimmedWorldName, label, dimensionId, request.conflictPolicy().id(),
				payloads.size(), stats.chunksWritten(), stats.chunksOverwritten(), stats.chunksSkippedDuplicate(),
				stats.regionsTouched(), targetDimensionDir);

		return new CaptureResult(
				trimmedWorldName,
				label,
				dimensionId,
				targetDimensionDir,
				loadedChunks.size(),
				payloads.size(),
				stats.chunksWritten(),
				stats.chunksOverwritten(),
				stats.chunksSkippedDuplicate(),
				stats.regionsTouched()
		);
	}

	/**
	 * Collects all non-empty {@link LevelChunk}s currently present in {@link ClientChunkCache}.
	 */
	public static List<LevelChunk> collectLoadedClientChunks(ClientLevel level) {
		List<LevelChunk> result = new ArrayList<>();
		ClientChunkCache chunkSource = level.getChunkSource();
		ClientChunkCache.Storage storage = chunkSource.storage;
		if (storage == null) {
			return result;
		}
		AtomicReferenceArray<LevelChunk> chunks = storage.chunks;
		if (chunks == null) {
			return result;
		}
		for (int i = 0; i < chunks.length(); i++) {
			LevelChunk chunk = chunks.get(i);
			if (chunk != null && !(chunk instanceof EmptyLevelChunk)) {
				result.add(chunk);
			}
		}
		return result;
	}

	public static String detectServerAddress(Minecraft minecraft) {
		ServerData serverData = minecraft.getCurrentServer();
		if (serverData != null && serverData.ip != null && !serverData.ip.isBlank()) {
			return serverData.ip;
		}
		if (minecraft.getSingleplayerServer() != null) {
			return "singleplayer:" + minecraft.getSingleplayerServer().getWorldData().getLevelName();
		}
		return "local";
	}

	public static String suggestDefaultWorldName(Minecraft minecraft) {
		ServerData serverData = minecraft.getCurrentServer();
		if (serverData != null) {
			if (serverData.name != null && !serverData.name.isBlank()) {
				return serverData.name;
			}
			if (serverData.ip != null && !serverData.ip.isBlank()) {
				return serverData.ip;
			}
		}
		if (minecraft.getSingleplayerServer() != null) {
			return minecraft.getSingleplayerServer().getWorldData().getLevelName() + " Capture";
		}
		return "Server Capture";
	}

	public static String buildDefaultSourceLabel(Minecraft minecraft, String dimensionId) {
		String server = detectServerAddress(minecraft);
		if (minecraft.player != null) {
			int cx = minecraft.player.chunkPosition().x();
			int cz = minecraft.player.chunkPosition().z();
			return server + " (" + dimensionId + " @ " + cx + ", " + cz + ")";
		}
		return server + " (" + dimensionId + ")";
	}

	/**
	 * Scans the existing {@code .mca} headers for {@code worldName} and {@code dimensionId} inside
	 * {@code bobbyRootDir} to find which chunks have already been saved. Fast (header-only).
	 */
	public static java.util.Set<Long> findExistingSavedChunkCoords(
			Path bobbyRootDir,
			String worldName,
			String dimensionId
	) {
		java.util.Set<Long> result = new java.util.HashSet<>();
		if (bobbyRootDir == null || worldName == null || worldName.isBlank() || dimensionId == null) {
			return result;
		}
		String folderName = BobbyCacheScanner.sanitizeFolderName(worldName.trim());
		Path worldRootDir = bobbyRootDir.resolve(folderName);
		if (!java.nio.file.Files.isDirectory(worldRootDir)) {
			return result;
		}

		String[] dimParts = dimensionId.split(":", 2);
		String ns = BobbyCacheScanner.sanitizeFolderName(dimParts.length == 2 ? dimParts[0] : "minecraft");
		String dimPath = BobbyCacheScanner.sanitizeFolderName(dimParts.length == 2 ? dimParts[1] : dimensionId);

		// First check canonical CaptureMetadata seedHash if present
		Optional<CaptureMetadata> meta = CaptureMetadata.read(worldRootDir);
		if (meta.isPresent() && meta.get().seedHash != null && !meta.get().seedHash.isBlank()) {
			Path dimDir = worldRootDir.resolve(meta.get().seedHash).resolve(ns).resolve(dimPath);
			if (java.nio.file.Files.isDirectory(dimDir)) {
				result.addAll(com.catgirlclaude.stillmap.storage.RegionHeaderInspector.scanDirectory(dimDir).packedChunks());
				return result;
			}
		}

		// Otherwise scan any seedHash subfolder under this world folder
		try (var stream = java.nio.file.Files.list(worldRootDir)) {
			for (Path child : (Iterable<Path>) stream::iterator) {
				if (!java.nio.file.Files.isDirectory(child)) {
					continue;
				}
				Path dimDir = child.resolve(ns).resolve(dimPath);
				if (java.nio.file.Files.isDirectory(dimDir)) {
					result.addAll(com.catgirlclaude.stillmap.storage.RegionHeaderInspector.scanDirectory(dimDir).packedChunks());
				}
			}
		} catch (IOException ignored) {
		}
		return result;
	}

	/**
	 * Returns the packed {@link ChunkCoord} set of all currently loaded client chunks.
	 */
	public static java.util.Set<Long> collectLoadedChunkCoords(ClientLevel level, boolean skipEmptyAir) {
		java.util.Set<Long> coords = new java.util.HashSet<>();
		if (level == null) {
			return coords;
		}
		for (LevelChunk chunk : collectLoadedClientChunks(level)) {
			if (skipEmptyAir && ClientChunkSerializer.isCompletelyEmpty(chunk)) {
				continue;
			}
			ChunkPos pos = chunk.getPos();
			coords.add(ChunkCoord.pack(pos.x(), pos.z()));
		}
		return coords;
	}
}
