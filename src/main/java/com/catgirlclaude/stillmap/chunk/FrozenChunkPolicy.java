package com.catgirlclaude.stillmap.chunk;

import com.catgirlclaude.stillmap.config.UnsavedAreaBehavior;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Isolated, testable decision engine governing what happens to every chunk load, generation step,
 * region-file open, and disk write in a frozen singleplayer world.
 */
public final class FrozenChunkPolicy {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/FrozenPolicy");
	private static final long SUMMARY_LOG_INTERVAL = 2500L;

	public enum UnsavedChunkAction {
		/** Chunk exists in the imported region data and should load normally. */
		LOAD_SAVED,
		/** Chunk does not exist; serve an empty air chunk in memory and never save it. */
		EMPTY_VOID,
		/** Chunk borders saved terrain; fill with invisible barriers in memory and never save it. */
		SAFE_BARRIER
	}

	private final String dimensionName;
	private final FrozenChunkIndex index;
	private final UnsavedAreaBehavior unsavedAreaBehavior;
	private final boolean allowEditingSavedChunks;
	private final boolean verboseLogging;

	private final AtomicLong skippedGenerations = new AtomicLong();
	private final AtomicLong blockedChunkWrites = new AtomicLong();
	private final AtomicLong blockedRegionOpens = new AtomicLong();
	private final AtomicLong emptyChunksServed = new AtomicLong();
	private final AtomicLong barrierChunksServed = new AtomicLong();

	public FrozenChunkPolicy(
			String dimensionName,
			FrozenChunkIndex index,
			UnsavedAreaBehavior unsavedAreaBehavior,
			boolean allowEditingSavedChunks,
			boolean verboseLogging
	) {
		this.dimensionName = dimensionName;
		this.index = index;
		this.unsavedAreaBehavior = unsavedAreaBehavior == null ? UnsavedAreaBehavior.EMPTY_VOID : unsavedAreaBehavior;
		this.allowEditingSavedChunks = allowEditingSavedChunks;
		this.verboseLogging = verboseLogging;
	}

	public String getDimensionName() {
		return dimensionName;
	}

	public FrozenChunkIndex getIndex() {
		return index;
	}

	public UnsavedAreaBehavior getUnsavedAreaBehavior() {
		return unsavedAreaBehavior;
	}

	public boolean isAllowEditingSavedChunks() {
		return allowEditingSavedChunks;
	}

	/**
	 * Classifies how a chunk at {@code (chunkX, chunkZ)} should be handled.
	 */
	public UnsavedChunkAction classifyChunk(int chunkX, int chunkZ) {
		if (index.hasSavedChunk(chunkX, chunkZ)) {
			return UnsavedChunkAction.LOAD_SAVED;
		}
		if (unsavedAreaBehavior == UnsavedAreaBehavior.SAFE_BARRIER
				&& index.isAdjacentToSavedChunk(chunkX, chunkZ)) {
			return UnsavedChunkAction.SAFE_BARRIER;
		}
		return UnsavedChunkAction.EMPTY_VOID;
	}

	/**
	 * Returns true if world generation must be skipped for {@code (chunkX, chunkZ)}.
	 */
	public boolean shouldBlockGeneration(int chunkX, int chunkZ) {
		return !index.hasSavedChunk(chunkX, chunkZ);
	}

	/**
	 * Returns true ONLY if writing chunk data for {@code (chunkX, chunkZ)} to disk is permitted.
	 * Unsaved chunks are NEVER allowed to be written.
	 */
	public boolean shouldAllowChunkWrite(int chunkX, int chunkZ) {
		if (!allowEditingSavedChunks) {
			return false;
		}
		return index.hasSavedChunk(chunkX, chunkZ);
	}

	/**
	 * Returns true ONLY if opening the region file {@code r.<regionX>.<regionZ>.mca} is permitted.
	 * Prevents Minecraft from ever creating new empty {@code .mca} files for unsaved regions.
	 */
	public boolean shouldAllowRegionAccess(int regionX, int regionZ, boolean forWrite) {
		if (!index.hasSavedRegion(regionX, regionZ)) {
			return false;
		}
		return !forWrite || allowEditingSavedChunks;
	}

	public void recordSkippedGeneration(int chunkX, int chunkZ, String stageName) {
		long count = skippedGenerations.incrementAndGet();
		if (verboseLogging) {
			LOGGER.info("[{}] Skipped generation ({}) for unsaved chunk ({}, {})", dimensionName, stageName, chunkX, chunkZ);
		} else if (count == 1 || count % SUMMARY_LOG_INTERVAL == 0) {
			LOGGER.info("[{}] Frozen terrain blocked {} chunk generation steps so far (latest: {} at {}, {}).",
					dimensionName, count, stageName, chunkX, chunkZ);
		} else {
			LOGGER.debug("[{}] Skipped generation ({}) for unsaved chunk ({}, {})", dimensionName, stageName, chunkX, chunkZ);
		}
	}

	public void recordBlockedChunkWrite(int chunkX, int chunkZ, String source) {
		long count = blockedChunkWrites.incrementAndGet();
		if (verboseLogging) {
			LOGGER.info("[{}] Refused disk write ({}) for chunk ({}, {})", dimensionName, source, chunkX, chunkZ);
		} else if (count == 1 || count % SUMMARY_LOG_INTERVAL == 0) {
			LOGGER.info("[{}] Refused {} chunk disk writes so far (latest: {} at {}, {}).",
					dimensionName, count, source, chunkX, chunkZ);
		} else {
			LOGGER.debug("[{}] Refused disk write ({}) for chunk ({}, {})", dimensionName, source, chunkX, chunkZ);
		}
	}

	public void recordBlockedRegionOpen(int regionX, int regionZ, boolean forWrite) {
		long count = blockedRegionOpens.incrementAndGet();
		if (verboseLogging) {
			LOGGER.info("[{}] Prevented {} of unsaved region file r.{}.{}.mca",
					dimensionName, forWrite ? "write/creation" : "open/creation", regionX, regionZ);
		} else if (count == 1 || count % 1000 == 0) {
			LOGGER.info("[{}] Prevented {} region file opens/creations for unsaved areas (latest: r.{}.{}.mca).",
					dimensionName, count, regionX, regionZ);
		} else {
			LOGGER.debug("[{}] Prevented region file open/creation r.{}.{}.mca", dimensionName, regionX, regionZ);
		}
	}

	public void recordUnsavedChunkServed(UnsavedChunkAction action) {
		if (action == UnsavedChunkAction.SAFE_BARRIER) {
			barrierChunksServed.incrementAndGet();
		} else if (action == UnsavedChunkAction.EMPTY_VOID) {
			emptyChunksServed.incrementAndGet();
		}
	}

	public long getSkippedGenerations() {
		return skippedGenerations.get();
	}

	public long getBlockedChunkWrites() {
		return blockedChunkWrites.get();
	}

	public long getBlockedRegionOpens() {
		return blockedRegionOpens.get();
	}

	public long getEmptyChunksServed() {
		return emptyChunksServed.get();
	}

	public long getBarrierChunksServed() {
		return barrierChunksServed.get();
	}
}
