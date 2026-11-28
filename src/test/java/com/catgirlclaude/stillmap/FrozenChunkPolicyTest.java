package com.catgirlclaude.stillmap;

import com.catgirlclaude.stillmap.chunk.FrozenChunkIndex;
import com.catgirlclaude.stillmap.chunk.FrozenChunkPolicy;
import com.catgirlclaude.stillmap.config.UnsavedAreaBehavior;
import com.catgirlclaude.stillmap.storage.ChunkCoord;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FrozenChunkPolicyTest {

	@Test
	void blocksGenerationAndDiskWritesForUnsavedChunksInEmptyVoidMode() {
		FrozenChunkIndex index = FrozenChunkIndex.fromChunks(Set.of(
				new ChunkCoord(0, 0),
				new ChunkCoord(1, 0)
		));
		FrozenChunkPolicy policy = new FrozenChunkPolicy(
				"minecraft:overworld",
				index,
				UnsavedAreaBehavior.EMPTY_VOID,
				false,
				false
		);

		assertFalse(policy.shouldBlockGeneration(0, 0));
		assertFalse(policy.shouldBlockGeneration(1, 0));
		assertTrue(policy.shouldBlockGeneration(2, 0));
		assertTrue(policy.shouldBlockGeneration(-50, 80));

		assertEquals(FrozenChunkPolicy.UnsavedChunkAction.LOAD_SAVED, policy.classifyChunk(0, 0));
		assertEquals(FrozenChunkPolicy.UnsavedChunkAction.EMPTY_VOID, policy.classifyChunk(2, 0));

		// Read-only mode blocks ALL writes (saved and unsaved)
		assertFalse(policy.shouldAllowChunkWrite(0, 0));
		assertFalse(policy.shouldAllowChunkWrite(2, 0));

		// Saved region (0, 0) can be opened for read only; unsaved region (1, 0) cannot be opened at all
		assertTrue(policy.shouldAllowRegionAccess(0, 0, false));
		assertFalse(policy.shouldAllowRegionAccess(0, 0, true));
		assertFalse(policy.shouldAllowRegionAccess(1, 0, false));
		assertFalse(policy.shouldAllowRegionAccess(1, 0, true));
	}

	@Test
	void servesBarrierOnlyForEightConnectedNeighborsInSafeBarrierMode() {
		FrozenChunkIndex index = FrozenChunkIndex.fromChunks(Set.of(new ChunkCoord(10, 10)));
		FrozenChunkPolicy policy = new FrozenChunkPolicy(
				"minecraft:overworld",
				index,
				UnsavedAreaBehavior.SAFE_BARRIER,
				true,
				false
		);

		assertEquals(FrozenChunkPolicy.UnsavedChunkAction.LOAD_SAVED, policy.classifyChunk(10, 10));
		// Cardinal and diagonal neighbors receive barrier walls
		assertEquals(FrozenChunkPolicy.UnsavedChunkAction.SAFE_BARRIER, policy.classifyChunk(11, 10));
		assertEquals(FrozenChunkPolicy.UnsavedChunkAction.SAFE_BARRIER, policy.classifyChunk(11, 11));
		assertEquals(FrozenChunkPolicy.UnsavedChunkAction.SAFE_BARRIER, policy.classifyChunk(9, 9));
		// Chunks further out stay empty void
		assertEquals(FrozenChunkPolicy.UnsavedChunkAction.EMPTY_VOID, policy.classifyChunk(12, 10));
		assertEquals(FrozenChunkPolicy.UnsavedChunkAction.EMPTY_VOID, policy.classifyChunk(0, 0));

		// Even when allowEditingSavedChunks=true, unsaved chunks & regions are strictly read/write blocked
		assertTrue(policy.shouldAllowChunkWrite(10, 10));
		assertFalse(policy.shouldAllowChunkWrite(11, 10));
		assertFalse(policy.shouldAllowRegionAccess(1, 0, true));
	}

	@Test
	void selectsBestSpawnChunkForFarSparseIslands() {
		FrozenChunkIndex index = FrozenChunkIndex.fromChunks(Set.of(
				new ChunkCoord(-5000, 12000),
				new ChunkCoord(-5001, 12000),
				new ChunkCoord(-5000, 12001)
		));
		Optional<ChunkCoord> spawn = index.findBestSpawnChunk();
		assertTrue(spawn.isPresent());
		assertTrue(index.hasSavedChunk(spawn.get().x(), spawn.get().z()));
	}
}
