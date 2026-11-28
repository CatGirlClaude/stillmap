package com.catgirlclaude.stillmap.config;

import java.nio.file.Path;

/**
 * JSON-serializable configuration for Stillmap, stored at {@code <gameDir>/config/stillmap.json}.
 */
public class StillmapConfig {
	/**
	 * Behavior for unsaved chunks in frozen singleplayer worlds: {@code empty_void} or {@code safe_barrier}.
	 */
	public String unsavedAreaBehavior = UnsavedAreaBehavior.EMPTY_VOID.id();

	/**
	 * Custom path to the Bobby cache directory. Empty string uses {@code <gameDir>/.bobby}.
	 */
	public String bobbyDirectoryPath = "";

	/**
	 * Default conflict resolution strategy when capturing/merging chunks into an existing saved world.
	 */
	public String defaultMergePolicy = MergeConflictPolicy.PREFER_LATEST.id();

	/**
	 * When false (default), frozen worlds are completely read-only for chunk terrain so nothing modifies
	 * region files on disk. When true, edits to ALREADY-SAVED chunks may be persisted, while unsaved chunks
	 * and new region files are still strictly forbidden.
	 */
	public boolean allowEditingSavedChunks = false;

	/**
	 * Default GLFW key code for opening the quick server-capture screen (default: F8 = 297).
	 * Can also be rebound in Minecraft's Controls menu.
	 */
	public int defaultCaptureKeyCode = 297;

	/**
	 * Default GLFW key code for opening the Stillmap Bobby/Captured Worlds browser (default: F7 = 296).
	 * Can also be rebound in Minecraft's Controls menu.
	 */
	public int defaultBrowserKeyCode = 296;

	/**
	 * When true (default), disables mob/monster/patrol/phantom/trader/warden spawning and raids
	 * automatically when opening a frozen world.
	 */
	public boolean disableMobSpawningInFrozenWorlds = true;

	/**
	 * When true (default), freezes server ticks ({@code /tick freeze}) automatically when opening
	 * a frozen world so fluids, falling blocks, fire, and mobs stay completely still until unfrozen.
	 */
	public boolean freezeTicksInFrozenWorlds = true;

	/**
	 * Remembers the last world name used for on-demand server map capture so repeated captures
	 * while exploring a large map default to the same world automatically.
	 */
	public String lastCapturedWorldName = "";

	/**
	 * Logs every individual skipped chunk generation and blocked disk write at INFO level when true.
	 * When false, Stillmap logs periodic summaries at INFO and individual chunks at DEBUG.
	 */
	public boolean verboseChunkLogging = false;

	public UnsavedAreaBehavior getUnsavedAreaBehavior() {
		return UnsavedAreaBehavior.fromId(unsavedAreaBehavior);
	}

	public void setUnsavedAreaBehavior(UnsavedAreaBehavior behavior) {
		this.unsavedAreaBehavior = (behavior == null ? UnsavedAreaBehavior.EMPTY_VOID : behavior).id();
	}

	public MergeConflictPolicy getDefaultMergePolicy() {
		return MergeConflictPolicy.fromId(defaultMergePolicy);
	}

	public void setDefaultMergePolicy(MergeConflictPolicy policy) {
		this.defaultMergePolicy = (policy == null ? MergeConflictPolicy.PREFER_LATEST : policy).id();
	}

	/**
	 * Resolves the configured Bobby cache directory relative to the game directory unless an absolute path is provided.
	 */
	public Path resolveBobbyDirectory(Path gameDirectory) {
		if (bobbyDirectoryPath == null || bobbyDirectoryPath.isBlank()) {
			return gameDirectory.resolve(".bobby");
		}
		Path configured = Path.of(bobbyDirectoryPath.trim());
		return configured.isAbsolute() ? configured : gameDirectory.resolve(configured);
	}

	public StillmapConfig copy() {
		StillmapConfig copy = new StillmapConfig();
		copy.unsavedAreaBehavior = this.unsavedAreaBehavior;
		copy.bobbyDirectoryPath = this.bobbyDirectoryPath;
		copy.defaultMergePolicy = this.defaultMergePolicy;
		copy.allowEditingSavedChunks = this.allowEditingSavedChunks;
		copy.disableMobSpawningInFrozenWorlds = this.disableMobSpawningInFrozenWorlds;
		copy.freezeTicksInFrozenWorlds = this.freezeTicksInFrozenWorlds;
		copy.defaultCaptureKeyCode = this.defaultCaptureKeyCode;
		copy.defaultBrowserKeyCode = this.defaultBrowserKeyCode;
		copy.lastCapturedWorldName = this.lastCapturedWorldName;
		copy.verboseChunkLogging = this.verboseChunkLogging;
		return copy;
	}
}
