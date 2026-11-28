package com.catgirlclaude.stillmap.ui;

import com.catgirlclaude.stillmap.StillmapMod;
import com.catgirlclaude.stillmap.bobby.BobbyCacheEntry;
import com.catgirlclaude.stillmap.bobby.BobbyCacheScanner;
import com.catgirlclaude.stillmap.bobby.CaptureMetadata;
import com.catgirlclaude.stillmap.bobby.FrozenWorldCreator;
import com.catgirlclaude.stillmap.capture.CapturedWorldManager;
import com.catgirlclaude.stillmap.storage.ChunkCoord;
import com.catgirlclaude.stillmap.storage.RegionHeaderInspector;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

/**
 * Main Stillmap browser listing all worlds found in the {@code .bobby} cache folder
 * (both Bobby-cached servers and Stillmap on-demand server captures) with a saved-terrain minimap preview.
 */
public class BobbyWorldsScreen extends Screen {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/UI");
	private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
			.withZone(ZoneId.systemDefault());

	private final Screen parent;
	private WorldEntryList entryList;
	private BobbyCacheScanner.ScanResult scanResult;

	private Button openFrozenButton;
	private Button captureIntoButton;
	private Button renameButton;
	private Button deleteButton;

	private String statusMessage = "";
	private int statusColor = 0xFFAAAAAA;
	private String pendingDeleteEntryId = null;

	// Cached minimap preview for the currently selected world
	private String previewEntryId = null;
	private String previewDimension = "";
	private Set<Long> previewChunks = Set.of();
	private String previewBoundsText = "";
	private boolean showPreviewPanel;
	private int previewX;
	private int previewY;
	private int previewSize;

