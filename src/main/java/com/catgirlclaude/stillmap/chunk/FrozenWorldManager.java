package com.catgirlclaude.stillmap.chunk;

import com.catgirlclaude.stillmap.StillmapMod;
import com.catgirlclaude.stillmap.config.StillmapConfig;
import com.catgirlclaude.stillmap.storage.ChunkCoord;
import com.catgirlclaude.stillmap.storage.FrozenWorldMarker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Coordinates the lifecycle of the active {@link FrozenWorldSession} for the integrated singleplayer server.
 * <p>
 * Only affects worlds containing a valid {@code stillmap_frozen.json} marker inside their save directory;
 * normal Minecraft singleplayer worlds and Bobby's own {@code .bobby} cache I/O are completely untouched.
 */
public final class FrozenWorldManager {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/FrozenManager");

	private static volatile FrozenWorldSession activeSession;

	private FrozenWorldManager() {
	}

	/**
	 * Invoked at the start of {@code MinecraftServer.loadLevel()} before any level or chunk storage is opened.
	 */
	public static void onServerLoadLevel(LevelStorageSource.LevelStorageAccess storageSource) {
		clearSession();
		if (storageSource == null) {
			return;
		}
		Path worldDir = storageSource.getLevelDirectory().path();
		Optional<FrozenWorldMarker> maybeMarker = FrozenWorldMarker.read(worldDir);
		if (maybeMarker.isEmpty() || !maybeMarker.get().frozen) {
			return;
		}

		activeSession = new FrozenWorldSession(worldDir, maybeMarker.get(), StillmapMod.getConfig());
	}

	/**
	 * Applies frozen-world defaults (disabling mob spawning and freezing ticks) once the integrated server starts.
	 */
	public static void applyFrozenWorldRules(MinecraftServer server) {
		FrozenWorldSession session = activeSession;
		if (session == null || server == null) {
			return;
		}
		StillmapConfig config = session.getConfigSnapshot();
		if (config.disableMobSpawningInFrozenWorlds) {
			GameRules rules = server.getGameRules();
			rules.set(GameRules.SPAWN_MOBS, false, server);
			rules.set(GameRules.SPAWN_MONSTERS, false, server);
			rules.set(GameRules.SPAWN_PATROLS, false, server);
			rules.set(GameRules.SPAWN_PHANTOMS, false, server);
			rules.set(GameRules.SPAWN_WANDERING_TRADERS, false, server);
			rules.set(GameRules.SPAWN_WARDENS, false, server);
			rules.set(GameRules.RAIDS, false, server);
			LOGGER.info("Disabled mob spawning gamerules for frozen world '{}'.", session.getMarker().sourceDisplayName);
		}
		if (config.freezeTicksInFrozenWorlds) {
			server.tickRateManager().setFrozen(true);
			LOGGER.info("Enabled tick freeze (/tick freeze) for frozen world '{}'.", session.getMarker().sourceDisplayName);
		}
	}

	public static void onServerStopped() {
		clearSession();
	}

	private static void clearSession() {
		FrozenWorldSession previous = activeSession;
		activeSession = null;
		if (previous != null) {
			previous.logShutdownSummary();
		}
	}

	public static boolean isFrozenWorldActive() {
		return activeSession != null;
	}

	public static Optional<FrozenWorldSession> getActiveSession() {
		return Optional.ofNullable(activeSession);
	}

	public static Optional<FrozenChunkPolicy> getPolicyForLevel(ServerLevel level) {
		FrozenWorldSession session = activeSession;
		if (session == null || level == null) {
			return Optional.empty();
		}
		String dimId = level.dimension().identifier().toString();
		return Optional.of(session.getPolicyForDimension(dimId));
	}

	/**
	 * Looks up the active frozen policy ONLY if {@code storageFolder} resides inside the active frozen world's
	 * save directory. This guarantees Bobby's own {@code .bobby} IOWorker and unrelated worlds are never blocked.
	 */
	public static Optional<FrozenChunkPolicy> getPolicyForStorage(RegionStorageInfo info, Path storageFolder) {
		FrozenWorldSession session = activeSession;
		if (session == null || info == null || storageFolder == null) {
			return Optional.empty();
		}
		if (!session.ownsPath(storageFolder)) {
			return Optional.empty();
		}
		String dimId = info.dimension().identifier().toString();
		return Optional.of(session.getPolicyForDimension(dimId));
	}

	/**
	 * Computes a safe spawn position inside saved terrain for a frozen world so the player does not
	 * spawn over empty void at {@code (0, 0)}.
	 */
	public static BlockPos resolveSafeSpawnPosition(ServerLevel level, FrozenWorldSession session) {
		String dimId = level.dimension().identifier().toString();
		FrozenChunkPolicy policy = session.getPolicyForDimension(dimId);
		FrozenWorldMarker marker = session.getMarker();

		// Use saved marker spawn hint if it falls inside a saved chunk
		if (marker.spawnBlockX != null && marker.spawnBlockZ != null) {
			int hintChunkX = marker.spawnBlockX >> 4;
			int hintChunkZ = marker.spawnBlockZ >> 4;
			if (policy.getIndex().hasSavedChunk(hintChunkX, hintChunkZ)) {
				int safeY = findSafeYInSavedChunk(level, marker.spawnBlockX, marker.spawnBlockZ,
						marker.spawnBlockY != null ? marker.spawnBlockY : 80);
				return new BlockPos(marker.spawnBlockX, safeY, marker.spawnBlockZ);
			}
		}

		// Otherwise choose the best saved chunk from the index
		Optional<ChunkCoord> bestChunk = policy.getIndex().findBestSpawnChunk();
		if (bestChunk.isPresent()) {
			int bx = bestChunk.get().blockCenterX();
			int bz = bestChunk.get().blockCenterZ();
			int safeY = findSafeYInSavedChunk(level, bx, bz, 80);
			LOGGER.info("Selected frozen world spawn at ({}, {}, {}) inside saved chunk ({}, {}).",
					bx, safeY, bz, bestChunk.get().x(), bestChunk.get().z());
			return new BlockPos(bx, safeY, bz);
		}

		LOGGER.warn("Frozen world dimension {} has no saved chunks; falling back to spawn (0, 80, 0).", dimId);
		return new BlockPos(0, 80, 0);
	}

	private static int findSafeYInSavedChunk(ServerLevel level, int blockX, int blockZ, int fallbackY) {
		try {
			LevelChunk chunk = level.getChunk(blockX >> 4, blockZ >> 4);
			int surfaceY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, blockX & 15, blockZ & 15);
			if (surfaceY > level.getMinY() && surfaceY < level.getMaxY() - 2) {
				return surfaceY + 1;
			}
			// Fallback scan downward in the chunk column for a non-air block
			BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
			for (int y = Math.min(level.getMaxY() - 2, 256); y >= level.getMinY(); y--) {
				cursor.set(blockX, y, blockZ);
				if (!chunk.getBlockState(cursor).isAir()) {
					return y + 1;
				}
			}
		} catch (Exception e) {
			LOGGER.warn("Failed to inspect spawn column ({}, {}): {}", blockX, blockZ, e.getMessage());
		}
		return fallbackY;
	}
}
