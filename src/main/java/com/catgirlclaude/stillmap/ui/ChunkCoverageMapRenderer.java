package com.catgirlclaude.stillmap.ui;

import com.catgirlclaude.stillmap.storage.ChunkCoord;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Set;

/**
 * Renders a crisp 2D top-down chunk coverage preview / minimap using {@link GuiGraphicsExtractor}.
 * <p>
 * Supports showing:
 * <ul>
 *   <li>Already-saved chunks (green)</li>
 *   <li>Newly loaded chunks about to be captured (cyan)</li>
 *   <li>Overlapping saved + loaded chunks (amber/yellow)</li>
 *   <li>Optional current player chunk marker (red crosshair)</li>
 * </ul>
 */
public final class ChunkCoverageMapRenderer {
	public static final int COLOR_BG = 0xCC10141A;
	public static final int COLOR_BORDER = 0xFF4A5568;
	public static final int COLOR_GRID = 0x33334455;
	public static final int COLOR_SAVED = 0xFF38C96A;
	public static final int COLOR_NEW_LOADED = 0xFF44D8FF;
	public static final int COLOR_OVERLAP = 0xFFFFCC44;
	public static final int COLOR_PLAYER = 0xFFFF4444;

	private ChunkCoverageMapRenderer() {
	}

	/**
	 * Renders a chunk coverage minimap inside the rectangle {@code (x, y, width, height)}.
	 *
	 * @param savedChunks   packed {@link ChunkCoord}s already saved on disk
	 * @param loadedChunks  optional packed {@link ChunkCoord}s currently loaded in client render distance (may be empty)
	 * @param playerChunk   optional current player chunk position (may be null)
	 * @param emptyLabel    text shown centered when both sets are empty
	 */
	public static void render(
			GuiGraphicsExtractor graphics,
			Font font,
			int x,
			int y,
			int width,
			int height,
			Set<Long> savedChunks,
			Set<Long> loadedChunks,
			ChunkCoord playerChunk,
			String emptyLabel
	) {
		graphics.fill(x, y, x + width, y + height, COLOR_BG);
		graphics.outline(x, y, width, height, COLOR_BORDER);

		boolean hasSaved = savedChunks != null && !savedChunks.isEmpty();
		boolean hasLoaded = loadedChunks != null && !loadedChunks.isEmpty();
		if (!hasSaved && !hasLoaded) {
			if (emptyLabel != null && !emptyLabel.isEmpty()) {
				String clipped = font.plainSubstrByWidth(emptyLabel, Math.max(20, width - 8));
				graphics.centeredText(font, clipped, x + width / 2, y + height / 2 - 4, 0xFF888888);
			}
			return;
		}

		int minCx = Integer.MAX_VALUE;
		int maxCx = Integer.MIN_VALUE;
		int minCz = Integer.MAX_VALUE;
		int maxCz = Integer.MIN_VALUE;

		if (hasSaved) {
			for (long packed : savedChunks) {
				int cx = ChunkCoord.unpackX(packed);
				int cz = ChunkCoord.unpackZ(packed);
				if (cx < minCx) minCx = cx;
				if (cx > maxCx) maxCx = cx;
				if (cz < minCz) minCz = cz;
				if (cz > maxCz) maxCz = cz;
			}
		}
		if (hasLoaded) {
			for (long packed : loadedChunks) {
				int cx = ChunkCoord.unpackX(packed);
				int cz = ChunkCoord.unpackZ(packed);
				if (cx < minCx) minCx = cx;
				if (cx > maxCx) maxCx = cx;
				if (cz < minCz) minCz = cz;
				if (cz > maxCz) maxCz = cz;
			}
		}
		if (playerChunk != null) {
			if (playerChunk.x() < minCx) minCx = playerChunk.x();
			if (playerChunk.x() > maxCx) maxCx = playerChunk.x();
			if (playerChunk.z() < minCz) minCz = playerChunk.z();
			if (playerChunk.z() > maxCz) maxCz = playerChunk.z();
		}

		// Add a 1-chunk margin around the bounding box
		minCx -= 1;
		maxCx += 1;
		minCz -= 1;
		maxCz += 1;

		int spanX = Math.max(1, maxCx - minCx + 1);
		int spanZ = Math.max(1, maxCz - minCz + 1);
		int pad = 4;
		int innerW = Math.max(8, width - pad * 2);
		int innerH = Math.max(8, height - pad * 2);

		double scale = Math.min((double) innerW / spanX, (double) innerH / spanZ);
		double drawnW = spanX * scale;
		double drawnH = spanZ * scale;
		double originX = x + pad + (innerW - drawnW) / 2.0;
		double originY = y + pad + (innerH - drawnH) / 2.0;

		// Subtle center crosshair lines
		graphics.fill(x + 1, y + height / 2, x + width - 1, y + height / 2 + 1, COLOR_GRID);
		graphics.fill(x + width / 2, y + 1, x + width / 2 + 1, y + height - 1, COLOR_GRID);

		int cellSize = Math.max(1, (int) Math.ceil(scale));
		if (cellSize > 1 && scale >= 3.0) {
			cellSize = Math.max(1, (int) Math.floor(scale));
		}

		// 1. Draw saved chunks (green)
		if (hasSaved) {
			for (long packed : savedChunks) {
				int cx = ChunkCoord.unpackX(packed);
				int cz = ChunkCoord.unpackZ(packed);
				int px = (int) Math.floor(originX + (cx - minCx) * scale);
				int py = (int) Math.floor(originY + (cz - minCz) * scale);
				int color = (hasLoaded && loadedChunks.contains(packed)) ? COLOR_OVERLAP : COLOR_SAVED;
				graphics.fill(px, py, Math.min(x + width - 1, px + cellSize), Math.min(y + height - 1, py + cellSize), color);
			}
		}

		// 2. Draw newly loaded chunks not yet saved (cyan)
		if (hasLoaded) {
			for (long packed : loadedChunks) {
				if (hasSaved && savedChunks.contains(packed)) {
					continue;
				}
				int cx = ChunkCoord.unpackX(packed);
				int cz = ChunkCoord.unpackZ(packed);
				int px = (int) Math.floor(originX + (cx - minCx) * scale);
				int py = (int) Math.floor(originY + (cz - minCz) * scale);
				graphics.fill(px, py, Math.min(x + width - 1, px + cellSize), Math.min(y + height - 1, py + cellSize), COLOR_NEW_LOADED);
			}
		}

		// 3. Draw player marker crosshair (red)
		if (playerChunk != null) {
			int px = (int) Math.round(originX + (playerChunk.x() - minCx + 0.5) * scale);
			int py = (int) Math.round(originY + (playerChunk.z() - minCz + 0.5) * scale);
			graphics.fill(Math.max(x + 1, px - 2), py, Math.min(x + width - 1, px + 3), py + 1, COLOR_PLAYER);
			graphics.fill(px, Math.max(y + 1, py - 2), px + 1, Math.min(y + height - 1, py + 3), COLOR_PLAYER);
		}

		// North indicator
		graphics.text(font, "N", x + width - 10, y + 3, 0xAAFFFFFF);
	}
}
