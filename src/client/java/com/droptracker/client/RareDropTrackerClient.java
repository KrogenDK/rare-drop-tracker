package com.droptracker.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class RareDropTrackerClient implements ClientModInitializer {
	public static final String MOD_ID = "raredroptracker";
	public static final Logger LOGGER = LoggerFactory.getLogger("Rare Drop Tracker");

	private static final KeyMapping.Category CATEGORY =
			KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));

	private static KeyMapping openKey;
	private static KeyMapping hudKey;
	private static boolean openNextTick;
	private static boolean openHudEditorNextTick;

	@Override
	public void onInitializeClient() {
		DropData.get();
		DropDetector detector = new DropDetector();

		openKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.raredroptracker.open", InputConstants.KEY_J, CATEGORY));
		hudKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.raredroptracker.toggle_hud", InputConstants.UNKNOWN.getValue(), CATEGORY));

		// Read-only listeners: we never cancel or change messages, so chat mods keep working.
		// GAME_CANCELED means another mod (a chat filter, for example) hid the message; the drop still counts.
		ClientReceiveMessageEvents.GAME.register(detector::onGameMessage);
		ClientReceiveMessageEvents.GAME_CANCELED.register(detector::onGameMessage);

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			detector.onTick(mc);
			try {
				while (openKey.consumeClick()) {
					mc.gui.setScreen(new DropTrackerScreen());
				}
				while (hudKey.consumeClick()) {
					DropData data = DropData.get();
					data.hudEnabled = !data.hudEnabled;
					data.save();
				}
				// Opening a screen from inside a chat command closes it again straight away,
				// so the command only asks for it and we open it on the next tick.
				if (openNextTick) {
					openNextTick = false;
					mc.gui.setScreen(new DropTrackerScreen());
				}
				if (openHudEditorNextTick) {
					openHudEditorNextTick = false;
					mc.gui.setScreen(new HudEditScreen(null));
				}
			} catch (Exception e) {
				LOGGER.warn("Drop Tracker: tick failed", e);
			}
		});

		// Progress is saved on every change already; these make sure nothing is lost on quit or disconnect.
		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> DropData.get().save());
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> DropData.get().save());

		Ui.applyTheme(DropData.get().theme);

		HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT,
				Identifier.fromNamespaceAndPath(MOD_ID, "checklist"), new DropHud());

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> dispatcher.register(
				ClientCommands.literal("droptracker")
						.executes(ctx -> {
							openNextTick = true;
							return 1;
						})
						.then(ClientCommands.literal("add")
								.then(ClientCommands.argument("item", StringArgumentType.greedyString())
										.executes(ctx -> {
											String item = StringArgumentType.getString(ctx, "item");
											boolean added = DropData.get().add(item);
											ctx.getSource().sendFeedback(Component.literal(added
													? "Added " + item + " to the checklist"
													: item + " is already on the checklist"));
											return 1;
										})))
						.then(ClientCommands.literal("addheld")
								.executes(ctx -> {
									ctx.getSource().sendFeedback(DropDetector.addHeldItem(ctx.getSource().getClient()));
									return 1;
								}))
						.then(ClientCommands.literal("debug")
								.executes(ctx -> {
									boolean on = ChatRecorder.toggle();
									ctx.getSource().sendFeedback(Component.literal(on
											? "Recording chat to config/raredroptracker-chatlog.txt. Run /droptracker debug again to stop."
											: "Stopped recording. The log is in config/raredroptracker-chatlog.txt"));
									return 1;
								}))
						.then(ClientCommands.literal("hud")
								.executes(ctx -> {
									openHudEditorNextTick = true;
									return 1;
								}))
						.then(ClientCommands.literal("reset")
								.executes(ctx -> {
									DropData.get().resetAll();
									ctx.getSource().sendFeedback(Component.literal("Checklist reset"));
									return 1;
								}))
						.then(ClientCommands.literal("test")
								.then(ClientCommands.argument("message", StringArgumentType.greedyString())
										.executes(ctx -> {
											// Feeds a fake chat line through the detector, for trying it out offline.
											String msg = StringArgumentType.getString(ctx, "message");
											detector.testMessage(Component.literal(msg));
											return 1;
										})))));

		LOGGER.info("Rare Drop Tracker loaded with {} checklist items", DropData.get().entries.size());
	}

	/** Switches the colour theme (also used by settings and tests). */
	public static void applyTheme(String name) {
		Ui.applyTheme(name);
	}
}
