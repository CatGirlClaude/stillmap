package com.catgirlclaude.stillmap.bobby;

import com.catgirlclaude.stillmap.chunk.FrozenChunkIndex;
import com.catgirlclaude.stillmap.config.MergeConflictPolicy;
import com.catgirlclaude.stillmap.storage.AnvilRegionMerger;
import com.catgirlclaude.stillmap.storage.ChunkCoord;
import com.catgirlclaude.stillmap.storage.FrozenWorldMarker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Creates a standalone frozen singleplayer world inside {@code saves/} by copying region files
 * from a {@link BobbyCacheEntry} without ever modifying the original {@code .bobby} cache.
 */
public final class FrozenWorldCreator {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/WorldCreator");

	private FrozenWorldCreator() {
	}

	public record PreparedWorld(
			String folderName,
			String displayName,
			Path worldDir,
			FrozenWorldMarker marker
	) {
	}

	/**
	 * Copies all cached dimension region files from {@code entry} into a new collision-free
	 * directory under {@code savesDir} and writes {@code stillmap_frozen.json}.
	 * <p>
	 * Original files inside {@code .bobby} are opened read-only and never modified.
	 */
	public static PreparedWorld prepareFrozenWorldFiles(
			Path savesDir,
			BobbyCacheEntry entry,
			String requestedWorldName
	) throws IOException {
		if (entry == null || entry.dimensionRegionDirs().isEmpty()) {
			throw new IOException("Selected cache entry has no region files.");
		}

		String baseDisplay = (requestedWorldName == null || requestedWorldName.isBlank())
				? "Stillmap - " + entry.displayName()
				: requestedWorldName.trim();

		String uniqueFolderName = allocateUniqueFolderName(savesDir, baseDisplay);
		Path worldDir = savesDir.resolve(uniqueFolderName);
		Files.createDirectories(worldDir);

		int totalChunks = 0;
		int totalRegions = 0;
		String primaryDim = entry.dimensionRegionDirs().containsKey("minecraft:overworld")
				? "minecraft:overworld"
				: entry.dimensionRegionDirs().keySet().iterator().next();

		for (Map.Entry<String, Path> dimEntry : entry.dimensionRegionDirs().entrySet()) {
			String dimId = dimEntry.getKey();
			Path sourceRegionDir = dimEntry.getValue();
			Path targetRegionDir = resolveTargetRegionDir(worldDir, dimId);

			AnvilRegionMerger.MergeStats stats = AnvilRegionMerger.mergeRegionDirectory(
					sourceRegionDir,
					targetRegionDir,
					MergeConflictPolicy.PREFER_LATEST
			);
			totalChunks += stats.chunksWritten();
			totalRegions += stats.regionsTouched();
			LOGGER.info("Copied {} chunks across {} region file(s) for dimension {} into {} (original cache untouched).",
					stats.chunksWritten(), stats.regionsTouched(), dimId, targetRegionDir);
		}

		if (totalRegions == 0) {
			throw new IOException("No valid chunk regions could be imported from " + entry.displayName());
		}

		// Compute a safe spawn coordinate from the imported primary dimension chunks
		Path primaryRegionDir = resolveTargetRegionDir(worldDir, primaryDim);
		FrozenChunkIndex primaryIndex = FrozenChunkIndex.fromRegionDirectory(primaryRegionDir);
		Optional<ChunkCoord> spawnChunk = primaryIndex.findBestSpawnChunk();

		FrozenWorldMarker marker = new FrozenWorldMarker();
		marker.frozen = true;
		marker.sourceDisplayName = entry.displayName();
		marker.sourceCachePath = entry.entryRootDir().toAbsolutePath().toString();
		marker.createdAtIso = Instant.now().toString();
		marker.primaryDimension = primaryDim;
		marker.initialSavedChunkCount = totalChunks;
		marker.initialRegionCount = totalRegions;
		if (spawnChunk.isPresent()) {
			marker.spawnBlockX = spawnChunk.get().blockCenterX();
			marker.spawnBlockY = 80;
			marker.spawnBlockZ = spawnChunk.get().blockCenterZ();
		}

		FrozenWorldMarker.write(worldDir, marker);

		String finalDisplayName = uniqueFolderName.equals(BobbyCacheScanner.sanitizeFolderName(baseDisplay))
				? baseDisplay
				: uniqueFolderName;

		return new PreparedWorld(uniqueFolderName, finalDisplayName, worldDir, marker);
	}

