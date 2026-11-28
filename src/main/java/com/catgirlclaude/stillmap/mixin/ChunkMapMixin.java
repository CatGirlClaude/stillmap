package com.catgirlclaude.stillmap.mixin;

import com.catgirlclaude.stillmap.chunk.FrozenChunkPolicy;
import com.catgirlclaude.stillmap.chunk.FrozenWorldManager;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * Prevents {@link ChunkMap#save(ChunkAccess)} from flushing POIs or serializing/saving chunks
 * that are disallowed by the active {@link FrozenChunkPolicy}.
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin {
	@Shadow
	@Final
	private ServerLevel level;

	@Inject(method = "save", at = @At("HEAD"), cancellable = true)
	private void stillmap$blockFrozenChunkSave(ChunkAccess chunk, CallbackInfoReturnable<Boolean> cir) {
		Optional<FrozenChunkPolicy> maybePolicy = FrozenWorldManager.getPolicyForLevel(this.level);
		if (maybePolicy.isEmpty()) {
			return;
		}
		FrozenChunkPolicy policy = maybePolicy.get();
		ChunkPos pos = chunk.getPos();
		if (!policy.shouldAllowChunkWrite(pos.x(), pos.z())) {
			chunk.tryMarkSaved();
			policy.recordBlockedChunkWrite(pos.x(), pos.z(), "ChunkMap.save");
			cir.setReturnValue(false);
		}
	}
}
