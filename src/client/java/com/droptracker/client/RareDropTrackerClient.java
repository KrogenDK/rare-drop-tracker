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
	private static boolean openWhatsNewNextTick;
	/** A friend's code from /droptracker compare, opened on the Compare page next tick. */
	private static String compareNextTick;
	/** Ticks left before the "updated" chat message, so it isn't buried under the server's join messages. */
	private static int announceInTicks = -1;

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
				if (compareNextTick != null) {
					String code = compareNextTick;
					compareNextTick = null;
					DropData.get().lastTab = DropTrackerScreen.COMPARE;
					mc.gui.setScreen(new DropTrackerScreen().withCompareCode(code));
				}
				if (openWhatsNewNextTick) {
					openWhatsNewNextTick = false;
					DropData.get().lastTab = DropTrackerScreen.WHATS_NEW;
					mc.gui.setScreen(new DropTrackerScreen());
				}
				if (announceInTicks > 0 && --announceInTicks == 0 && mc.player != null) {
					announceUpdate(mc);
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
		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
			DropData.get().save();
			// A downloaded update ("Update now") is put in place as the game closes.
			AutoUpdater.onGameClosing();
		});
		AutoUpdater.restoreWaiting(AutoUpdater.cleanUpAtStart());
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
			DropData data = DropData.get();
			data.save();
			// Icons hold data from the server you were on; let it go with the server.
			data.forgetIcons();
		});
		// After an update: one chat message, a few seconds after joining a world or server.
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> {
			if (Changelog.shouldAnnounce()) announceInTicks = 100;
			UpdateChecker.onJoin();
		});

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
						.then(ClientCommands.literal("import")
								.executes(ctx -> {
									var player = ctx.getSource().getPlayer();
									java.util.List<net.minecraft.world.item.ItemStack> stacks = new java.util.ArrayList<>();
									var inv = player.getInventory();
									for (int i = 0; i < inv.getContainerSize(); i++) stacks.add(inv.getItem(i));
									if (DropDetector.importOwned(stacks, "your inventory") == 0) {
										ctx.getSource().sendFeedback(Component.literal("Nothing new: no unticked drops in your inventory. Opening your ender chest, backpacks, wardrobe or pets ticks those too."));
									}
									return 1;
								}))
						.then(ClientCommands.literal("code")
								.executes(ctx -> {
									String code = CompareCode.encode(ctx.getSource().getClient().getUser().getName(), DropData.get().entries);
									ctx.getSource().sendFeedback(Component.literal("Your compare code: ")
											.append(Component.literal("[Click to copy]").withStyle(style -> style
													.withColor(net.minecraft.ChatFormatting.GREEN).withUnderlined(true)
													.withClickEvent(new net.minecraft.network.chat.ClickEvent.CopyToClipboard(code))
													.withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(Component.literal(code)))))
											.append(Component.literal(" Send it to a friend; they paste it on the Compare page, or type /droptracker compare <code>.")));
									return 1;
								}))
						.then(ClientCommands.literal("compare")
								.then(ClientCommands.argument("code", StringArgumentType.greedyString())
										.executes(ctx -> {
											compareNextTick = StringArgumentType.getString(ctx, "code");
											return 1;
										})))
						.then(ClientCommands.literal("update")
								.executes(ctx -> {
									UpdateChecker.Release release = UpdateChecker.available();
									if (release == null) {
										ctx.getSource().sendFeedback(Component.literal("You have the newest version"));
									} else if (AutoUpdater.isReady(release)) {
										ctx.getSource().sendFeedback(Component.literal("Version " + release.version() + " is downloaded. It installs when you close the game."));
									} else if (!AutoUpdater.canUpdate(release)) {
										ctx.getSource().sendFeedback(Component.literal("This version can't update itself; use [Download] on the What's new page"));
									} else {
										ctx.getSource().sendFeedback(Component.literal("Downloading version " + release.version() + "..."));
										AutoUpdater.start(release);
									}
									return 1;
								}))
						.then(ClientCommands.literal("whatsnew")
								.executes(ctx -> {
									openWhatsNewNextTick = true;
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

	/** "Rare Drop Tracker updated to 1.3.0! [See what's new]", shown once per update. */
	static void announceUpdate(net.minecraft.client.Minecraft mc) {
		if (!Changelog.shouldAnnounce() || mc.player == null) return;
		Changelog.markAnnounced();
		Component link = Component.literal("[See what's new]").withStyle(style -> style
				.withColor(net.minecraft.ChatFormatting.AQUA)
				.withUnderlined(true)
				.withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/droptracker whatsnew"))
				.withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(Component.literal("Opens the What's new page (or press J)"))));
		mc.player.sendSystemMessage(Component.empty()
				.append(Component.literal("[Drop Tracker] ").withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE))
				.append(Component.literal("Updated to " + Changelog.current() + "! ").withStyle(net.minecraft.ChatFormatting.GRAY))
				.append(link));
	}

	/** Switches the colour theme (also used by settings and tests). */
	public static void applyTheme(String name) {
		Ui.applyTheme(name);
	}
}
