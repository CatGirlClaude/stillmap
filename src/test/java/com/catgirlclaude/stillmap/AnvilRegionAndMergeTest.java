package com.catgirlclaude.stillmap;

import com.catgirlclaude.stillmap.config.MergeConflictPolicy;
import com.catgirlclaude.stillmap.storage.AnvilRegionMerger;
import com.catgirlclaude.stillmap.storage.ChunkCoord;
import com.catgirlclaude.stillmap.storage.RegionCoord;
import com.catgirlclaude.stillmap.storage.RegionHeaderInspector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AnvilRegionAndMergeTest {

	@Test
	void mergesSparseIslandsWithoutCreatingIntermediateRegionsAndRespectsConflictPolicy(@TempDir Path tempDir)
			throws Exception {
		Path regionDir = tempDir.resolve("region");

		ChunkCoord islandA = new ChunkCoord(-320, 480);  // region (-10, 15)
		ChunkCoord islandB = new ChunkCoord(1600, -960); // region (50, -30)

		var payloadA1 = AnvilRegionMerger.RawChunkPayload.compressZlib("v1-islandA".getBytes(StandardCharsets.UTF_8), 1000);
		var payloadB1 = AnvilRegionMerger.RawChunkPayload.compressZlib("v1-islandB".getBytes(StandardCharsets.UTF_8), 1001);

		AnvilRegionMerger.MergeStats firstStats = AnvilRegionMerger.mergeChunksIntoDirectory(
				regionDir,
				Map.of(islandA, payloadA1, islandB, payloadB1),
				MergeConflictPolicy.PREFER_LATEST
		);

		assertEquals(2, firstStats.chunksWritten());
		assertEquals(2, firstStats.regionsTouched());

		// Exactly two .mca files should exist — no intermediate empty regions!
		List<Path> files = Files.list(regionDir).toList();
		assertEquals(2, files.size());
		assertTrue(Files.isRegularFile(regionDir.resolve(new RegionCoord(-10, 15).fileName())));
		assertTrue(Files.isRegularFile(regionDir.resolve(new RegionCoord(50, -30).fileName())));

		RegionHeaderInspector.DirectoryScanSummary summary = RegionHeaderInspector.scanDirectory(regionDir);
		assertEquals(2, summary.validRegionCount());
		assertEquals(2, summary.packedChunks().size());
		assertTrue(summary.packedChunks().contains(islandA.toLong()));
		assertTrue(summary.packedChunks().contains(islandB.toLong()));

		// Merge duplicate islandA with KEEP_EXISTING: must keep v1 payload
		var payloadA2 = AnvilRegionMerger.RawChunkPayload.compressZlib("v2-islandA".getBytes(StandardCharsets.UTF_8), 2000);
		AnvilRegionMerger.MergeStats keepStats = AnvilRegionMerger.mergeChunksIntoDirectory(
				regionDir,
				Map.of(islandA, payloadA2),
				MergeConflictPolicy.KEEP_EXISTING
		);
		assertEquals(1, keepStats.chunksSkippedDuplicate());
		assertEquals(0, keepStats.chunksOverwritten());

		int slotA = (islandA.localX() & 31) | ((islandA.localZ() & 31) << 5);
		var readAfterKeep = AnvilRegionMerger.readRegionPayloads(regionDir.resolve(new RegionCoord(-10, 15).fileName()));
		assertEquals(1000, readAfterKeep.get(slotA).timestampSeconds());

		// Merge duplicate islandA with PREFER_LATEST: must overwrite with v2 payload
		AnvilRegionMerger.MergeStats overwriteStats = AnvilRegionMerger.mergeChunksIntoDirectory(
				regionDir,
				Map.of(islandA, payloadA2),
				MergeConflictPolicy.PREFER_LATEST
		);
		assertEquals(1, overwriteStats.chunksOverwritten());
		var readAfterOverwrite = AnvilRegionMerger.readRegionPayloads(regionDir.resolve(new RegionCoord(-10, 15).fileName()));
		assertEquals(2000, readAfterOverwrite.get(slotA).timestampSeconds());
	}

	@Test
	void ignoresTruncatedAndCorruptedRegionFilesSafely(@TempDir Path tempDir) throws Exception {
		Files.write(tempDir.resolve("r.0.0.mca"), new byte[]{1, 2, 3, 4}); // truncated < 8 KiB
		Files.write(tempDir.resolve("r.1.0.mca"), new byte[8192]);         // valid empty header, 0 chunks

		RegionHeaderInspector.DirectoryScanSummary summary = RegionHeaderInspector.scanDirectory(tempDir);
		assertEquals(2, summary.regionFileCount());
		assertEquals(1, summary.validRegionCount());
		assertEquals(1, summary.corruptedRegionCount());
		assertTrue(summary.packedChunks().isEmpty());
	}
}