	/**
	 * Prepares the frozen singleplayer world files and immediately launches it through Minecraft's
	 * {@code WorldOpenFlows.createFreshLevel}.
	 */
	public static PreparedWorld createAndLaunchFrozenWorld(
			Minecraft minecraft,
			BobbyCacheEntry entry,
			String requestedWorldName,
			Screen fallbackScreen
	) throws IOException {
		Path savesDir = minecraft.getLevelSource().getBaseDir();
		PreparedWorld prepared = prepareFrozenWorldFiles(savesDir, entry, requestedWorldName);

		long seed = parseSeedHash(entry.seedHash());
		LevelSettings levelSettings = new LevelSettings(
				prepared.displayName(),
				GameType.CREATIVE,
				new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false),
				true,
				WorldDataConfiguration.DEFAULT
		);
		WorldOptions worldOptions = new WorldOptions(seed, false, false);

		LOGGER.info("Launching frozen singleplayer world '{}' in folder '{}'...",
				prepared.displayName(), prepared.folderName());

		minecraft.createWorldOpenFlows().createFreshLevel(
				prepared.folderName(),
				levelSettings,
				worldOptions,
				WorldPresets::createFlatWorldDimensions,
				fallbackScreen
		);
		return prepared;
	}

	/**
	 * Maps a dimension identifier (e.g. {@code minecraft:overworld}, {@code minecraft:the_nether})
	 * to Minecraft's standard singleplayer save region directory layout.
	 */
	public static Path resolveTargetRegionDir(Path worldDir, String dimensionId) {
		if ("minecraft:overworld".equals(dimensionId)) {
			return worldDir.resolve("region");
		}
		if ("minecraft:the_nether".equals(dimensionId)) {
			return worldDir.resolve("DIM-1").resolve("region");
		}
		if ("minecraft:the_end".equals(dimensionId)) {
			return worldDir.resolve("DIM1").resolve("region");
		}
		String[] parts = dimensionId.split(":", 2);
		String ns = BobbyCacheScanner.sanitizeFolderName(parts.length == 2 ? parts[0] : "minecraft");
		String path = BobbyCacheScanner.sanitizeFolderName(parts.length == 2 ? parts[1] : dimensionId);
		return worldDir.resolve("dimensions").resolve(ns).resolve(path).resolve("region");
	}

	/**
	 * Allocates a unique folder name inside {@code savesDir}, appending {@code (2)}, {@code (3)}, etc.
	 * on collisions so reopening the same Bobby world never overwrites an earlier world.
	 */
	public static String allocateUniqueFolderName(Path savesDir, String desiredName) {
		String base = BobbyCacheScanner.sanitizeFolderName(desiredName);
		if (!Files.exists(savesDir.resolve(base))) {
			return base;
		}
		for (int suffix = 2; suffix < 10_000; suffix++) {
			String candidate = base + " (" + suffix + ")";
			if (!Files.exists(savesDir.resolve(candidate))) {
				return candidate;
			}
		}
		return base + "_" + System.currentTimeMillis();
	}

	private static long parseSeedHash(String seedHash) {
		if (seedHash == null || seedHash.isBlank()) {
			return 0L;
		}
		try {
			return Long.parseLong(seedHash.trim());
		} catch (NumberFormatException e) {
			return seedHash.hashCode();
		}
	}
}
