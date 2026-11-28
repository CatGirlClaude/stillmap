package com.catgirlclaude.stillmap.ui;

import com.catgirlclaude.stillmap.StillmapMod;
import com.catgirlclaude.stillmap.capture.ServerMapCaptureService;
import com.catgirlclaude.stillmap.config.MergeConflictPolicy;
import com.catgirlclaude.stillmap.storage.ChunkCoord;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Set;

/**
 * Interactive screen for capturing loaded chunks from the current server/world into {@code .bobby}
 * with custom world name (remembered from last capture), sub-server/instance label, duplicate handling,
 * and a live chunk-coverage minimap comparing already-saved chunks vs. currently loaded chunks.
 */
public class CaptureServerMapScreen extends Screen {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/CaptureUI");

	private final Screen parent;
	private final String initialWorldName;

	private EditBox worldNameBox;
	private EditBox sourceLabelBox;
	private MergeConflictPolicy conflictPolicy;
	private boolean skipEmptyAirChunks = true;

	private String statusMessage = "";
	private int statusColor = 0xFFAAAAAA;
	private String currentDimension = "unknown";

	private Set<Long> existingSavedChunks = Set.of();
	private Set<Long> loadedClientChunks = Set.of();
	private int newChunksCount;
	private int overlapChunksCount;
	private ChunkCoord playerChunk;
	private String lastScannedWorldName = null;

	// Layout coordinates computed in init()
	private boolean showSideMap;
	private int formLeftX;
	private int formWidth;
	private int mapX;
	private int mapY;
	private int mapSize;

	public CaptureServerMapScreen(Screen parent, String initialWorldName) {
		super(Component.translatable("screen.stillmap.capture.title"));
		this.parent = parent;
		this.initialWorldName = initialWorldName;
		this.conflictPolicy = StillmapMod.getConfig().getDefaultMergePolicy();
	}

	@Override
	protected void init() {
		if (this.minecraft.level != null) {
			this.currentDimension = this.minecraft.level.dimension().identifier().toString();
			this.loadedClientChunks = ServerMapCaptureService.collectLoadedChunkCoords(
					this.minecraft.level, this.skipEmptyAirChunks);
			if (this.minecraft.player != null) {
				var cp = this.minecraft.player.chunkPosition();
				this.playerChunk = new ChunkCoord(cp.x(), cp.z());
			}
		} else {
			this.currentDimension = "none";
			this.loadedClientChunks = Set.of();
			this.playerChunk = null;
		}

		this.showSideMap = this.width >= 430;
		if (this.showSideMap) {
			this.formWidth = 225;
			this.mapSize = Math.min(156, Math.max(120, this.height - 105));
			int gap = 16;
			int totalW = this.formWidth + gap + this.mapSize;
			this.formLeftX = (this.width - totalW) / 2;
			this.mapX = this.formLeftX + this.formWidth + gap;
			this.mapY = 58;
		} else {
			this.formWidth = Math.min(250, this.width - 24);
			this.formLeftX = (this.width - this.formWidth) / 2;
		}

		String defaultWorld = resolveInitialWorldName();
		String defaultLabel = ServerMapCaptureService.buildDefaultSourceLabel(this.minecraft, this.currentDimension);

		this.worldNameBox = new EditBox(this.font, this.formLeftX, 66, this.formWidth, 20,
				Component.translatable("screen.stillmap.capture.world_name"));
		this.worldNameBox.setMaxLength(120);
		this.worldNameBox.setValue(defaultWorld);
		this.worldNameBox.setHint(Component.literal("e.g. Hypixel SkyBlock"));
		this.worldNameBox.setResponder(this::refreshSavedPreviewForName);
		this.addRenderableWidget(this.worldNameBox);

		this.sourceLabelBox = new EditBox(this.font, this.formLeftX, 108, this.formWidth, 20,
				Component.translatable("screen.stillmap.capture.source_label"));
		this.sourceLabelBox.setMaxLength(120);
		this.sourceLabelBox.setValue(defaultLabel);
		this.sourceLabelBox.setHint(Component.literal("e.g. Island A - hub 3"));
		this.addRenderableWidget(this.sourceLabelBox);

		this.addRenderableWidget(
				Button.builder(conflictPolicyLabel(), button -> {
							this.conflictPolicy = this.conflictPolicy.next();
							button.setMessage(conflictPolicyLabel());
						})
						.bounds(this.formLeftX, 140, this.formWidth, 20)
						.build()
		);

		this.addRenderableWidget(
				Button.builder(skipAirLabel(), button -> {
							this.skipEmptyAirChunks = !this.skipEmptyAirChunks;
							button.setMessage(skipAirLabel());
							if (this.minecraft.level != null) {
								this.loadedClientChunks = ServerMapCaptureService.collectLoadedChunkCoords(
										this.minecraft.level, this.skipEmptyAirChunks);
								recomputeOverlapCounts();
							}
						})
						.bounds(this.formLeftX, 166, this.formWidth, 20)
						.build()
		);

		int halfW = (this.formWidth - 8) / 2;
		Button captureButton = this.addRenderableWidget(
				Button.builder(Component.translatable("screen.stillmap.capture.save_now"), button -> performCapture())
						.bounds(this.formLeftX, 200, halfW, 20)
						.build()
		);
		captureButton.active = this.minecraft.level != null;

		this.addRenderableWidget(
				Button.builder(Component.translatable("gui.cancel"), button -> onClose())
						.bounds(this.formLeftX + halfW + 8, 200, this.formWidth - halfW - 8, 20)
						.build()
		);

		refreshSavedPreviewForName(defaultWorld);
		this.setInitialFocus(this.sourceLabelBox);
	}

