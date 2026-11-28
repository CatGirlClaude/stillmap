package com.catgirlclaude.stillmap.ui;

import com.catgirlclaude.stillmap.StillmapMod;
import com.catgirlclaude.stillmap.capture.ServerMapCaptureService;
import com.catgirlclaude.stillmap.config.MergeConflictPolicy;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/**
 * Interactive screen for capturing loaded chunks from the current server/world into {@code .bobby}
 * with custom world name, sub-server/instance label (e.g. {@code "Island A - hub 3"}), and duplicate handling.
 */
public class CaptureServerMapScreen extends Screen {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/CaptureUI");

	private final Screen parent;
	private final String initialWorldName;

	private EditBox worldNameBox;
	private EditBox sourceLabelBox;
	private MergeConflictPolicy conflictPolicy;
	private boolean skipEmptyAirChunks = true;

	private Button conflictPolicyButton;
	private Button skipAirButton;
	private String statusMessage = "";
	private int statusColor = 0xFFAAAAAA;
	private int loadedChunkCount;
	private String currentDimension = "unknown";

	public CaptureServerMapScreen(Screen parent, String initialWorldName) {
		super(Component.translatable("screen.stillmap.capture.title"));
		this.parent = parent;
		this.initialWorldName = initialWorldName;
		this.conflictPolicy = StillmapMod.getConfig().getDefaultMergePolicy();
	}

	@Override
	protected void init() {
		if (this.minecraft.level != null) {
			this.loadedChunkCount = ServerMapCaptureService.collectLoadedClientChunks(this.minecraft.level).size();
			this.currentDimension = this.minecraft.level.dimension().identifier().toString();
		} else {
			this.loadedChunkCount = 0;
			this.currentDimension = "none";
		}

		int centerX = this.width / 2;
		int fieldWidth = 260;
		int leftX = centerX - fieldWidth / 2;

		String defaultWorld = (this.initialWorldName != null && !this.initialWorldName.isBlank())
				? this.initialWorldName
				: ServerMapCaptureService.suggestDefaultWorldName(this.minecraft);
		String defaultLabel = ServerMapCaptureService.buildDefaultSourceLabel(this.minecraft, this.currentDimension);

		this.worldNameBox = new EditBox(this.font, leftX, 66, fieldWidth, 20,
				Component.translatable("screen.stillmap.capture.world_name"));
		this.worldNameBox.setMaxLength(120);
		this.worldNameBox.setValue(defaultWorld);
		this.worldNameBox.setHint(Component.literal("e.g. Hypixel SkyBlock"));
		this.addRenderableWidget(this.worldNameBox);

		this.sourceLabelBox = new EditBox(this.font, leftX, 108, fieldWidth, 20,
				Component.translatable("screen.stillmap.capture.source_label"));
		this.sourceLabelBox.setMaxLength(120);
		this.sourceLabelBox.setValue(defaultLabel);
		this.sourceLabelBox.setHint(Component.literal("e.g. Island A - hub 3"));
		this.addRenderableWidget(this.sourceLabelBox);

		this.conflictPolicyButton = this.addRenderableWidget(
				Button.builder(conflictPolicyLabel(), button -> {
							this.conflictPolicy = this.conflictPolicy.next();
							button.setMessage(conflictPolicyLabel());
						})
						.bounds(leftX, 140, fieldWidth, 20)
						.build()
		);

		this.skipAirButton = this.addRenderableWidget(
				Button.builder(skipAirLabel(), button -> {
							this.skipEmptyAirChunks = !this.skipEmptyAirChunks;
							button.setMessage(skipAirLabel());
						})
						.bounds(leftX, 166, fieldWidth, 20)
						.build()
		);

		Button captureButton = this.addRenderableWidget(
				Button.builder(Component.translatable("screen.stillmap.capture.save_now"), button -> performCapture())
						.bounds(leftX, 200, 126, 20)
						.build()
		);
		captureButton.active = this.minecraft.level != null;

		this.addRenderableWidget(
				Button.builder(Component.translatable("gui.cancel"), button -> onClose())
						.bounds(leftX + 134, 200, 126, 20)
						.build()
		);

		this.setInitialFocus(this.sourceLabelBox);
	}

	private Component conflictPolicyLabel() {
		return Component.literal("Duplicate chunks: " + (this.conflictPolicy == MergeConflictPolicy.PREFER_LATEST
				? "Prefer Latest (Overwrite)"
				: "Keep Existing"));
	}

	private Component skipAirLabel() {
		return Component.literal("Skip pure-air chunks: " + (this.skipEmptyAirChunks
				? "Yes (Compact / SkyBlock)"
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
		int leftX = centerX - 130;

		graphics.centeredText(this.font, this.title.getString(), centerX, 16, 0xFFFFFFFF);
		graphics.centeredText(this.font,
				"Loaded chunks: " + this.loadedChunkCount + "  |  Dimension: " + this.currentDimension,
				centerX, 32, 0xFFAAAAAA);

		graphics.text(this.font, "World Name (use same name to merge islands/sub-servers):", leftX, 54, 0xFFDDDDDD);
		graphics.text(this.font, "Source / Instance Label (e.g. 'Island A - hub 3'):", leftX, 96, 0xFFDDDDDD);

		if (!this.statusMessage.isEmpty()) {
			String clipped = this.font.plainSubstrByWidth(this.statusMessage, Math.max(120, this.width - 24));
			graphics.centeredText(this.font, clipped, centerX, 230, this.statusColor);
		}
	}

	@Override
	public void onClose() {
		this.minecraft.setScreen(this.parent);
	}
}
