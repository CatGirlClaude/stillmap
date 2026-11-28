package com.catgirlclaude.stillmap.ui;

import com.catgirlclaude.stillmap.StillmapMod;
import com.catgirlclaude.stillmap.bobby.BobbyCacheEntry;
import com.catgirlclaude.stillmap.capture.CapturedWorldManager;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/**
 * Modal screen for renaming a Stillmap-captured world inside {@code .bobby}.
 */
public class RenameCapturedWorldScreen extends Screen {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/RenameUI");

	private final BobbyWorldsScreen parent;
	private final BobbyCacheEntry entry;
	private EditBox nameBox;
	private String errorMessage = "";

	public RenameCapturedWorldScreen(BobbyWorldsScreen parent, BobbyCacheEntry entry) {
		super(Component.translatable("screen.stillmap.rename.title"));
		this.parent = parent;
		this.entry = entry;
	}

	@Override
	protected void init() {
		int centerX = this.width / 2;
		int leftX = centerX - 120;

		this.nameBox = new EditBox(this.font, leftX, 90, 240, 20,
				Component.translatable("screen.stillmap.rename.new_name"));
		this.nameBox.setMaxLength(120);
		this.nameBox.setValue(this.entry.displayName());
		this.addRenderableWidget(this.nameBox);

		this.addRenderableWidget(
				Button.builder(Component.translatable("screen.stillmap.worlds.rename"), button -> doRename())
						.bounds(leftX, 122, 116, 20)
						.build()
		);

		this.addRenderableWidget(
				Button.builder(Component.translatable("gui.cancel"), button -> onClose())
						.bounds(leftX + 124, 122, 116, 20)
						.build()
		);

		this.setInitialFocus(this.nameBox);
	}

	private void doRename() {
		String newName = this.nameBox.getValue().trim();
		if (newName.isEmpty()) {
			this.errorMessage = "World name cannot be empty.";
			return;
		}
		try {
			Path bobbyDir = StillmapMod.resolveBobbyDirectory(this.minecraft);
			CapturedWorldManager.renameCapturedWorld(bobbyDir, this.entry, newName);
			this.parent.setStatus("Renamed '" + this.entry.displayName() + "' to '" + newName + "'.", 0xFF88FF88);
			this.minecraft.setScreen(this.parent);
		} catch (Exception e) {
			LOGGER.error("Failed to rename captured world: {}", e.getMessage(), e);
			this.errorMessage = e.getMessage();
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		int centerX = this.width / 2;
		graphics.centeredText(this.font, this.title.getString(), centerX, 36, 0xFFFFFFFF);
		graphics.centeredText(this.font, "Renaming: " + this.entry.displayName(), centerX, 60, 0xFFAAAAAA);
		if (!this.errorMessage.isEmpty()) {
			graphics.centeredText(this.font, this.errorMessage, centerX, 154, 0xFFFF6666);
		}
	}

	@Override
	public void onClose() {
		this.minecraft.setScreen(this.parent);
	}
}
