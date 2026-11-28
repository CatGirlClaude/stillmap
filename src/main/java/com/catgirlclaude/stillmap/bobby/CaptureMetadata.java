package com.catgirlclaude.stillmap.bobby;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Optional metadata stored at {@code .bobby/<worldFolder>/stillmap_capture.json} for maps
 * created or updated by Stillmap's on-demand server capture feature.
 * <p>
 * Tracks individual sub-server / instance captures (e.g. Hypixel SkyBlock islands such as
 * {@code "Hub - hub 3"} and {@code "Private Island"}) merged under the same world name.
 */
public final class CaptureMetadata {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/CaptureMeta");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	public static final String FILE_NAME = "stillmap_capture.json";

	public String worldName = "";
	public String serverAddress = "";
	public String seedHash = "0";
	public String createdAtIso = Instant.now().toString();
	public String updatedAtIso = Instant.now().toString();
	public List<CaptureSourceRecord> sources = new ArrayList<>();

	public static final class CaptureSourceRecord {
		public String label = "";
		public String serverAddress = "";
		public String dimension = "minecraft:overworld";
		public String capturedAtIso = Instant.now().toString();
		public int chunksCaptured;
		public int chunksAdded;
		public int chunksOverwritten;
		public int chunksSkippedDuplicate;
		public int centerChunkX;
		public int centerChunkZ;
	}

	public static Path metaFile(Path worldRootDir) {
		return worldRootDir.resolve(FILE_NAME);
	}

	public static Optional<CaptureMetadata> read(Path worldRootDir) {
		if (worldRootDir == null) {
			return Optional.empty();
		}
		Path file = metaFile(worldRootDir);
		if (!Files.isRegularFile(file)) {
			return Optional.empty();
		}
		try {
			String raw = Files.readString(file, StandardCharsets.UTF_8);
			CaptureMetadata meta = GSON.fromJson(raw, CaptureMetadata.class);
			if (meta != null && meta.sources == null) {
				meta.sources = new ArrayList<>();
			}
			return Optional.ofNullable(meta);
		} catch (IOException | JsonParseException e) {
			LOGGER.warn("Failed to read capture metadata {}: {}", file, e.getMessage());
			return Optional.empty();
		}
	}

	public static void write(Path worldRootDir, CaptureMetadata metadata) throws IOException {
		Files.createDirectories(worldRootDir);
		metadata.updatedAtIso = Instant.now().toString();
		Files.writeString(metaFile(worldRootDir), GSON.toJson(metadata), StandardCharsets.UTF_8);
	}
}
