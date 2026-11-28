package com.catgirlclaude.stillmap.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

/**
 * Marker metadata stored at {@code <worldDir>/stillmap_frozen.json} inside singleplayer worlds
 * created or frozen by Stillmap.
 */
public final class FrozenWorldMarker {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/Marker");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	public static final String FILE_NAME = "stillmap_frozen.json";

	public boolean frozen = true;
	public String sourceDisplayName = "";
	public String sourceCachePath = "";
	public String createdAtIso = Instant.now().toString();
	public String primaryDimension = "minecraft:overworld";
	public Integer spawnBlockX;
	public Integer spawnBlockY;
	public Integer spawnBlockZ;
	public int initialSavedChunkCount;
	public int initialRegionCount;

	public static Path markerFile(Path worldDir) {
		return worldDir.resolve(FILE_NAME);
	}

	public static boolean isFrozenWorld(Path worldDir) {
		return read(worldDir).map(m -> m.frozen).orElse(false);
	}

	public static Optional<FrozenWorldMarker> read(Path worldDir) {
		if (worldDir == null) {
			return Optional.empty();
		}
		Path file = markerFile(worldDir);
		if (!Files.isRegularFile(file)) {
			return Optional.empty();
		}
		try {
			String raw = Files.readString(file, StandardCharsets.UTF_8);
			FrozenWorldMarker marker = GSON.fromJson(raw, FrozenWorldMarker.class);
			return Optional.ofNullable(marker);
		} catch (IOException | JsonParseException e) {
			LOGGER.warn("Failed to read frozen world marker at {}: {}", file, e.getMessage());
			return Optional.empty();
		}
	}

	public static void write(Path worldDir, FrozenWorldMarker marker) throws IOException {
		Files.createDirectories(worldDir);
		Files.writeString(markerFile(worldDir), GSON.toJson(marker), StandardCharsets.UTF_8);
	}
}
