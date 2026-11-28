package com.catgirlclaude.stillmap.mixin;

import com.catgirlclaude.stillmap.chunk.FrozenChunkPolicy;
import com.catgirlclaude.stillmap.chunk.FrozenWorldManager;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Defense-in-depth guard on {@link IOWorker#store(ChunkPos, Supplier)} so blocked writes are
 * rejected immediately before being queued for background disk I/O.
 */
@Mixin(IOWorker.class)
public abstract class IOWorkerMixin {
	@Shadow
	@Final
	private RegionFileStorage storage;

	@Inject(
			method = "store(Lnet/minecraft/world/level/ChunkPos;Ljava/util/function/Supplier;)Ljava/util/concurrent/CompletableFuture;",
			at = @At("HEAD"),
			cancellable = true
	)
	private void stillmap$guardStore(
			ChunkPos pos,
			Supplier<CompoundTag> tagSupplier,
			CallbackInfoReturnable<CompletableFuture<Void>> cir
	) {
		Path folder = ((RegionFileStorageAccessor) (Object) this.storage).stillmap$getFolder();
		Optional<FrozenChunkPolicy> maybePolicy = FrozenWorldManager.getPolicyForStorage(this.storage.info(), folder);
		if (maybePolicy.isEmpty()) {
			return;
		}
		FrozenChunkPolicy policy = maybePolicy.get();
		if (!policy.shouldAllowChunkWrite(pos.x(), pos.z())) {
			policy.recordBlockedChunkWrite(pos.x(), pos.z(), "IOWorker.store(" + this.storage.info().type() + ")");
			cir.setReturnValue(CompletableFuture.completedFuture(null));
		}
	}
}
