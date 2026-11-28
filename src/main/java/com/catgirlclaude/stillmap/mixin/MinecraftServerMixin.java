package com.catgirlclaude.stillmap.mixin;

import com.catgirlclaude.stillmap.chunk.FrozenWorldManager;
import com.catgirlclaude.stillmap.chunk.FrozenWorldSession;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.LevelLoadListener;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
	@Shadow
	@Final
	protected LevelStorageSource.LevelStorageAccess storageSource;

	@Shadow
	public abstract ServerLevel getLevel(ResourceKey<Level> dimension);

	@Shadow
	public abstract void setRespawnData(LevelData.RespawnData respawnData);

	@Inject(method = "loadLevel", at = @At("HEAD"))
	private void stillmap$initFrozenSession(CallbackInfo ci) {
		FrozenWorldManager.onServerLoadLevel(this.storageSource);
	}

	@Inject(method = "setInitialSpawn", at = @At("HEAD"), cancellable = true)
	private static void stillmap$setFrozenInitialSpawn(
			ServerLevel level,
			ServerLevelData levelData,
			boolean generateBonusChest,
			boolean isDebug,
			LevelLoadListener loadListener,
			CallbackInfo ci
	) {
		Optional<FrozenWorldSession> maybeSession = FrozenWorldManager.getActiveSession();
		if (maybeSession.isEmpty()) {
			return;
		}
		BlockPos spawnPos = FrozenWorldManager.resolveSafeSpawnPosition(level, maybeSession.get());
		levelData.setSpawn(LevelData.RespawnData.of(level.dimension(), spawnPos, 0.0F, 0.0F));
		ci.cancel();
	}

	@Inject(method = "createLevels", at = @At("TAIL"))
	private void stillmap$redirectSpawnToPrimarySavedDimension(CallbackInfo ci) {
		Optional<FrozenWorldSession> maybeSession = FrozenWorldManager.getActiveSession();
		if (maybeSession.isEmpty()) {
			return;
		}
		FrozenWorldSession session = maybeSession.get();
		String primaryDim = session.getMarker().primaryDimension;
		if (primaryDim == null || primaryDim.isBlank() || "minecraft:overworld".equals(primaryDim)) {
			return;
		}
		Identifier dimId = Identifier.tryParse(primaryDim);
		if (dimId == null) {
			return;
		}
		ServerLevel targetLevel = this.getLevel(ResourceKey.create(Registries.DIMENSION, dimId));
		if (targetLevel != null) {
			BlockPos spawnPos = FrozenWorldManager.resolveSafeSpawnPosition(targetLevel, session);
			this.setRespawnData(LevelData.RespawnData.of(targetLevel.dimension(), spawnPos, 0.0F, 0.0F));
		}
	}
}
