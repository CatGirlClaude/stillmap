package com.catgirlclaude.stillmap;

import com.catgirlclaude.stillmap.config.StillmapConfig;
import com.catgirlclaude.stillmap.config.StillmapConfigManager;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/**
 * Core mod constants and configuration access for Stillmap.
 */
public final class StillmapMod {
	public static final String MOD_ID = "stillmap";
	public static final String MOD_NAME = "Stillmap";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_NAME);

	private static StillmapConfigManager configManager;

	private StillmapMod() {
	}

	public static synchronized void initConfig() {
		if (configManager == null) {
			Path configDir = FabricLoader.getInstance().getConfigDir();
			configManager = new StillmapConfigManager(configDir);
			configManager.load();
			LOGGER.info("Stillmap config loaded from {} (unsavedAreaBehavior={}, allowEditingSavedChunks={})",
					configManager.getConfigFile(),
					configManager.getConfig().getUnsavedAreaBehavior().id(),
					configManager.getConfig().allowEditingSavedChunks);
		}
	}

	public static StillmapConfig getConfig() {
		if (configManager == null) {
			initConfig();
		}
		return configManager.getConfig();
	}

	public static void saveConfig() {
		if (configManager != null) {
			configManager.save();
		}
	}

	public static Path resolveBobbyDirectory(Minecraft minecraft) {
		Path gameDir = minecraft != null && minecraft.gameDirectory != null
				? minecraft.gameDirectory.toPath()
				: FabricLoader.getInstance().getGameDir();
		return getConfig().resolveBobbyDirectory(gameDir);
	}
}