	public BobbyWorldsScreen(Screen parent) {
		super(Component.translatable("screen.stillmap.worlds.title"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		Path bobbyDir = StillmapMod.resolveBobbyDirectory(this.minecraft);
		this.scanResult = BobbyCacheScanner.scan(bobbyDir);
		this.pendingDeleteEntryId = null;
		this.previewEntryId = null;
		this.previewChunks = Set.of();
		this.previewDimension = "";
		this.previewBoundsText = "";

		if (this.scanResult.directoryMissing()) {
			setStatus("Bobby folder not found at " + bobbyDir + " — capture a server map or run Bobby first.", 0xFFFFCC66);
		} else if (this.scanResult.entries().isEmpty()) {
			setStatus("No cached worlds found in " + bobbyDir + ".", 0xFFFFCC66);
		} else if (!this.scanResult.warnings().isEmpty()) {
			setStatus(this.scanResult.warnings().getFirst(), 0xFFFFCC66);
		} else if (this.statusMessage.isEmpty()) {
			setStatus("Found " + this.scanResult.entries().size() + " world(s) in " + bobbyDir
					+ "  |  Unsaved mode: " + StillmapMod.getConfig().getUnsavedAreaBehavior().id(), 0xFFAAAAAA);
		}

		int listTop = 44;
		int listBottom = this.height - 62;
		int listHeight = Math.max(40, listBottom - listTop);

		this.showPreviewPanel = this.width >= 470 && listHeight >= 90;
		int listWidth;
		if (this.showPreviewPanel) {
			this.previewSize = Math.min(144, Math.max(88, listHeight - 34));
			this.previewX = this.width - this.previewSize - 14;
			this.previewY = listTop + 14;
			listWidth = this.previewX - 10;
		} else {
			listWidth = this.width;
		}

		this.entryList = new WorldEntryList(this.minecraft, listWidth, listHeight, listTop, 42);
		for (BobbyCacheEntry entry : this.scanResult.entries()) {
			this.entryList.addWorldEntry(entry);
		}
		this.addRenderableWidget(this.entryList);

		int centerX = this.width / 2;
		int row1Y = this.height - 52;
		int row2Y = this.height - 28;

		this.openFrozenButton = this.addRenderableWidget(
				Button.builder(Component.translatable("screen.stillmap.worlds.open_frozen"), button -> openSelectedWorld())
						.bounds(centerX - 185, row1Y, 125, 20)
						.build()
		);

		this.captureIntoButton = this.addRenderableWidget(
				Button.builder(Component.translatable("screen.stillmap.worlds.resave"), button -> openCaptureForSelected())
						.bounds(centerX - 55, row1Y, 100, 20)
						.build()
		);

		this.renameButton = this.addRenderableWidget(
				Button.builder(Component.translatable("screen.stillmap.worlds.rename"), button -> renameSelected())
						.bounds(centerX + 50, row1Y, 62, 20)
						.build()
		);

		this.deleteButton = this.addRenderableWidget(
				Button.builder(Component.translatable("screen.stillmap.worlds.delete"), button -> deleteSelected())
						.bounds(centerX + 117, row1Y, 68, 20)
						.build()
		);

		this.addRenderableWidget(
				Button.builder(Component.translatable("screen.stillmap.worlds.settings"), button ->
								this.minecraft.setScreen(new StillmapConfigScreen(this)))
						.bounds(centerX - 185, row2Y, 118, 20)
						.build()
		);

		this.addRenderableWidget(
				Button.builder(Component.translatable("screen.stillmap.worlds.refresh"), button -> refreshEntries())
						.bounds(centerX - 62, row2Y, 124, 20)
						.build()
		);

		this.addRenderableWidget(
				Button.builder(Component.translatable("gui.done"), button -> onClose())
						.bounds(centerX + 67, row2Y, 118, 20)
						.build()
		);

		updateButtonStates();
	}

	private void refreshEntries() {
		this.statusMessage = "";
		this.rebuildWidgets();
	}

	private BobbyCacheEntry getSelectedCacheEntry() {
		WorldEntryList.WorldRow selected = this.entryList != null ? this.entryList.getSelected() : null;
		return selected != null ? selected.entry : null;
	}

	private void updateButtonStates() {
		BobbyCacheEntry selected = getSelectedCacheEntry();
		boolean hasSelection = selected != null;
		boolean isCapture = hasSelection && selected.stillmapCapture();
		boolean inWorld = this.minecraft.level != null;

		if (this.openFrozenButton != null) {
			this.openFrozenButton.active = hasSelection && !inWorld;
		}
		if (this.captureIntoButton != null) {
			this.captureIntoButton.active = inWorld;
		}
		if (this.renameButton != null) {
			this.renameButton.active = isCapture;
		}
		if (this.deleteButton != null) {
			this.deleteButton.active = isCapture;
			boolean confirming = isCapture && selected.id().equals(this.pendingDeleteEntryId);
			this.deleteButton.setMessage(Component.translatable(
					confirming ? "screen.stillmap.worlds.delete_confirm" : "screen.stillmap.worlds.delete"
			));
		}
		refreshPreviewForSelection(selected);
	}

	private void refreshPreviewForSelection(BobbyCacheEntry selected) {
		if (!this.showPreviewPanel || selected == null) {
			this.previewEntryId = null;
			this.previewChunks = Set.of();
			this.previewDimension = "";
			this.previewBoundsText = "";
			return;
		}
		if (selected.id().equals(this.previewEntryId)) {
			return;
		}
		this.previewEntryId = selected.id();
		String dim = selected.dimensionRegionDirs().containsKey("minecraft:overworld")
				? "minecraft:overworld"
				: selected.dimensionRegionDirs().keySet().iterator().next();
		this.previewDimension = dim.startsWith("minecraft:") ? dim.substring("minecraft:".length()) : dim;
		Path regionDir = selected.dimensionRegionDirs().get(dim);
		RegionHeaderInspector.DirectoryScanSummary summary = RegionHeaderInspector.scanDirectory(regionDir);
		this.previewChunks = summary.packedChunks();

		if (this.previewChunks.isEmpty()) {
			this.previewBoundsText = "0 chunks";
		} else {
			int minCx = Integer.MAX_VALUE, maxCx = Integer.MIN_VALUE;
			int minCz = Integer.MAX_VALUE, maxCz = Integer.MIN_VALUE;
			for (long packed : this.previewChunks) {
				int cx = ChunkCoord.unpackX(packed);
				int cz = ChunkCoord.unpackZ(packed);
				if (cx < minCx) minCx = cx;
				if (cx > maxCx) maxCx = cx;
				if (cz < minCz) minCz = cz;
				if (cz > maxCz) maxCz = cz;
			}
			this.previewBoundsText = "X:" + (minCx << 4) + ".." + ((maxCx << 4) + 15)
					+ " Z:" + (minCz << 4) + ".." + ((maxCz << 4) + 15);
		}
	}

	private void openSelectedWorld() {
		BobbyCacheEntry selected = getSelectedCacheEntry();
		if (selected == null) {
			return;
		}
		if (this.minecraft.level != null) {
			setStatus("Disconnect from your current world before opening a frozen singleplayer world.", 0xFFFF6666);
			return;
		}
		try {
			FrozenWorldCreator.createAndLaunchFrozenWorld(this.minecraft, selected, null, this);
		} catch (Exception e) {
			LOGGER.error("Failed to create/open frozen world from {}: {}", selected.displayName(), e.getMessage(), e);
			setStatus("Error opening world: " + e.getMessage(), 0xFFFF6666);
		}
	}

	private void openCaptureForSelected() {
		if (this.minecraft.level == null) {
			setStatus("Join a server or world first to capture loaded chunks.", 0xFFFFCC66);
			return;
		}
		BobbyCacheEntry selected = getSelectedCacheEntry();
		String prefillName = (selected != null && selected.stillmapCapture())
				? selected.displayName()
				: null;
		this.minecraft.setScreen(new CaptureServerMapScreen(this, prefillName));
	}

	private void renameSelected() {
		BobbyCacheEntry selected = getSelectedCacheEntry();
		if (selected == null || !selected.stillmapCapture()) {
			return;
		}
		this.minecraft.setScreen(new RenameCapturedWorldScreen(this, selected));
	}

	private void deleteSelected() {
		BobbyCacheEntry selected = getSelectedCacheEntry();
		if (selected == null || !selected.stillmapCapture()) {
			return;
		}
		if (!selected.id().equals(this.pendingDeleteEntryId)) {
			this.pendingDeleteEntryId = selected.id();
			setStatus("Click 'Confirm?' again to permanently delete captured world '" + selected.displayName() + "'.", 0xFFFF8866);
			updateButtonStates();
			return;
		}
		try {
			Path bobbyDir = StillmapMod.resolveBobbyDirectory(this.minecraft);
			CapturedWorldManager.deleteCapturedWorld(bobbyDir, selected);
			this.pendingDeleteEntryId = null;
			setStatus("Deleted captured world '" + selected.displayName() + "'.", 0xFF88FF88);
			this.rebuildWidgets();
		} catch (Exception e) {
			LOGGER.error("Failed to delete captured world {}: {}", selected.displayName(), e.getMessage(), e);
			setStatus("Delete failed: " + e.getMessage(), 0xFFFF6666);
		}
	}

	public void setStatus(String message, int color) {
		this.statusMessage = message == null ? "" : message;
		this.statusColor = color;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		graphics.centeredText(this.font, this.title.getString(), this.width / 2, 10, 0xFFFFFFFF);
		if (!this.statusMessage.isEmpty()) {
			String clipped = this.font.plainSubstrByWidth(this.statusMessage, Math.max(120, this.width - 24));
			graphics.centeredText(this.font, clipped, this.width / 2, 26, this.statusColor);
		}
		if (this.showPreviewPanel) {
			String header = this.previewDimension.isEmpty() ? "Terrain Preview" : "Preview (" + this.previewDimension + ")";
			graphics.text(this.font, this.font.plainSubstrByWidth(header, this.previewSize),
					this.previewX, this.previewY - 11, 0xFFDDDDDD);
			ChunkCoverageMapRenderer.render(
					graphics,
					this.font,
					this.previewX,
					this.previewY,
					this.previewSize,
					this.previewSize,
					this.previewChunks,
					Set.of(),
					null,
					"Select a world"
			);
			if (!this.previewBoundsText.isEmpty()) {
				String boundsClipped = this.font.plainSubstrByWidth(this.previewBoundsText, this.previewSize);
				graphics.text(this.font, boundsClipped, this.previewX, this.previewY + this.previewSize + 4, 0xFFAAAAAA);
			}
		}
	}

	@Override
	public void onClose() {
		this.minecraft.setScreen(this.parent);
	}

	private final class WorldEntryList extends ObjectSelectionList<WorldEntryList.WorldRow> {
		public WorldEntryList(Minecraft minecraft, int width, int height, int y, int itemHeight) {
			super(minecraft, width, height, y, itemHeight);
		}

		public void addWorldEntry(BobbyCacheEntry entry) {
			this.addEntry(new WorldRow(entry));
		}

		@Override
		public int getRowWidth() {
			return Math.min(350, this.getWidth() - 28);
		}

		@Override
		public void setSelected(WorldRow entry) {
			super.setSelected(entry);
			BobbyWorldsScreen.this.pendingDeleteEntryId = null;
			BobbyWorldsScreen.this.updateButtonStates();
		}

		private final class WorldRow extends ObjectSelectionList.Entry<WorldRow> {
			private final BobbyCacheEntry entry;
			private final String badge;
			private final int badgeColor;
			private final String statsLine;
			private final String detailLine;

			private WorldRow(BobbyCacheEntry entry) {
				this.entry = entry;
				this.badge = entry.stillmapCapture() ? "[Captured]" : "[Bobby]";
				this.badgeColor = entry.stillmapCapture() ? 0xFF55FFFF : 0xFF88FF88;

				String dims = String.join(", ", entry.dimensionRegionDirs().keySet().stream()
						.map(d -> d.startsWith("minecraft:") ? d.substring("minecraft:".length()) : d)
						.toList());
				this.statsLine = entry.savedChunkCount() + " chunks  •  "
						+ entry.regionFileCount() + " region(s)  •  "
						+ entry.formattedSize() + "  •  " + dims;

				String modified = entry.lastModifiedMillis() > 0
						? DATE_FORMAT.format(Instant.ofEpochMilli(entry.lastModifiedMillis()))
						: "Unknown date";
				if (entry.stillmapCapture() && entry.captureMetadata() != null && !entry.captureMetadata().sources.isEmpty()) {
					List<CaptureMetadata.CaptureSourceRecord> sources = entry.captureMetadata().sources;
					CaptureMetadata.CaptureSourceRecord latest = sources.getLast();
					this.detailLine = "Updated: " + modified + "  •  " + sources.size()
							+ " source(s), latest: " + latest.label;
				} else {
					this.detailLine = "Modified: " + modified + "  •  Seed hash: " + entry.seedHash();
				}
			}

			@Override
			public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float partialTick) {
				int left = this.getContentX() + 4;
				int top = this.getContentY() + 2;
				int maxWidth = Math.max(80, this.getContentWidth() - 8);

				graphics.text(BobbyWorldsScreen.this.font, this.badge, left, top, this.badgeColor);
				int badgeWidth = BobbyWorldsScreen.this.font.width(this.badge + " ");
				String titleText = BobbyWorldsScreen.this.font.plainSubstrByWidth(
						entry.displayName(), Math.max(40, maxWidth - badgeWidth));
				graphics.text(BobbyWorldsScreen.this.font, titleText, left + badgeWidth, top, 0xFFFFFFFF);

				String statsClipped = BobbyWorldsScreen.this.font.plainSubstrByWidth(this.statsLine, maxWidth);
				graphics.text(BobbyWorldsScreen.this.font, statsClipped, left, top + 12, 0xFFCCCCCC);

				String detailClipped = BobbyWorldsScreen.this.font.plainSubstrByWidth(this.detailLine, maxWidth);
				graphics.text(BobbyWorldsScreen.this.font, detailClipped, left, top + 24, 0xFF999999);
			}

			@Override
			public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
				WorldEntryList.this.setSelected(this);
				if (doubleClick && BobbyWorldsScreen.this.minecraft.level == null) {
					BobbyWorldsScreen.this.openSelectedWorld();
				}
				return true;
			}

			@Override
			public Component getNarration() {
				return Component.literal(entry.displayName());
			}
		}
	}
}
