package com.catgirlclaude.stillmap;

import com.catgirlclaude.stillmap.capture.ServerMapCaptureService;
import com.catgirlclaude.stillmap.chunk.FrozenChunkPolicy;
import com.catgirlclaude.stillmap.chunk.FrozenWorldManager;
import com.catgirlclaude.stillmap.chunk.FrozenWorldSession;
import com.catgirlclaude.stillmap.config.StillmapConfig;
import com.catgirlclaude.stillmap.ui.BobbyWorldsScreen;
import com.catgirlclaude.stillmap.ui.CaptureServerMapScreen;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Client-side entrypoint for Stillmap. Registers keybinds, Singleplayer screen button,
 * client commands, and integrated-server lifecycle cleanup hooks.
 */
public class StillmapClient implements ClientModInitializer {
	private static KeyMapping openWorldsKey;
	private static KeyMapping captureMapKey;

	@Override
	public void onInitializeClient() {
		StillmapMod.initConfig();
		StillmapConfig config = StillmapMod.getConfig();

		registerLifecycleHooks();
		registerKeyMappings(config);
		registerScreenHooks();
		registerClientCommands();

		StillmapMod.LOGGER.info("Stillmap initialized (client-side only).");
	}

	private void registerLifecycleHooks() {
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> FrozenWorldManager.onServerStopped());
	}

	private void registerKeyMappings(StillmapConfig config) {
		KeyMapping.Category category = KeyMapping.Category.register(
				Identifier.fromNamespaceAndPath(StillmapMod.MOD_ID, "main")
		);

		openWorldsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.stillmap.open_worlds",
				InputConstants.Type.KEYSYM,
				config.defaultBrowserKeyCode,
				category
		));

		captureMapKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.stillmap.capture_map",
				InputConstants.Type.KEYSYM,
				config.defaultCaptureKeyCode,
				category
		));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (openWorldsKey.consumeClick()) {
				client.setScreen(new BobbyWorldsScreen(client.screen));
			}
			while (captureMapKey.consumeClick()) {
				if (client.level != null) {
					client.setScreen(new CaptureServerMapScreen(client.screen, null));
				}
			}
		});
	}

	private void registerScreenHooks() {
		ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
			if (screen instanceof SelectWorldScreen) {
				Button stillmapButton = Button.builder(
								Component.translatable("button.stillmap.open_browser"),
								btn -> client.setScreen(new BobbyWorldsScreen(screen))
						)
						.bounds(scaledWidth - 86, 8, 78, 20)
						.build();
				Screens.getWidgets(screen).add(stillmapButton);
			}
		});
	}

	private void registerClientCommands() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
				dispatcher.register(ClientCommands.literal("stillmap")
						.then(ClientCommands.literal("menu")
								.executes(ctx -> {
									Minecraft client = ctx.getSource().getClient();
									client.execute(() -> client.setScreen(new BobbyWorldsScreen(client.screen)));
									return 1;
								}))
						.then(ClientCommands.literal("status")
								.executes(ctx -> showStatus(ctx.getSource())))
						.then(ClientCommands.literal("capture")
								.executes(ctx -> {
									Minecraft client = ctx.getSource().getClient();
									client.execute(() -> client.setScreen(new CaptureServerMapScreen(client.screen, null)));
									return 1;
								})
								.then(ClientCommands.argument("worldName", StringArgumentType.string())
										.executes(ctx -> runQuickCapture(
												ctx.getSource(),
												StringArgumentType.getString(ctx, "worldName"),
												""
										))
										.then(ClientCommands.argument("sourceLabel", StringArgumentType.greedyString())
												.executes(ctx -> runQuickCapture(
														ctx.getSource(),
														StringArgumentType.getString(ctx, "worldName"),
														StringArgumentType.getString(ctx, "sourceLabel")
												)))))
				)
		);
	}

	private static int runQuickCapture(FabricClientCommandSource source, String worldName, String sourceLabel) {
		Minecraft client = source.getClient();
		try {
			Path bobbyDir = StillmapMod.resolveBobbyDirectory(client);
			ServerMapCaptureService.CaptureResult result = ServerMapCaptureService.captureCurrentLevel(
					client,
					bobbyDir,
					new ServerMapCaptureService.CaptureRequest(
							worldName,
							sourceLabel,
							StillmapMod.getConfig().getDefaultMergePolicy(),
							false
					)
			);
			source.sendFeedback(Component.literal(String.format(
					"[Stillmap] Saved '%s' [%s] (%s): %d chunks (+%d new, %d updated, %d kept) in %d region(s).",
					result.worldName(), result.sourceLabel(), result.dimensionId(),
					result.chunksCaptured(), result.chunksAdded(), result.chunksOverwritten(),
					result.chunksSkippedDuplicate(), result.regionsTouched()
			)));
			return 1;
		} catch (Exception e) {
			StillmapMod.LOGGER.error("Command capture failed: {}", e.getMessage(), e);
			source.sendError(Component.literal("[Stillmap] Capture failed: " + e.getMessage()));
			return 0;
		}
	}

	private static int showStatus(FabricClientCommandSource source) {
		Optional<FrozenWorldSession> maybeSession = FrozenWorldManager.getActiveSession();
		if (maybeSession.isEmpty()) {
			source.sendFeedback(Component.literal("[Stillmap] Current world is NOT in frozen mode."));
			return 1;
		}
		FrozenWorldSession session = maybeSession.get();
		String dimId = source.getLevel().dimension().identifier().toString();
		FrozenChunkPolicy policy = session.getPolicyForDimension(dimId);
		source.sendFeedback(Component.literal(String.format(
				"[Stillmap] Frozen world '%s' (%s): %d saved chunks / %d regions | mode=%s | blocked %d gen steps, %d writes, %d unsaved region opens.",
				session.getMarker().sourceDisplayName,
				dimId,
				policy.getIndex().savedChunkCount(),
				policy.getIndex().savedRegionCount(),
				policy.getUnsavedAreaBehavior().id(),
				policy.getSkippedGenerations(),
				policy.getBlockedChunkWrites(),
				policy.getBlockedRegionOpens()
		)));
		return 1;
	}
}