	private String resolveInitialWorldName() {
		if (this.initialWorldName != null && !this.initialWorldName.isBlank()) {
			return this.initialWorldName.trim();
		}
		String last = StillmapMod.getConfig().lastCapturedWorldName;
		if (last != null && !last.isBlank()) {
			return last.trim();
		}
		return ServerMapCaptureService.suggestDefaultWorldName(this.minecraft);
	}

	private void refreshSavedPreviewForName(String rawName) {
		String trimmed = rawName == null ? "" : rawName.trim();
		if (trimmed.equals(this.lastScannedWorldName)) {
			return;
		}
		this.lastScannedWorldName = trimmed;
		if (trimmed.isEmpty() || "none".equals(this.currentDimension)) {
			this.existingSavedChunks = Set.of();
		} else {
			Path bobbyDir = StillmapMod.resolveBobbyDirectory(this.minecraft);
			this.existingSavedChunks = ServerMapCaptureService.findExistingSavedChunkCoords(
					bobbyDir, trimmed, this.currentDimension);
		}
		recomputeOverlapCounts();
	}

	private void recomputeOverlapCounts() {
		int overlap = 0;
		int added = 0;
		for (long packed : this.loadedClientChunks) {
			if (this.existingSavedChunks.contains(packed)) {
				overlap++;
			} else {
				added++;
			}
		}
		this.overlapChunksCount = overlap;
		this.newChunksCount = added;
	}

	private Component conflictPolicyLabel() {
		return Component.literal("Duplicates: " + (this.conflictPolicy == MergeConflictPolicy.PREFER_LATEST
				? "Prefer Latest (Overwrite)"
				: "Keep Existing"));
	}

	private Component skipAirLabel() {
		return Component.literal("Skip Air Chunks: " + (this.skipEmptyAirChunks
				? "Yes (Compact)"
				: "No (Include Air)"));
	}

