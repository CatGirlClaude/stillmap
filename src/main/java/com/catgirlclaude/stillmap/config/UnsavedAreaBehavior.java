package com.catgirlclaude.stillmap.config;

/**
 * Defines how Stillmap renders and handles chunks that do not exist in the saved region data
 * of a frozen singleplayer world.
 */
public enum UnsavedAreaBehavior {
	/**
	 * Unsaved chunks are served in-memory as completely empty air (void) and are never persisted to disk.
	 */
	EMPTY_VOID("empty_void", "screen.stillmap.behavior.empty_void"),

	/**
	 * Unsaved chunks immediately bordering any saved chunk are filled in-memory with invisible barrier blocks
	 * to prevent walking or flying into the void, while chunks further out remain empty air.
	 * Neither barrier chunks nor void chunks are ever written to disk.
	 */
	SAFE_BARRIER("safe_barrier", "screen.stillmap.behavior.safe_barrier");

	private final String id;
	private final String translationKey;

	UnsavedAreaBehavior(String id, String translationKey) {
		this.id = id;
		this.translationKey = translationKey;
	}

	public String id() {
		return id;
	}

	public String translationKey() {
		return translationKey;
	}

	public UnsavedAreaBehavior next() {
		UnsavedAreaBehavior[] values = values();
		return values[(ordinal() + 1) % values.length];
	}

	public static UnsavedAreaBehavior fromId(String id) {
		if (id == null) {
			return EMPTY_VOID;
		}
		for (UnsavedAreaBehavior value : values()) {
			if (value.id.equalsIgnoreCase(id) || value.name().equalsIgnoreCase(id)) {
				return value;
			}
		}
		return EMPTY_VOID;
	}
}
