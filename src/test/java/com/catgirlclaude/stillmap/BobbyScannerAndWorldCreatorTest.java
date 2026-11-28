package com.catgirlclaude.stillmap;

import com.catgirlclaude.stillmap.bobby.BobbyCacheEntry;
import com.catgirlclaude.stillmap.bobby.BobbyCacheScanner;
import com.catgirlclaude.stillmap.bobby.CaptureMetadata;
import com.catgirlclaude.stillmap.bobby.FrozenWorldCreator;
import com.catgirlclaude.stillmap.capture.CapturedWorldManager;
import com.catgirlclaude.stillmap.config.MergeConflictPolicy;
import com.catgirlclaude.stillmap.config.StillmapConfigManager;
import com.catgirlclaude.stillmap.config.UnsavedAreaBehavior;
import com.catgirlclaude.stillmap.storage.AnvilRegionMerger;
import com.catgirlclaude.stillmap.storage.ChunkCoord;
import com.catgirlclaude.stillmap.storage.FrozenWorldMarker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BobbyScannerAndWorldCreatorTest {

	@Test
	void scansBobbyAndCapturedLayoutsAndProtectsOriginalCache(@TempDir Path tempDir) throws Exception {
		Path bobbyRoot = tempDir.resolve(".bobby");
		Path savesDir = tempDir.resolve("saves");
		Files.createDirectories(savesDir);

		// Missing .bobby handled cleanly
		BobbyCacheScanner.ScanResult missing = BobbyCacheScanner.scan(bobbyRoot);
		assertTrue(missing.directoryMissing());
		assertTrue(missing.entries().isEmpty());

		// 1. Standard Bobby server cache with Overworld + Nether + dynamic multiworld subworld #1
		Path bobbyOverworld = bobbyRoot.resolve("play.example.net/123456/minecraft/overworld");
		Path bobbyNether = bobbyRoot.resolve("play.example.net/123456/minecraft/the_nether");
		Path bobbySubworld = bobbyOverworld.resolve("1");
		var chunkPayload = AnvilRegionMerger.RawChunkPayload.compressZlib("chunk".getBytes(StandardCharsets.UTF_8), 5000);
		AnvilRegionMerger.mergeChunksIntoDirectory(bobbyOverworld, Map.of(new ChunkCoord(2, 3), chunkPayload), MergeConflictPolicy.PREFER_LATEST);
		AnvilRegionMerger.mergeChunksIntoDirectory(bobbyNether, Map.of(new ChunkCoord(0, 0), chunkPayload), MergeConflictPolicy.PREFER_LATEST);
		AnvilRegionMerger.mergeChunksIntoDirectory(bobbySubworld, Map.of(new ChunkCoord(5, 5), chunkPayload), MergeConflictPolicy.PREFER_LATEST);

		// 2. Stillmap custom capture with CaptureMetadata (e.g. Hypixel SkyBlock)
		Path captureRoot = bobbyRoot.resolve("Hypixel SkyBlock");
		Path captureOverworld = captureRoot.resolve("0/minecraft/overworld");
		AnvilRegionMerger.mergeChunksIntoDirectory(captureOverworld, Map.of(new ChunkCoord(-10, 20), chunkPayload), MergeConflictPolicy.PREFER_LATEST);
		CaptureMetadata meta = new CaptureMetadata();
		meta.worldName = "Hypixel SkyBlock";
		meta.seedHash = "0";
		CaptureMetadata.CaptureSourceRecord src = new CaptureMetadata.CaptureSourceRecord();
		src.label = "Island A - hub 3";
		src.chunksCaptured = 1;
		meta.sources.add(src);
		CaptureMetadata.write(captureRoot, meta);

		BobbyCacheScanner.ScanResult scan = BobbyCacheScanner.scan(bobbyRoot);
		assertFalse(scan.directoryMissing());
		assertEquals(3, scan.entries().size()); // primary Bobby, Bobby subworld #1, Hypixel capture

		BobbyCacheEntry bobbyEntry = scan.entries().stream()
				.filter(e -> !e.stillmapCapture() && e.bobbySubworldId() == null)
				.findFirst().orElseThrow();
		assertEquals(2, bobbyEntry.savedChunkCount());
		assertEquals(2, bobbyEntry.dimensionRegionDirs().size());

		// Original Bobby cache must be protected against rename/delete
		assertThrows(IOException.class, () -> CapturedWorldManager.deleteCapturedWorld(bobbyRoot, bobbyEntry));
		assertThrows(IOException.class, () -> CapturedWorldManager.renameCapturedWorld(bobbyRoot, bobbyEntry, "Hacked"));

		// Open frozen world twice -> handles folder name collisions and preserves original .bobby bytes untouched
		byte[] originalMcaBytes = Files.readAllBytes(bobbyOverworld.resolve("r.0.0.mca"));
		FrozenWorldCreator.PreparedWorld first = FrozenWorldCreator.prepareFrozenWorldFiles(savesDir, bobbyEntry, null);
		FrozenWorldCreator.PreparedWorld second = FrozenWorldCreator.prepareFrozenWorldFiles(savesDir, bobbyEntry, null);

		assertNotEquals(first.folderName(), second.folderName());
		assertTrue(second.folderName().endsWith("(2)"));
		assertTrue(FrozenWorldMarker.isFrozenWorld(first.worldDir()));
		assertTrue(Files.isRegularFile(first.worldDir().resolve("dimensions/minecraft/overworld/region/r.0.0.mca")));
		assertTrue(Files.isRegularFile(first.worldDir().resolve("dimensions/minecraft/the_nether/region/r.0.0.mca")));
		assertArrayEquals(originalMcaBytes, Files.readAllBytes(bobbyOverworld.resolve("r.0.0.mca")));

		// Stillmap capture can be renamed and deleted cleanly
		BobbyCacheEntry captureEntry = scan.entries().stream()
				.filter(BobbyCacheEntry::stillmapCapture)
				.findFirst().orElseThrow();
		Path renamedDir = CapturedWorldManager.renameCapturedWorld(bobbyRoot, captureEntry, "SkyBlock Merged");
		assertTrue(Files.isDirectory(renamedDir));
		assertEquals("SkyBlock Merged", CaptureMetadata.read(renamedDir).orElseThrow().worldName);

		BobbyCacheEntry refreshedCapture = BobbyCacheScanner.scan(bobbyRoot).entries().stream()
				.filter(BobbyCacheEntry::stillmapCapture)
				.findFirst().orElseThrow();
		CapturedWorldManager.deleteCapturedWorld(bobbyRoot, refreshedCapture);
		assertFalse(Files.exists(renamedDir));
	}

	@Test
	void recoversCleanlyFromCorruptedConfigJson(@TempDir Path tempDir) throws Exception {
		Path configFile = tempDir.resolve("stillmap.json");
		Files.writeString(configFile, "{ not valid json !!!");

		StillmapConfigManager manager = new StillmapConfigManager(tempDir);
		var config = manager.load();
		assertEquals(UnsavedAreaBehavior.EMPTY_VOID, config.getUnsavedAreaBehavior());
		assertTrue(Files.isRegularFile(tempDir.resolve("stillmap.json.corrupt")));
	}
}
