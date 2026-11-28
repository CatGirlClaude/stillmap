package com.catgirlclaude.stillmap.chunk;

import com.catgirlclaude.stillmap.config.StillmapConfig;
import com.catgirlclaude.stillmap.storage.FrozenWorldMarker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Holds all per-dimension {@link FrozenChunkPolicy} instances for a currently open frozen singleplayer world.
 */
public final class FrozenWorldSession {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/Session");

	private final Path worldRootDir;
	private final FrozenWorldMarker marker;
	private final StillmapConfig configSnapshot;
	private final Map<String, FrozenChunkPolicy> policiesByDimension = new ConcurrentHashMap<>();

	public FrozenWorldSession(Path worldRootDir, FrozenWorldMarker marker, StillmapConfig configSnapshot) {
		this.worldRootDir = worldRootDir.toAbsolutePath().normalize();
		this.marker = marker;
		this.configSnapshot = configSnapshot.copy();
		scanWorldDimensions();
	}

	private void scanWorldDimensions() {
		// Minecraft 26.1 stores ALL dimensions (including overworld, the_nether, the_end) under:
		// <worldDir>/dimensions/<namespace>/<path>/region/
		Path dimensionsRoot = worldRootDir.resolve("dimensions");
		if (Files.isDirectory(dimensionsRoot)) {
			try (Stream<Path> namespaces = Files.list(dimensionsRoot)) {
				for (Path nsDir : (Iterable<Path>) namespaces::iterator) {
					if (!Files.isDirectory(nsDir)) {
						continue;
					}
					String ns = nsDir.getFileName().toString();
					try (Stream<Path> dims = Files.list(nsDir)) {
						for (Path dimDir : (Iterable<Path>) dims::iterator) {
							if (!Files.isDirectory(dimDir)) {
								continue;
							}
							String dimId = ns + ":" + dimDir.getFileName();
							registerDimension(dimId, dimDir.resolve("region"));
						}
					} catch (IOException e) {
						LOGGER.warn("Failed to scan dimension folder {}: {}", nsDir, e.getMessage());
					}
				}
			} catch (IOException e) {
				LOGGER.warn("Failed to scan dimensions folder {}: {}", dimensionsRoot, e.getMessage());
			}
		}

		// Legacy pre-26.1 fallback in case an older save layout is opened
		if (!policiesByDimension.containsKey("minecraft:overworld")) {
			registerDimension("minecraft:overworld", worldRootDir.resolve("region"));
		}
		if (!policiesByDimension.containsKey("minecraft:the_nether")) {
			registerDimension("minecraft:the_nether", worldRootDir.resolve("DIM-1").resolve("region"));
		}
		if (!policiesByDimension.containsKey("minecraft:the_end")) {
			registerDimension("minecraft:the_end", worldRootDir.resolve("DIM1").resolve("region"));
		}

		LOGGER.info("Loaded frozen world '{}' (behavior={}, allowEditingSavedChunks={}) from {}",
				marker.sourceDisplayName,
				configSnapshot.getUnsavedAreaBehavior().id(),
				configSnapshot.allowEditingSavedChunks,
				worldRootDir);
	}

	private void registerDimension(String dimensionId, Path regionDir) {
		FrozenChunkIndex index = Files.isDirectory(regionDir)
				? FrozenChunkIndex.fromRegionDirectory(regionDir)
				: FrozenChunkIndex.empty();
		FrozenChunkPolicy policy = createPolicy(dimensionId, index);
		policiesByDimension.put(dimensionId, policy);
		if (!index.isEmpty()) {
			LOGGER.info("  Dimension {}: {} saved chunks across {} region file(s){}",
					dimensionId,
					index.savedChunkCount(),
					index.savedRegionCount(),
					index.corruptedRegionCount() > 0 ? " (" + index.corruptedRegionCount() + " corrupt ignored)" : "");
		}
	}

	private FrozenChunkPolicy createPolicy(String dimensionId, FrozenChunkIndex index) {
		return new FrozenChunkPolicy(
				dimensionId,
				index,
				configSnapshot.getUnsavedAreaBehavior(),
				configSnapshot.allowEditingSavedChunks,
				configSnapshot.verboseChunkLogging
		);
	}

	public Path getWorldRootDir() {
		return worldRootDir;
	}

	public FrozenWorldMarker getMarker() {
		return marker;
	}

	public StillmapConfig getConfigSnapshot() {
		return configSnapshot;
	}

	public boolean ownsPath(Path path) {
		if (path == null) {
			return false;
		}
		Path normalized = path.toAbsolutePath().normalize();
		return normalized.startsWith(worldRootDir);
	}

	public FrozenChunkPolicy getPolicyForDimension(String dimensionId) {
		return policiesByDimension.computeIfAbsent(dimensionId, id -> createPolicy(id, FrozenChunkIndex.empty()));
	}

	/**
	 * Returns all dimensions that have at least one saved chunk, sorted with Overworld first.
	 */
	public java.util.List<FrozenChunkPolicy> getNonEmptyDimensionPolicies() {
		return policiesByDimension.values().stream()
				.filter(p -> !p.getIndex().isEmpty())
				.sorted((a, b) -> {
					if ("minecraft:overworld".equals(a.getDimensionName())) return -1;
					if ("minecraft:overworld".equals(b.getDimensionName())) return 1;
					return a.getDimensionName().compareTo(b.getDimensionName());
				})
				.toList();
	}

	public void logShutdownSummary() {
		long totalSkipped = 0;
		long totalBlockedWrites = 0;
		long totalBlockedRegions = 0;
		for (FrozenChunkPolicy policy : policiesByDimension.values()) {
			totalSkipped += policy.getSkippedGenerations();
			totalBlockedWrites += policy.getBlockedChunkWrites();
			totalBlockedRegions += policy.getBlockedRegionOpens();
		}
		LOGGER.info("Closed frozen world '{}' — blocked {} generation steps, {} disk writes, {} unsaved region file opens.",
				marker.sourceDisplayName, totalSkipped, totalBlockedWrites, totalBlockedRegions);
	}
}
