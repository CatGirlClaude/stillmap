package com.catgirlclaude.stillmap.chunk;

import com.catgirlclaude.stillmap.storage.ChunkCoord;
import com.catgirlclaude.stillmap.storage.RegionCoord;
import com.catgirlclaude.stillmap.storage.RegionHeaderInspector;

import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable index of saved chunks and saved region files for a single dimension of a frozen world.
 * Built solely by inspecting existing {@code .mca} headers on disk before chunks are loaded.
 */
public final class FrozenChunkIndex {
	private final Set<Long> savedChunks;
	private final Set<Long> savedRegions;
	private final int corruptedRegionCount;

	public FrozenChunkIndex(Set<Long> savedChunks, Set<Long> savedRegions, int corruptedRegionCount) {
		this.savedChunks = Collections.unmodifiableSet(new HashSet<>(savedChunks));
		this.savedRegions = Collections.unmodifiableSet(new HashSet<>(savedRegions));
		this.corruptedRegionCount = corruptedRegionCount;
	}

	public static FrozenChunkIndex empty() {
		return new FrozenChunkIndex(Set.of(), Set.of(), 0);
	}

	public static FrozenChunkIndex fromRegionDirectory(Path regionDirectory) {
		RegionHeaderInspector.DirectoryScanSummary summary = RegionHeaderInspector.scanDirectory(regionDirectory);
		return new FrozenChunkIndex(summary.packedChunks(), summary.packedRegions(), summary.corruptedRegionCount());
	}

	public static FrozenChunkIndex fromChunks(Set<ChunkCoord> chunks) {
		Set<Long> packedChunks = new HashSet<>(chunks.size());
		Set<Long> packedRegions = new HashSet<>();
		for (ChunkCoord coord : chunks) {
			packedChunks.add(coord.toLong());
			packedRegions.add(coord.region().toLong());
		}
		return new FrozenChunkIndex(packedChunks, packedRegions, 0);
	}

	public boolean hasSavedChunk(int chunkX, int chunkZ) {
		return savedChunks.contains(ChunkCoord.pack(chunkX, chunkZ));
	}

	public boolean hasSavedRegion(int regionX, int regionZ) {
		return savedRegions.contains(RegionCoord.pack(regionX, regionZ));
	}

	public boolean hasSavedRegionForChunk(int chunkX, int chunkZ) {
		return hasSavedRegion(chunkX >> 5, chunkZ >> 5);
	}

	/**
	 * Returns true if any of the 8 surrounding chunks (cardinal or diagonal) is a saved chunk.
	 * Using 8-connectivity seals diagonal corners when {@code SAFE_BARRIER} mode is active.
	 */
	public boolean isAdjacentToSavedChunk(int chunkX, int chunkZ) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				if (dx == 0 && dz == 0) {
					continue;
				}
				if (hasSavedChunk(chunkX + dx, chunkZ + dz)) {
					return true;
				}
			}
		}
		return false;
	}

	public int savedChunkCount() {
		return savedChunks.size();
	}

	public int savedRegionCount() {
		return savedRegions.size();
	}

	public int corruptedRegionCount() {
		return corruptedRegionCount;
	}

	public boolean isEmpty() {
		return savedChunks.isEmpty();
	}

	public Set<Long> getSavedChunksView() {
		return savedChunks;
	}

	public Set<Long> getSavedRegionsView() {
		return savedRegions;
	}

	/**
	 * Selects a sensible spawn chunk from the saved chunks:
	 * prefers the saved chunk closest to {@code (0, 0)} if one exists nearby, otherwise picks
	 * the saved chunk closest to the arithmetic centroid of all saved chunks.
	 */
	public Optional<ChunkCoord> findBestSpawnChunk() {
		if (savedChunks.isEmpty()) {
			return Optional.empty();
		}

		// First check if (0, 0) itself is saved
		if (hasSavedChunk(0, 0)) {
			return Optional.of(new ChunkCoord(0, 0));
		}

		long sumX = 0;
		long sumZ = 0;
		ChunkCoord closestToOrigin = null;
		long closestOriginDistSq = Long.MAX_VALUE;

		for (long packed : savedChunks) {
			int cx = ChunkCoord.unpackX(packed);
			int cz = ChunkCoord.unpackZ(packed);
			sumX += cx;
			sumZ += cz;
			long distSq = (long) cx * cx + (long) cz * cz;
			if (distSq < closestOriginDistSq) {
				closestOriginDistSq = distSq;
				closestToOrigin = new ChunkCoord(cx, cz);
			}
		}

		// If there is saved terrain within 64 chunks of origin, prefer closest to origin
		if (closestToOrigin != null && closestOriginDistSq <= 64L * 64L) {
			return Optional.of(closestToOrigin);
		}

		double avgX = (double) sumX / savedChunks.size();
		double avgZ = (double) sumZ / savedChunks.size();
		ChunkCoord best = null;
		double bestDistSq = Double.MAX_VALUE;

		for (long packed : savedChunks) {
			int cx = ChunkCoord.unpackX(packed);
			int cz = ChunkCoord.unpackZ(packed);
			double dx = cx - avgX;
			double dz = cz - avgZ;
			double distSq = dx * dx + dz * dz;
			if (distSq < bestDistSq) {
				bestDistSq = distSq;
				best = new ChunkCoord(cx, cz);
			}
		}

		return Optional.ofNullable(best);
	}
}
