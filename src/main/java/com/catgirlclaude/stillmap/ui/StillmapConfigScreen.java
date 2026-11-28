package com.catgirlclaude.stillmap.ui;

import com.catgirlclaude.stillmap.StillmapMod;
import com.catgirlclaude.stillmap.config.MergeConflictPolicy;
import com.catgirlclaude.stillmap.config.StillmapConfig;
import com.catgirlclaude.stillmap.config.UnsavedAreaBehavior;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * In-game configuration screen for Stillmap options backed by {@code config/stillmap.json}.
 */
public class StillmapConfigScreen extends Screen {
	private final Screen parent;
	private final StillmapConfig workingCopy;

	private EditBox bobbyPathBox;

	public StillmapConfigScreen(Screen parent) {
		super(Component.translatable("screen.stillmap.config.title"));
		this.parent = parent;
		this.workingCopy = StillmapMod.getConfig().copy();
	}

	@Override
	protected void init() {
		int centerX = this.width / 2;
		int w = 260;
		int leftX = centerX - w / 2;

		this.addRenderableWidget(
				Button.builder(unsavedBehaviorLabel(), button -> {
							UnsavedAreaBehavior next = this.workingCopy.getUnsavedAreaBehavior().next();
							this.workingCopy.setUnsavedAreaBehavior(next);
							button.setMessage(unsavedBehaviorLabel());
						})
						.bounds(leftX, 46, w, 20)
						.build()
		);

		this.addRenderableWidget(
				Button.builder(mergePolicyLabel(), button -> {
							MergeConflictPolicy next = this.workingCopy.getDefaultMergePolicy().next();
							this.workingCopy.setDefaultMergePolicy(next);
							button.setMessage(mergePolicyLabel());
						})
						.bounds(leftX, 72, w, 20)
						.build()
		);

		this.addRenderableWidget(
				Button.builder(editSavedLabel(), button -> {
							this.workingCopy.allowEditingSavedChunks = !this.workingCopy.allowEditingSavedChunks;
							button.setMessage(editSavedLabel());
						})
						.bounds(leftX, 98, w, 20)
						.build()
		);

		this.addRenderableWidget(
				Button.builder(mobSpawningLabel(), button -> {
							this.workingCopy.disableMobSpawningInFrozenWorlds = !this.workingCopy.disableMobSpawningInFrozenWorlds;
							button.setMessage(mobSpawningLabel());
						})
						.bounds(leftX, 122, w, 20)
						.build()
		);

		this.addRenderableWidget(
				Button.builder(tickFreezeLabel(), button -> {
							this.workingCopy.freezeTicksInFrozenWorlds = !this.workingCopy.freezeTicksInFrozenWorlds;
							button.setMessage(tickFreezeLabel());
						})
						.bounds(leftX, 146, w, 20)
						.build()
		);

		this.addRenderableWidget(
				Button.builder(verboseLoggingLabel(), button -> {
							this.workingCopy.verboseChunkLogging = !this.workingCopy.verboseChunkLogging;
							button.setMessage(verboseLoggingLabel());
						})
						.bounds(leftX, 170, w, 20)
						.build()
		);

		this.bobbyPathBox = new EditBox(this.font, leftX, 206, w, 20,
				Component.translatable("screen.stillmap.config.bobby_path"));
		this.bobbyPathBox.setMaxLength(260);
		this.bobbyPathBox.setValue(this.workingCopy.bobbyDirectoryPath == null ? "" : this.workingCopy.bobbyDirectoryPath);
		this.bobbyPathBox.setHint(Component.literal("Leave blank for <gameDir>/.bobby"));
		this.addRenderableWidget(this.bobbyPathBox);

		this.addRenderableWidget(
				Button.builder(Component.translatable("screen.stillmap.config.save"), button -> saveAndClose())
						.bounds(leftX, 234, 126, 20)
						.build()
		);

		this.addRenderableWidget(
				Button.builder(Component.translatable("gui.cancel"), button -> onClose())
						.bounds(leftX + 134, 234, 126, 20)
						.build()
		);
	}

	private Component unsavedBehaviorLabel() {
		UnsavedAreaBehavior behavior = this.workingCopy.getUnsavedAreaBehavior();
		return Component.literal("Unsaved Areas: " + (behavior == UnsavedAreaBehavior.EMPTY_VOID
				? "Empty Void (Air)"
				: "Safe Barrier Wall"));
	}

	private Component mergePolicyLabel() {
		MergeConflictPolicy policy = this.workingCopy.getDefaultMergePolicy();
		return Component.literal("Default Merge Policy: " + (policy == MergeConflictPolicy.PREFER_LATEST
				? "Prefer Latest"
				: "Keep Existing"));
	}

	private Component editSavedLabel() {
		return Component.literal("Saved Chunk Edits: " + (this.workingCopy.allowEditingSavedChunks
				? "Allowed (Existing Only)"
				: "Read-Only (Strictly Frozen)"));
	}

	private Component mobSpawningLabel() {
		return Component.literal("Disable Mob Spawning: " + (this.workingCopy.disableMobSpawningInFrozenWorlds ? "ON" : "OFF"));
	}

	private Component tickFreezeLabel() {
		return Component.literal("Tick Freeze on Join: " + (this.workingCopy.freezeTicksInFrozenWorlds ? "ON" : "OFF"));
	}

	private Component verboseLoggingLabel() {
		return Component.literal("Verbose Chunk Logging: " + (this.workingCopy.verboseChunkLogging ? "ON" : "OFF"));
	}

	private void saveAndClose() {
		this.workingCopy.bobbyDirectoryPath = this.bobbyPathBox.getValue().trim();
		StillmapConfig live = StillmapMod.getConfig();
		live.unsavedAreaBehavior = this.workingCopy.unsavedAreaBehavior;
		live.defaultMergePolicy = this.workingCopy.defaultMergePolicy;
		live.allowEditingSavedChunks = this.workingCopy.allowEditingSavedChunks;
		live.disableMobSpawningInFrozenWorlds = this.workingCopy.disableMobSpawningInFrozenWorlds;
		live.freezeTicksInFrozenWorlds = this.workingCopy.freezeTicksInFrozenWorlds;
		live.verboseChunkLogging = this.workingCopy.verboseChunkLogging;
		live.bobbyDirectoryPath = this.workingCopy.bobbyDirectoryPath;
		StillmapMod.saveConfig();
		onClose();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		int centerX = this.width / 2;
		int leftX = centerX - 130;
		graphics.centeredText(this.font, this.title.getString(), centerX, 16, 0xFFFFFFFF);
		graphics.text(this.font, "Bobby Cache Folder Path (blank = default .bobby):", leftX, 194, 0xFFDDDDDD);
	}

	@Override
	public void onClose() {
		this.minecraft.setScreen(this.parent);
	}
}