	private void performCapture() {
		if (this.minecraft.level == null) {
			this.statusMessage = "Not currently in a world.";
			this.statusColor = 0xFFFF6666;
			return;
		}
		String worldName = this.worldNameBox.getValue().trim();
		String sourceLabel = this.sourceLabelBox.getValue().trim();
		if (worldName.isEmpty()) {
			this.statusMessage = "Please enter a world name.";
			this.statusColor = 0xFFFF6666;
			return;
		}

		try {
			Path bobbyDir = StillmapMod.resolveBobbyDirectory(this.minecraft);
			ServerMapCaptureService.CaptureResult result = ServerMapCaptureService.captureCurrentLevel(
					this.minecraft,
					bobbyDir,
					new ServerMapCaptureService.CaptureRequest(
							worldName,
							sourceLabel,
							this.conflictPolicy,
							!this.skipEmptyAirChunks
					)
			);

			// Remember this world name for subsequent captures
			StillmapMod.getConfig().lastCapturedWorldName = result.worldName();
			StillmapMod.saveConfig();

			String summary = String.format("Saved '%s' [%s]: %d chunks (+%d new, %d updated, %d kept) in %d region(s).",
					result.worldName(), result.sourceLabel(), result.chunksCaptured(),
					result.chunksAdded(), result.chunksOverwritten(), result.chunksSkippedDuplicate(),
					result.regionsTouched());

			if (this.minecraft.player != null) {
				this.minecraft.gui.getChat().addClientSystemMessage(Component.literal("[Stillmap] " + summary));
			}

			if (this.parent instanceof BobbyWorldsScreen worldsScreen) {
				worldsScreen.setStatus(summary, 0xFF88FF88);
			}
			onClose();
		} catch (Exception e) {
			LOGGER.error("Server map capture failed: {}", e.getMessage(), e);
			this.statusMessage = "Capture failed: " + e.getMessage();
			this.statusColor = 0xFFFF6666;
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		int centerX = this.width / 2;

		graphics.centeredText(this.font, this.title.getString(), centerX, 14, 0xFFFFFFFF);
		graphics.centeredText(this.font,
				"Dimension: " + this.currentDimension + "  |  Already saved: " + this.existingSavedChunks.size()
						+ "  |  New loaded: +" + this.newChunksCount,
				centerX, 29, 0xFFAAAAAA);

		graphics.text(this.font, "World Name (same name merges):", this.formLeftX, 54, 0xFFDDDDDD);
		graphics.text(this.font, "Source / Instance Label:", this.formLeftX, 96, 0xFFDDDDDD);

		if (this.showSideMap) {
			graphics.text(this.font, "Saved Coverage Preview:", this.mapX, this.mapY - 12, 0xFFDDDDDD);
			ChunkCoverageMapRenderer.render(
					graphics,
					this.font,
					this.mapX,
					this.mapY,
					this.mapSize,
					this.mapSize,
					this.existingSavedChunks,
					this.loadedClientChunks,
					this.playerChunk,
					"No chunks yet"
			);

			int legendY = this.mapY + this.mapSize + 5;
			graphics.fill(this.mapX, legendY + 1, this.mapX + 6, legendY + 7, ChunkCoverageMapRenderer.COLOR_SAVED);
			graphics.text(this.font, "Saved (" + this.existingSavedChunks.size() + ")", this.mapX + 9, legendY, 0xFFCCCCCC);

			graphics.fill(this.mapX, legendY + 11, this.mapX + 6, legendY + 17, ChunkCoverageMapRenderer.COLOR_NEW_LOADED);
			graphics.text(this.font, "New (+" + this.newChunksCount + ")", this.mapX + 9, legendY + 10, 0xFFCCCCCC);

			graphics.fill(this.mapX, legendY + 21, this.mapX + 6, legendY + 27, ChunkCoverageMapRenderer.COLOR_OVERLAP);
			graphics.text(this.font, "Overlap (" + this.overlapChunksCount + ")", this.mapX + 9, legendY + 20, 0xFFCCCCCC);
		}

		if (!this.statusMessage.isEmpty()) {
			String clipped = this.font.plainSubstrByWidth(this.statusMessage, Math.max(120, this.width - 24));
			graphics.centeredText(this.font, clipped, centerX, this.height - 16, this.statusColor);
		}
	}

	@Override
	public void onClose() {
		this.minecraft.setScreen(this.parent);
	}
}
