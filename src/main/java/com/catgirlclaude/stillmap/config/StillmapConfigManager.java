package com.catgirlclaude.stillmap.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Loads and persists {@link StillmapConfig} safely without crashing on missing or corrupted files.
 */
public final class StillmapConfigManager {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/Config");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final String FILE_NAME = "stillmap.json";

	private final Path configFile;
	private volatile StillmapConfig config;

	public StillmapConfigManager(Path configDir) {
		this.configFile = configDir.resolve(FILE_NAME);
		this.config = new StillmapConfig();
	}

	public Path getConfigFile() {
		return configFile;
	}

	public StillmapConfig getConfig() {
		return config;
	}

	public synchronized StillmapConfig load() {
		if (!Files.exists(configFile)) {
			config = new StillmapConfig();
			save();
			return config;
		}

		try {
			String raw = Files.readString(configFile, StandardCharsets.UTF_8);
			StillmapConfig parsed = GSON.fromJson(raw, StillmapConfig.class);
			if (parsed == null) {
				LOGGER.warn("Config file {} was empty; falling back to defaults.", configFile);
				config = new StillmapConfig();
			} else {
				// Normalize enum strings to valid values
				parsed.setUnsavedAreaBehavior(parsed.getUnsavedAreaBehavior());
				parsed.setDefaultMergePolicy(parsed.getDefaultMergePolicy());
				if (parsed.bobbyDirectoryPath == null) {
					parsed.bobbyDirectoryPath = "";
				}
				if (parsed.lastCapturedWorldName == null) {
					parsed.lastCapturedWorldName = "";
				}
				config = parsed;
			}
		} catch (IOException | JsonParseException e) {
			LOGGER.error("Failed to read config file {} ({}); backing up and using defaults.", configFile, e.getMessage());
			backupCorruptedFile();
			config = new StillmapConfig();
			save();
		}
		return config;
	}

	public synchronized void save() {
		try {
			Path parent = configFile.getParent();
			if (parent != null) {
				Files.createDirectories(parent);
			}
			String json = GSON.toJson(config);
			Path tmp = configFile.resolveSibling(FILE_NAME + ".tmp");
			Files.writeString(tmp, json, StandardCharsets.UTF_8);
			Files.move(tmp, configFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException atomicFailure) {
			// Fall back to non-atomic move on filesystems that do not support ATOMIC_MOVE
			try {
				String json = GSON.toJson(config);
				Files.writeString(configFile, json, StandardCharsets.UTF_8);
			} catch (IOException e) {
				LOGGER.error("Failed to write config file {}: {}", configFile, e.getMessage());
			}
		}
	}

	private void backupCorruptedFile() {
		try {
			Path backup = configFile.resolveSibling(FILE_NAME + ".corrupt");
			Files.copy(configFile, backup, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException ignored) {
		}
	}
}
