package com.catgirlclaude.stillmap.chunk;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;

/**
 * Populates an in-memory unsaved {@link ProtoChunk} with invisible {@code minecraft:barrier} blocks
 * when {@link com.catgirlclaude.stillmap.config.UnsavedAreaBehavior#SAFE_BARRIER} is active.
 * <p>
 * Barrier chunks are strictly ephemeral in memory and are never written to disk.
 */
public final class FrozenBarrierFiller {
	private FrozenBarrierFiller() {
	}

	/**
	 * Fills every section of {@code chunk} with {@code minecraft:barrier} so the player cannot
	 * walk, swim, or elytra-fly out of the saved terrain into the unsaved void.
	 */
	public static void fillBarrierChunk(ProtoChunk chunk) {
		BlockState barrier = Blocks.BARRIER.defaultBlockState();
		LevelChunkSection[] sections = chunk.getSections();
		for (LevelChunkSection section : sections) {
			if (section == null) {
				continue;
			}
			section.acquire();
			try {
				for (int y = 0; y < 16; y++) {
					for (int z = 0; z < 16; z++) {
						for (int x = 0; x < 16; x++) {
							section.setBlockState(x, y, z, barrier, false);
						}
					}
				}
			} finally {
				section.release();
			}
		}
		chunk.tryMarkSaved();
	}
}
