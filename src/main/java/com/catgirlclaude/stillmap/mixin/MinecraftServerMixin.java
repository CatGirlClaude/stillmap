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
}
