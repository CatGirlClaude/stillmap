package com.catgirlclaude.stillmap.mixin;

import com.catgirlclaude.stillmap.chunk.FrozenChunkPolicy;
import com.catgirlclaude.stillmap.chunk.FrozenWorldManager;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StreamTagVisitor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Hard filesystem-level guard on {@link RegionFileStorage}.
 * <p>
 * Vanilla Minecraft's {@code RegionFileStorage#getRegionFile} creates a brand-new 8 KiB {@code r.x.z.mca}
 * file on disk even during a {@code read()} or {@code scanChunk()} call. Intercepting {@code read},
 * {@code scanChunk}, and {@code write} before {@code getRegionFile} guarantees that NO new {@code .mca}
 * files are ever created in {@code region/}, {@code poi/}, or {@code entities/} for unsaved areas or
 * missing auxiliary region files.
 */
@Mixin(RegionFileStorage.class)
public abstract class RegionFileStorageMixin {
	@Shadow
	@Final
	private RegionStorageInfo info;

	@Shadow
	@Final
	private Path folder;

	@Inject(method = "read", at = @At("HEAD"), cancellable = true)
	private void stillmap$guardRead(ChunkPos pos, CallbackInfoReturnable<CompoundTag> cir) {
		Optional<FrozenChunkPolicy> maybePolicy = FrozenWorldManager.getPolicyForStorage(this.info, this.folder);
		if (maybePolicy.isEmpty()) {
			return;
		}
		FrozenChunkPolicy policy = maybePolicy.get();
		int rx = pos.getRegionX();
		int rz = pos.getRegionZ();
		if (!policy.shouldAllowRegionAccess(rx, rz, false)) {
			policy.recordBlockedRegionOpen(rx, rz, false);
			cir.setReturnValue(null);
			return;
		}
		if ("chunk".equals(this.info.type()) && !policy.getIndex().hasSavedChunk(pos.x(), pos.z())) {
			cir.setReturnValue(null);
			return;
		}
		// Never let read() create a brand-new empty .mca file (e.g. poi/ or entities/ for Bobby-only caches)
		Path targetFile = this.folder.resolve("r." + rx + "." + rz + ".mca");
		if (!Files.isRegularFile(targetFile)) {
			policy.recordBlockedRegionOpen(rx, rz, false);
			cir.setReturnValue(null);
		}
	}

	@Inject(method = "scanChunk", at = @At("HEAD"), cancellable = true)
	private void stillmap$guardScanChunk(ChunkPos pos, StreamTagVisitor visitor, CallbackInfo ci) {
		Optional<FrozenChunkPolicy> maybePolicy = FrozenWorldManager.getPolicyForStorage(this.info, this.folder);
		if (maybePolicy.isEmpty()) {
			return;
		}
		FrozenChunkPolicy policy = maybePolicy.get();
		int rx = pos.getRegionX();
		int rz = pos.getRegionZ();
		if (!policy.shouldAllowRegionAccess(rx, rz, false)) {
			policy.recordBlockedRegionOpen(rx, rz, false);
			ci.cancel();
			return;
		}
		Path targetFile = this.folder.resolve("r." + rx + "." + rz + ".mca");
		if (!Files.isRegularFile(targetFile)) {
			policy.recordBlockedRegionOpen(rx, rz, false);
			ci.cancel();
		}
	}

	@Inject(method = "write", at = @At("HEAD"), cancellable = true)
	private void stillmap$guardWrite(ChunkPos pos, CompoundTag tag, CallbackInfo ci) {
		Optional<FrozenChunkPolicy> maybePolicy = FrozenWorldManager.getPolicyForStorage(this.info, this.folder);
		if (maybePolicy.isEmpty()) {
			return;
		}
		FrozenChunkPolicy policy = maybePolicy.get();
		if (!policy.shouldAllowChunkWrite(pos.x(), pos.z())) {
			policy.recordBlockedChunkWrite(pos.x(), pos.z(), "RegionFileStorage.write(" + this.info.type() + ")");
			ci.cancel();
			return;
		}
		int rx = pos.getRegionX();
		int rz = pos.getRegionZ();
		if (!policy.shouldAllowRegionAccess(rx, rz, true)) {
			policy.recordBlockedRegionOpen(rx, rz, true);
			ci.cancel();
		}
	}
}
