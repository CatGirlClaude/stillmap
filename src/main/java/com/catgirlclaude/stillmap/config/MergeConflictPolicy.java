package com.catgirlclaude.stillmap.config;

/**
 * Determines how duplicate chunks at the same coordinates are resolved when merging
 * multiple server captures into a single world.
 */
public enum MergeConflictPolicy {
	/**
	 * Overwrite any existing chunk at the same coordinate with the newly captured chunk.
	 */
	PREFER_LATEST("prefer_latest", "screen.stillmap.merge.prefer_latest"),

	/**
	 * Preserve already-captured chunks and only add coordinates that are missing.
	 */
	KEEP_EXISTING("keep_existing", "screen.stillmap.merge.keep_existing");

	private final String id;
	private final String translationKey;

	MergeConflictPolicy(String id, String translationKey) {
		this.id = id;
		this.translationKey = translationKey;
	}

	public String id() {
		return id;
	}

	public String translationKey() {
		return translationKey;
	}

	public MergeConflictPolicy next() {
		MergeConflictPolicy[] values = values();
		return values[(ordinal() + 1) % values.length];
	}

	public static MergeConflictPolicy fromId(String id) {
		if (id == null) {
			return PREFER_LATEST;
		}
		for (MergeConflictPolicy value : values()) {
			if (value.id.equalsIgnoreCase(id) || value.name().equalsIgnoreCase(id)) {
				return value;
			}
		}
		return PREFER_LATEST;
	}
}
