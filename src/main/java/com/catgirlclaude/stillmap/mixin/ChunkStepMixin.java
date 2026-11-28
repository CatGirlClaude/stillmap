package com.catgirlclaude.stillmap.mixin;

import com.catgirlclaude.stillmap.chunk.FrozenBarrierFiller;
import com.catgirlclaude.stillmap.chunk.FrozenChunkPolicy;
import com.catgirlclaude.stillmap.chunk.FrozenWorldManager;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Intercepts Minecraft's chunk generation pipeline at {@link ChunkStep#apply} so unsaved chunks
 * in frozen worlds never run terrain, structure, carver, feature, or mob-spawn generation.
 */
@Mixin(ChunkStep.class)
public abstract class ChunkStepMixin {
	@Shadow
	@Final
	private ChunkStatus targetStatus;

	@Inject(method = "apply", at = @At("HEAD"), cancellable = true)
	private void stillmap$skipGenerationForUnsavedChunk(
			WorldGenContext context,
			StaticCache2D<GenerationChunkHolder> cache,
			ChunkAccess chunk,
			CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir
	) {
		Optional<FrozenChunkPolicy> maybePolicy = FrozenWorldManager.getPolicyForLevel(context.level());
		if (maybePolicy.isEmpty()) {
			return;
		}
		FrozenChunkPolicy policy = maybePolicy.get();
		ChunkPos pos = chunk.getPos();
		if (!policy.shouldBlockGeneration(pos.x(), pos.z())) {
			return;
		}

		if (stillmap$isGenerationStage(this.targetStatus)) {
			policy.recordSkippedGeneration(pos.x(), pos.z(), this.targetStatus.getName());

			if (this.targetStatus == ChunkStatus.NOISE && chunk instanceof ProtoChunk protoChunk) {
				FrozenChunkPolicy.UnsavedChunkAction action = policy.classifyChunk(pos.x(), pos.z());
				policy.recordUnsavedChunkServed(action);
				if (action == FrozenChunkPolicy.UnsavedChunkAction.SAFE_BARRIER) {
					FrozenBarrierFiller.fillBarrierChunk(protoChunk);
				}
			}

			if (chunk instanceof ProtoChunk protoChunk
					&& protoChunk.getPersistedStatus().isBefore(this.targetStatus)) {
				protoChunk.setPersistedStatus(this.targetStatus);
			}
			chunk.tryMarkSaved();
			cir.setReturnValue(CompletableFuture.completedFuture(chunk));
		}
	}

	@Inject(method = "apply", at = @At("RETURN"), cancellable = true)
	private void stillmap$markUnsavedFullChunkClean(
			WorldGenContext context,
			StaticCache2D<GenerationChunkHolder> cache,
			ChunkAccess chunk,
			CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir
	) {
		if (this.targetStatus != ChunkStatus.FULL) {
			return;
		}
		Optional<FrozenChunkPolicy> maybePolicy = FrozenWorldManager.getPolicyForLevel(context.level());
		if (maybePolicy.isEmpty()) {
			return;
		}
		ChunkPos pos = chunk.getPos();
		if (!maybePolicy.get().shouldBlockGeneration(pos.x(), pos.z())) {
			return;
		}
		CompletableFuture<ChunkAccess> original = cir.getReturnValue();
		if (original != null) {
			cir.setReturnValue(original.thenApply(result -> {
				if (result != null) {
					result.tryMarkSaved();
				}
				return result;
			}));
		}
	}

	@Unique
	private static boolean stillmap$isGenerationStage(ChunkStatus status) {
		return status == ChunkStatus.STRUCTURE_STARTS
				|| status == ChunkStatus.STRUCTURE_REFERENCES
				|| status == ChunkStatus.BIOMES
				|| status == ChunkStatus.NOISE
				|| status == ChunkStatus.SURFACE
				|| status == ChunkStatus.CARVERS
				|| status == ChunkStatus.FEATURES
				|| status == ChunkStatus.SPAWN;
	}
}
