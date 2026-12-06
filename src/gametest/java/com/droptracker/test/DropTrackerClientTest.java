package com.droptracker.test;

import com.droptracker.client.DropData;
import com.droptracker.client.DropDetector;
import com.droptracker.client.DropTrackerScreen;
import com.droptracker.client.HudEditScreen;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;

import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Plays through every way the tracker can tick a drop off, in a real singleplayer world.
 * The server is made to look like Hypixel: a SKYBLOCK scoreboard, and items with Skyblock IDs.
 */
public class DropTrackerClientTest implements FabricClientGameTest {
	private final List<String> failures = new ArrayList<>();

	@Override
	public void runTest(ClientGameTestContext context) {
		// Pretend another mod (a chat filter) hides INSANE drop messages. The tracker must still see them.
		ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> !message.getString().contains("INSANE DROP!"));

		// ---- Progress safety (1.1) ----
		java.nio.file.Path config = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir();
		java.nio.file.Path save = config.resolve("raredroptracker.json");
		try {
			// A save file exactly as version 1.0 writes it: no theme/size settings, a few drops found.
			java.nio.file.Files.writeString(save, """
					{
					  "entries": [
					    {"name": "Warden Heart", "category": "Slayers", "source": "Revenant Horror", "rate": "0.014%",
					     "checked": true, "pinned": true, "count": 3, "obtainedAt": 1764400000000, "rarity": "CRAZY RARE",
					     "itemId": "WARDEN_HEART", "icon": ""},
					    {"name": "Crown of Green", "category": "Misc", "source": "Diana", "rate": "2%",
					     "checked": true, "pinned": false, "count": 2, "obtainedAt": 1764400000000, "rarity": "RARE",
					     "itemId": "", "icon": ""},
					    {"name": "My Custom Thing", "category": "Custom", "source": "", "rate": "",
					     "checked": true, "pinned": false, "count": 1, "obtainedAt": 1764400000000, "rarity": "",
					     "itemId": "", "icon": ""}
					  ],
					  "log": [{"rarity": "CRAZY RARE", "item": "Warden Heart", "time": 1764400000000}],
					  "hudEnabled": true, "scanInventory": true, "hideCheckedOnHud": false, "onlySkyblock": true,
					  "hudX": 30, "hudY": 40, "hudScale": 1.25, "lastTab": "Slayers",
					  "expanded": ["Slayers/Revenant Horror"]
					}
					""");
			java.nio.file.Files.deleteIfExists(DropData.backupDir().resolve("before-reset.json"));
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
		context.runOnClient(mc -> {
			DropData.reloadFromDisk();
			DropData d = DropData.get();
			DropData.Entry warden = find("Warden Heart");
			check(warden != null && warden.checked && warden.count == 3 && warden.pinned && warden.rarity.equals("CRAZY RARE"),
					"1.0 save: Warden Heart progress kept");
			DropData.Entry mine = find("My Custom Thing");
			check(mine != null && mine.checked && mine.category.equals(DropData.CUSTOM), "1.0 save: your own item kept");
			check(d.hudX == 30 && d.hudY == 40 && d.hudScale == 1.25f && d.expanded.contains("Slayers/Revenant Horror"),
					"1.0 save: HUD position, size and open dropdowns kept");
			check(d.theme.equals("Violet") && d.menuScale == 1.0f && d.panelOpacity == 95, "1.0 save: new settings start at defaults");
			var notes = com.droptracker.client.Changelog.all();
			check(notes.size() >= 5 && notes.getFirst().version().equals(com.droptracker.client.Changelog.current()),
					"changelog's newest entry is the running version (" + com.droptracker.client.Changelog.current() + ")");
			check(notes.stream().allMatch(v -> !v.points().isEmpty() && !v.date().isEmpty()), "every changelog version has a date and notes");
			check(com.droptracker.client.Changelog.unseen() && com.droptracker.client.Changelog.shouldAnnounce(),
					"after updating from an old version, What's new counts as unseen");
			check(d.entries.size() >= 330, "1.0 save: catalogue merged in (" + d.entries.size() + ")");
			DropData.Entry greed = find("Crown of Greed");
			check(greed != null && greed.checked && greed.count == 2 && find("Crown of Green") == null,
					"old Crown of Green progress moved to Crown of Greed");
			try (var files = java.nio.file.Files.list(DropData.backupDir())) {
				check(files.anyMatch(f -> f.getFileName().toString().startsWith("progress-")), "daily backup written");
			} catch (java.io.IOException e) {
				check(false, "daily backup written (" + e + ")");
			}
		});

		// A damaged save file falls back to the newest backup instead of starting over.
		try {
			java.nio.file.Files.writeString(save, "{ this is not valid json ]]]");
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
		context.runOnClient(mc -> {
			DropData.reloadFromDisk();
			DropData.Entry warden = find("Warden Heart");
			check(warden != null && warden.checked && warden.count == 3, "damaged save file: progress restored from backup");
			check(java.nio.file.Files.exists(save.resolveSibling("raredroptracker.broken.json")), "damaged save file kept for inspection");
		});

		// Reset can be undone.
		context.runOnClient(mc -> {
			DropData.get().resetAll();
			check(!find("Warden Heart").checked, "reset unticks everything");
			// A drop found after the reset must survive the undo.
			DropDetector.markObtained(find("Severed Hand"), "RARE", 1);
			check(DropData.canUndoReset() && DropData.undoReset(), "undo reset available and works");
			DropData.Entry warden = find("Warden Heart");
			check(warden.checked && warden.count == 3, "undo reset brings Warden Heart back");
			check(find("Severed Hand").checked, "undo reset keeps a drop found after the reset");
			// Clean slate for the drop tests below.
			DropData data = DropData.get();
			data.resetAll();
			data.log.clear();
			check(data.entries.size() >= 329, "catalogue loaded (" + data.entries.size() + " entries)");
		});

		try (TestSingleplayerContext sp = context.worldBuilder().create()) {
			context.waitTicks(40);
			var server = sp.getServer();

			// 1. Not on Skyblock yet: a drop message must be ignored.
			server.runCommand("tellraw @a \"RARE DROP! Scythe Blade (+150% ✯ Magic Find)\"");
			context.waitTicks(10);
			check(!entry(context, "Scythe Blade").checked, "ignored drops while not on Skyblock");

			// Make the sidebar say SKYBLOCK, like Hypixel.
			server.runCommand("scoreboard objectives add sb dummy \"SKYBLOCK\"");
			server.runCommand("scoreboard objectives setdisplay sidebar sb");
			context.waitTicks(10);

			// 2. Chat drop.
			server.runCommand("tellraw @a \"CRAZY RARE DROP! (Warden Heart) (+300% ✯ Magic Find)\"");
			context.waitTicks(10);
			DropData.Entry warden = entry(context, "Warden Heart");
			check(warden.checked && warden.count == 1 && warden.rarity.equals("CRAZY RARE"), "chat drop ticks Warden Heart");

			// 3. Enchanted book with roman numerals in chat matches "Looting 7".
			server.runCommand("tellraw @a \"RARE DROP! Enchanted Book (Looting VII)\"");
			context.waitTicks(10);
			check(entry(context, "Looting 7").checked, "roman numerals: Looting VII -> Looting 7");

			// 4. Message hidden by another mod still counts.
			server.runCommand("tellraw @a \"INSANE DROP! Dark Claymore\"");
			context.waitTicks(10);
			check(entry(context, "Dark Claymore").checked, "drop hidden by another chat mod still counts");

			// 5. Pet drop: rarity only shown as colour (dark purple = epic).
			server.runCommand("tellraw @a [{\"text\":\"PET DROP! \",\"color\":\"gold\",\"bold\":true},{\"text\":\"Enderman\",\"color\":\"dark_purple\"}]");
			context.waitTicks(10);
			check(entry(context, "Epic Enderman").checked, "pet drop colour -> Epic Enderman");
			check(!entry(context, "Legendary Enderman").checked, "pet drop doesn't tick the wrong rarity");
			// 1.2 review: entries named "... Pet" tick from "PET DROP! Scatha" (blue = rare).
			server.runCommand("tellraw @a [{\"text\":\"PET DROP! \",\"color\":\"gold\",\"bold\":true},{\"text\":\"Scatha\",\"color\":\"blue\"}]");
			context.waitTicks(10);
			check(entry(context, "Rare Scatha Pet").checked, "PET DROP! Scatha (blue) -> Rare Scatha Pet");
			check(!entry(context, "Epic Scatha Pet").checked, "... and not Epic Scatha Pet");

			// 1.2 review: the longest name wins, so this doesn't also tick "Recombobulator".
			server.runCommand("tellraw @a \"RARE DROP! Auto Recombobulator 3000\"");
			context.waitTicks(10);
			check(entry(context, "Auto Recombobulator").checked, "Auto Recombobulator 3000 ticks Auto Recombobulator");
			check(!entry(context, "Recombobulator").checked, "... and not Recombobulator");

			// 1.2 review: Hypixel's spelling differs from the list's ("Aspect of the Dragons").
			server.runCommand("tellraw @a \"RARE DROP! Aspect of the Dragons\"");
			context.waitTicks(10);
			check(entry(context, "Aspect of the Dragon").checked, "Hypixel spelling Aspect of the Dragons ticks Aspect of the Dragon");
			// 1.2.1: rarity read from the item's colour (blue = rare).
			server.runCommand("tellraw @a [{\"text\":\"RARE DROP! \",\"color\":\"aqua\",\"bold\":true},{\"text\":\"Combat Exp Boost\",\"color\":\"blue\"}]");
			context.waitTicks(10);
			check(entry(context, "Rare Combat EXP Boost").checked, "blue Combat Exp Boost ticks Rare Combat EXP Boost");
			check(!entry(context, "Epic Combat EXP Boost").checked, "... and not Epic Combat EXP Boost");

			// 1.2.1: Crystal Nucleus loot bundle lines.
			server.runCommand("tellraw @a \"  CRYSTAL NUCLEUS LOOT BUNDLE\"");
			server.runCommand("tellraw @a \"    Flawless Jade Gemstone x2\"");
			server.runCommand("tellraw @a \"    Enchanted Book (Fortune IV)\"");
			context.waitTicks(10);
			DropData.Entry flawless = entry(context, "Flawless Gemstone");
			check(flawless.checked && flawless.count == 2, "Crystal Nucleus: Flawless Jade Gemstone x2 ticks Flawless Gemstone (count=" + flawless.count + ")");
			check(entry(context, "Fortune 4").checked, "Crystal Nucleus: Fortune IV book ticks Fortune 4");
			context.waitTicks(80);
			server.runCommand("tellraw @a \"    Flawless Ruby Gemstone x1\"");
			context.waitTicks(10);
			check(entry(context, "Flawless Gemstone").count == 2, "lines long after the bundle don't count");

			// 1.5.0: dungeon reward chest lists, with the exact layout recorded on Hypixel.
			server.runCommand("tellraw @a \"  GOLD CHEST REWARDS\"");
			server.runCommand("tellraw @a \"    Enchanted Book (Legion I)\"");
			server.runCommand("tellraw @a \"    Wither Essence x5\"");
			server.runCommand("tellraw @a \"\"");
			server.runCommand("tellraw @a \"    Necron's Handle\"");
			context.waitTicks(10);
			DropData.Entry legion = entry(context, "Legion 1");
			check(legion.checked && legion.rarity.equals("CHEST"), "chest list: Legion I book ticks Legion 1");
			check(!entry(context, "Necron's Handle").checked, "a line after the chest list's empty line doesn't count");
			server.runCommand("tellraw @a \"  OBSIDIAN CHEST REWARDS\"");
			server.runCommand("tellraw @a \"    RARE REWARD! Fuming Potato Book\"");
			server.runCommand("tellraw @a \"    Undead Essence x26\"");
			server.runCommand("tellraw @a \"\"");
			context.waitTicks(10);
			check(entry(context, "Fuming Potato Book").count == 1, "RARE REWARD! inside a chest list counts once (count=" + entry(context, "Fuming Potato Book").count + ")");
			server.runCommand("tellraw @a \"  BEDROCK CHEST REWARDS\"");
			server.runCommand("tellraw @a \"    Spirit Leap x2\"");
			server.runCommand("tellraw @a \"\"");
			context.waitTicks(10);
			check(!entry(context, "Spirit Pet").checked, "Spirit Leap in a chest doesn't tick Spirit Pet");

			// 1.5.0: exact lines recorded on Hypixel: an Adaptive Belt in an Obsidian Chest, and a party member's RNG drop.
			server.runCommand("tellraw @a \"\"");
			server.runCommand("tellraw @a \"  OBSIDIAN CHEST REWARDS\"");
			server.runCommand("tellraw @a \"    Adaptive Belt\"");
			server.runCommand("tellraw @a \"    Enchanted Book (Rejuvenate I)\"");
			server.runCommand("tellraw @a \"    Undead Essence x20\"");
			server.runCommand("tellraw @a \"\"");
			server.runCommand("tellraw @a \"RNG DROP! [VIP+] SomeOtherPlayer just found a Necron's Handle!\"");
			context.waitTicks(10);
			check(entry(context, "Adaptive Belt").checked, "Obsidian Chest: Adaptive Belt ticks Adaptive Belt");
			check(!entry(context, "Necron's Handle").checked, "another player's RNG DROP doesn't tick Necron's Handle");
			String me = context.computeOnClient(mc -> mc.getUser().getName());
			server.runCommand("tellraw @a \"RNG DROP! [MVP+] " + me + " just found a Giant's Sword!\"");
			context.waitTicks(10);
			check(entry(context, "Giant's Sword").checked, "your own RNG DROP still ticks Giant's Sword");

			// 1.2.1: a drop counted from chat isn't counted again when it lands in a sack.
			server.runCommand("tellraw @a \"RARE DROP! Crown of Greed\"");
			server.runCommand("tellraw @a {\"text\":\"[Sacks] +1 item. (Last 5s.)\",\"hover_event\":{\"action\":\"show_text\",\"value\":\"Added items:\\n  +1 Crown of Greed (Diana Sack)\"}}");
			context.waitTicks(10);
			check(entry(context, "Crown of Greed").count == 1, "chat drop + sack message counts once (count=" + entry(context, "Crown of Greed").count + ")");

			// 6. Sacks: the drop is only listed in the hover text.
			server.runCommand("tellraw @a {\"text\":\"[Sacks] +1 item. (Last 5s.)\",\"hover_event\":{\"action\":\"show_text\",\"value\":\"Added items:\\n  +1 Summoning Eye (Combat Sack)\\n  +64 Ender Pearl (Combat Sack)\"}}");
			context.waitTicks(10);
			DropData.Entry eye = entry(context, "Summoning Eye");
			check(eye.checked && eye.rarity.equals("SACK"), "sack message ticks Summoning Eye");

			// 7. Pickup matched by Skyblock ID (the display name is deliberately different).
			server.runCommand("give @p minecraft:player_head[custom_data={id:\"JUDGEMENT_CORE\"},custom_name={text:\"Weird Name\",color:\"light_purple\",italic:false}]");
			context.waitTicks(30);
			DropData.Entry core = entry(context, "Judgement Core");
			check(core.checked && core.count == 1, "pickup by Skyblock ID ticks Judgement Core");
			check(!core.icon.isEmpty(), "icon captured for Judgement Core");
			check("JUDGEMENT_CORE".equals(core.itemId), "item ID learned");

			// 8. Enchanted book in the inventory, by its enchantment ID.
			server.runCommand("give @p minecraft:enchanted_book[custom_data={id:\"ENCHANTED_BOOK\",enchantments:{ultimate_chimera:1}}]");
			context.waitTicks(30);
			check(entry(context, "Chimera 1").checked, "book pickup ENCHANTMENT_ULTIMATE_CHIMERA_1 -> Chimera 1");

			// 9. Pet in the inventory, by its petInfo.
			server.runCommand("give @p minecraft:player_head[custom_data={id:\"PET\",petInfo:'{\"type\":\"SQUID\",\"tier\":\"LEGENDARY\"}'},custom_name=\"[Lvl 1] Squid\"]");
			context.waitTicks(30);
			check(entry(context, "Legendary Squid").checked, "pet pickup -> Legendary Squid");
			check(!entry(context, "Epic Squid").checked, "pet pickup doesn't tick Epic Squid");

			// 10. Chat drop followed by pickup of the same item counts once.
			server.runCommand("tellraw @a \"RARE DROP! Scythe Blade (+150% ✯ Magic Find)\"");
			context.waitTicks(5);
			server.runCommand("give @p minecraft:rotten_flesh[custom_data={id:\"SCYTHE_BLADE\"},custom_name=\"Scythe Blade\"]");
			context.waitTicks(30);
			DropData.Entry scythe = entry(context, "Scythe Blade");
			check(scythe.checked && scythe.count == 1, "chat + pickup of the same drop counts once (count=" + scythe.count + ")");

			// 10b. Gear you already had (here: arrived while a menu was open, like a purchase) isn't ticked when you put it
			// on, even if the game briefly shows the piece twice (in your hand and on you) while equipping. Each glitch is
			// shorter than the 10 ticks between looks, and the gaps are longer, so no two looks in a row see it.
			context.setScreen(() -> {
				var inv = net.minecraft.client.Minecraft.getInstance().player.getInventory();
				return new net.minecraft.client.gui.screens.inventory.ContainerScreen(net.minecraft.world.inventory.ChestMenu.threeRows(1, inv), inv, Component.literal("Auction House"));
			});
			context.waitTicks(5);
			server.runCommand("give @p minecraft:leather_boots[custom_data={id:\"GRIZZLY_SALMON\"},custom_name=\"Grizzly Salmon\"]");
			context.waitTicks(20);
			context.setScreen(() -> null);
			context.waitTicks(30);
			for (int i = 0; i < 4; i++) {
				context.runOnClient(mc -> {
					var inv = mc.player.getInventory();
					for (int s = 0; s < 36; s++) {
						if (inv.getItem(s).getHoverName().getString().equals("Grizzly Salmon")) {
							inv.setItem(36, inv.getItem(s).copy());
							break;
						}
					}
				});
				context.waitTicks(9);
				context.runOnClient(mc -> mc.player.getInventory().setItem(36, net.minecraft.world.item.ItemStack.EMPTY));
				context.waitTicks(12);
			}
			check(!entry(context, "Grizzly Salmon").checked, "gear you had isn't ticked when it briefly shows twice while equipping");

			// 11. Items that stay in the inventory aren't counted again on later scans.
			context.waitTicks(30);
			check(entry(context, "Judgement Core").count == 1, "items already held aren't counted again");

			// 12c. 1.5.0: a Spirit Leap (handed out in dungeons) isn't the Spirit Pet.
			server.runCommand("give @p minecraft:ender_pearl[custom_data={id:\"SPIRIT_LEAP\"},custom_name=\"Spirit Leap\"] 4");
			context.waitTicks(40);
			check(!entry(context, "Spirit Pet").checked, "Spirit Leap in the inventory doesn't tick Spirit Pet");
			server.runCommand("give @p minecraft:player_head[custom_data={id:\"PET\",petInfo:'{\"type\":\"SPIRIT\",\"tier\":\"LEGENDARY\"}'},custom_name=\"[Lvl 1] Spirit\"]");
			context.waitTicks(40);
			check(entry(context, "Spirit Pet").checked, "a real Spirit pet still ticks Spirit Pet");

			// 13. Taking an item out of your sacks (/gfs) isn't a drop.
			server.runCommand("tellraw @a \"Moved 1 Overflux Capacitor from your Sacks to your inventory.\"");
			server.runCommand("give @p minecraft:player_head[custom_data={id:\"OVERFLUX_CAPACITOR\"},custom_name=\"Overflux Capacitor\"]");
			context.waitTicks(40);
			check(!entry(context, "Overflux Capacitor").checked, "/gfs from sacks doesn't tick Overflux Capacitor");

			// 13b. Auction House purchase, with the exact wording recorded on Hypixel.
			context.waitTicks(120); // let the /gfs pause run out first, so only these messages are tested
			server.runCommand("tellraw @a \"You purchased [Lvl 1] Enderman for 9,000 coins!\"");
			server.runCommand("tellraw @a \"You claimed [Lvl 1] Enderman from someone's auction!\"");
			server.runCommand("give @p minecraft:player_head[custom_data={id:\"PET\",petInfo:'{\"type\":\"ENDERMAN\",\"tier\":\"COMMON\"}'},custom_name=\"[Lvl 1] Enderman\"]");
			context.waitTicks(40);
			check(!entry(context, "Common Enderman").checked, "Auction House purchase doesn't tick Common Enderman");

			// 14. Buying from the Bazaar isn't a drop.
			server.runCommand("tellraw @a \"[Bazaar] Bought 1x Severed Hand for 1,000,000 coins!\"");
			server.runCommand("give @p minecraft:bone[custom_data={id:\"SEVERED_HAND\"},custom_name=\"Severed Hand\"]");
			context.waitTicks(40);
			check(!entry(context, "Severed Hand").checked, "Bazaar purchase doesn't tick Severed Hand");

			// 15. Claiming the item stash isn't a drop.
			server.runCommand("tellraw @a \"You picked up 1 item from your item stash!\"");
			server.runCommand("give @p minecraft:egg[custom_data={id:\"RED_CLAW_EGG\"},custom_name=\"Red Claw Egg\"]");
			context.waitTicks(40);
			check(!entry(context, "Red Claw Egg").checked, "item stash doesn't tick Red Claw Egg");

			// 16. After those few seconds, real pickups count again.
			context.waitTicks(100);
			server.runCommand("give @p minecraft:ender_eye[custom_data={id:\"ENDSTONE_IDOL\"},custom_name=\"Endstone Idol\"]");
			context.waitTicks(30);
			check(entry(context, "Endstone Idol").checked, "pickups count again after the pause");

			// 17. /droptracker debug records chat with hover text.
			context.runOnClient(mc -> com.droptracker.client.ChatRecorder.toggle());
			server.runCommand("tellraw @a {\"text\":\"[Sacks] -1 item.\",\"hover_event\":{\"action\":\"show_text\",\"value\":\"Removed items:\\n  -1 Test Item (Combat Sack)\"}}");
			context.waitTicks(10);
			context.runOnClient(mc -> com.droptracker.client.ChatRecorder.toggle());
			String chatLog;
			try {
				chatLog = java.nio.file.Files.readString(com.droptracker.client.ChatRecorder.file());
			} catch (java.io.IOException e) {
				chatLog = "";
			}
			check(chatLog.contains("[Sacks] -1 item.") && chatLog.contains("-1 Test Item (Combat Sack)"), "debug recorder saves message and hover text");

			// 12. Add the held item by hand. Wait out the pause from the [Sacks] -1 line above first,
			// so this really checks that the held item is not counted.
			context.waitTicks(120);
			server.runCommand("item replace entity @p weapon.mainhand with minecraft:iron_sword[custom_data={id:\"HYPERION\"},custom_name=\"Hyperion\"]");
			context.waitTicks(5);
			context.runOnClient(DropDetector::addHeldItem);
			DropData.Entry hype = entry(context, "Hyperion");
			check(hype != null && "HYPERION".equals(hype.itemId) && hype.pinned && !hype.icon.isEmpty(), "+ Held adds Hyperion with ID, icon and pin");
			context.waitTicks(30);
			check(!entry(context, "Hyperion").checked, "+ Held doesn't count the held item as a new drop");

			// 1.2: every catalogue drop has an icon before you've ever had it.
			context.runOnClient(mc -> {
				check(com.droptracker.client.CatalogIcons.size() == 329, "icon list has all 329 drops (" + com.droptracker.client.CatalogIcons.size() + ")");
				List<String> noIcon = new ArrayList<>();
				for (DropData.Entry e : DropData.get().entries) {
					if (!e.category.equals(DropData.CUSTOM) && e.iconStack() == null) noIcon.add(e.name);
				}
				check(noIcon.isEmpty(), "every catalogue drop has an icon (missing: " + noIcon + ")");
				var cat = find("Revenant Catalyst").iconStack();
				check(cat != null && cat.is(net.minecraft.world.item.Items.PAPER), "Revenant Catalyst falls back to paper without Hypixel's pack");
				var smite = find("Smite 6").iconStack();
				check(smite != null && smite.is(net.minecraft.world.item.Items.ENCHANTED_BOOK) && smite.hasFoil(), "Smite 6 is a shiny enchanted book");
				var boots = find("Arachne's Boots").iconStack();
				check(boots != null && boots.has(net.minecraft.core.component.DataComponents.DYED_COLOR), "Arachne's Boots are dyed leather");
				var head = find("Beheaded Horror").iconStack();
				check(head != null && head.is(net.minecraft.world.item.Items.PLAYER_HEAD)
						&& head.has(net.minecraft.core.component.DataComponents.PROFILE), "Beheaded Horror is a textured head");
			});

			// 1.2: the catalogue's Skyblock ID matches an item whose name differs from the checklist name.
			server.runCommand("give @p minecraft:player_head[custom_data={id:\"SHARD_OF_THE_SHREDDED\"},custom_name=\"Something Else\"]");
			context.waitTicks(30);
			check(entry(context, "Shredded Sinew").checked, "catalogue ID SHARD_OF_THE_SHREDDED ticks Shredded Sinew");
			// 1.2 review: an item whose ID is known to be different doesn't count by a similar name.
			server.runCommand("give @p minecraft:diamond_sword[custom_data={id:\"WITHER_BLADE\"},custom_name=\"Necron's Handle Display\"]");
			context.waitTicks(30);
			check(!entry(context, "Necron's Handle").checked, "an item with another ID doesn't tick Necron's Handle by name");

			// 1.2 review: Master Mode drops carry a STARRED_ ID.
			server.runCommand("give @p minecraft:diamond_sword[custom_data={id:\"STARRED_SHADOW_FURY\"},custom_name=\"Shadow Fury\"]");
			context.waitTicks(30);
			check(entry(context, "Shadow Fury").checked, "STARRED_SHADOW_FURY ticks Shadow Fury");
			// 1.2.1: any flawless gem picked up counts, by ID.
			context.waitTicks(100);
			server.runCommand("give @p minecraft:paper[custom_data={id:\"FLAWLESS_TOPAZ_GEM\"},custom_name=\"Flawless Topaz Gemstone\"]");
			context.waitTicks(30);
			check(entry(context, "Flawless Gemstone").count == 3, "picking up a Flawless Topaz Gemstone counts (count=" + entry(context, "Flawless Gemstone").count + ")");

			// 1.2.1: deleting an item writes a backup first.
			context.runOnClient(mc -> {
				DropData data = DropData.get();
				DropData.Entry mine = find("My Custom Thing");
				if (mine != null) data.remove(mine);
				try (var files = java.nio.file.Files.list(DropData.backupDir())) {
					check(files.anyMatch(f -> f.getFileName().toString().startsWith("change-") && f.getFileName().toString().endsWith("-delete.json")),
							"deleting an item writes a backup first");
				} catch (java.io.IOException e) {
					check(false, "deleting an item writes a backup first (" + e + ")");
				}
			});

			// 1.2.1: the debug log leaves out private and player chat.
			context.runOnClient(mc -> com.droptracker.client.ChatRecorder.toggle());
			server.runCommand("tellraw @a \"From [MVP+] Friend: secret stuff\"");
			server.runCommand("tellraw @a \"[VIP] Someone: hello\"");
			server.runCommand("tellraw @a \"RARE DROP! Something Public\"");
			context.waitTicks(10);
			context.runOnClient(mc -> com.droptracker.client.ChatRecorder.toggle());
			String privLog;
			try {
				privLog = java.nio.file.Files.readString(com.droptracker.client.ChatRecorder.file());
			} catch (java.io.IOException e) {
				privLog = "";
			}
			check(!privLog.contains("secret stuff") && !privLog.contains("hello") && privLog.contains("Something Public"),
					"debug log skips private and player chat");

			// Progress survives a restart: forget the in-memory copy and read the file again.
			context.runOnClient(mc -> {
				DropData.get().save();
				DropData.reloadFromDisk();
				DropData.Entry savedCore = find("Judgement Core");
				check(savedCore.checked && savedCore.count == 1 && !savedCore.icon.isEmpty() && "JUDGEMENT_CORE".equals(savedCore.itemId),
						"progress, icon and ID survive a restart");
				check(find("Summoning Eye").checked && find("Epic Enderman").checked, "chat/sack/pet ticks survive a restart");
			});

			// What's new: joining the world announced the update once (it's sent 5 seconds after joining).
			context.runOnClient(mc -> {
				DropData d = DropData.get();
				check(com.droptracker.client.Changelog.current().equals(d.announcedVersion), "update message was sent after joining");
				check(!com.droptracker.client.Changelog.shouldAnnounce(), "update message isn't sent twice");
				check(com.droptracker.client.Changelog.unseen(), "NEW badge stays until the page is opened");
			});

			// Pin a few for the HUD screenshot.
			context.runOnClient(mc -> {
				for (String n : new String[] {"Warden Heart", "Judgement Core", "Summoning Eye", "Necron's Handle", "Chimera 1"}) {
					find(n).pinned = true;
				}
				DropData.get().save();
			});

			// Screenshots for a human to look at.
			context.waitTicks(160); // let the drop pop-ups fade so they don't cover the screenshots
			context.takeScreenshot("drop-tracker-hud");
			context.setScreen(DropTrackerScreen::new);
			context.waitTicks(10);
			context.takeScreenshot("drop-tracker-checklist");
			context.runOnClient(mc -> {
				DropData.get().lastTab = "Slayers";
				DropData.get().expanded.add("Slayers/Revenant Horror");
			});
			context.setScreen(DropTrackerScreen::new);
			context.waitTicks(10);
			context.takeScreenshot("drop-tracker-slayers-tab");
			context.runOnClient(mc -> DropData.get().lastTab = "Pinned");
			context.setScreen(DropTrackerScreen::new);
			context.waitTicks(10);
			context.takeScreenshot("drop-tracker-pinned");
			context.runOnClient(mc -> DropData.get().lastTab = "Recent");
			context.setScreen(DropTrackerScreen::new);
			context.waitTicks(10);
			context.takeScreenshot("drop-tracker-recent");
			context.setScreen(() -> null);
			context.runOnClient(mc -> mc.player.connection.sendUnattendedCommand("droptracker whatsnew", null));
			context.waitTicks(10);
			context.runOnClient(mc -> {
				check(mc.gui.screen() instanceof DropTrackerScreen, "clicking the chat link opens the checklist");
				check(!com.droptracker.client.Changelog.unseen(), "opening What's new clears the NEW badge");
			});
			context.takeScreenshot("drop-tracker-whats-new");

			// 1.4: update check. GitHub's answer is made up here, so the test doesn't depend on the internet.
			context.runOnClient(mc -> {
				var U = com.droptracker.client.UpdateChecker.class;
				String good = """
						{"tag_name": "v9.9.9", "draft": false, "prerelease": false,
						 "html_url": "https://github.com/KrogenDK/rare-drop-tracker/releases/tag/v9.9.9",
						 "body": "## New\n- **Big thing:** it works\n- See [the page](https://example.com) for more\nplain line"}
						""";
				var r = com.droptracker.client.UpdateChecker.parse(good, "1.4.0");
				check(r != null && r.version().equals("9.9.9") && r.url().endsWith("/releases/tag/v9.9.9"), "a newer GitHub release is found");
				check(r != null && r.points().equals(List.of("Big thing: it works", "See the page for more")), "release notes become plain points (" + (r == null ? null : r.points()) + ")");
				var evil = com.droptracker.client.UpdateChecker.parse(good.replace("https://github.com/KrogenDK/rare-drop-tracker/releases/tag/v9.9.9", "https://evil.example/x"), "1.4.0");
				check(evil != null && evil.url().equals(com.droptracker.client.UpdateChecker.REPO_PAGE + "/releases/latest"), "links outside the mod's page are never used");
				check(com.droptracker.client.UpdateChecker.parse(good.replace("v9.9.9", "v1.4.0"), "1.4.0") == null, "the same version isn't an update");
				check(com.droptracker.client.UpdateChecker.parse(good.replace("v9.9.9", "v1.3.0"), "1.4.0") == null, "an older version isn't an update");
				check(com.droptracker.client.UpdateChecker.parse(good.replace("\"prerelease\": false", "\"prerelease\": true"), "1.4.0") == null, "test (pre-release) versions are ignored");
				check(com.droptracker.client.UpdateChecker.parse("not json", "1.4.0") == null, "a broken answer is ignored");
				check(com.droptracker.client.UpdateChecker.compare("1.10.0", "1.9.2") > 0, "1.10.0 counts as newer than 1.9.2");
				com.droptracker.client.UpdateChecker.setAvailableForTest(r);
				DropData.get().checkUpdates = false;
				check(com.droptracker.client.UpdateChecker.available() == null, "turning the check off hides the update");
				DropData.get().checkUpdates = true;
			});
			context.setScreen(DropTrackerScreen::new);
			context.waitTicks(10);
			context.takeScreenshot("drop-tracker-update-available");
			context.runOnClient(mc -> com.droptracker.client.UpdateChecker.setAvailableForTest(null));

			// 1.6: "Update now". GitHub's answer, the jar and the mods folder are all made up here.
			context.runOnClient(mc -> {
				String hash = "ab".repeat(32);
				String assets = """
						{"tag_name": "v9.9.9", "draft": false, "prerelease": false,
						 "html_url": "https://github.com/KrogenDK/rare-drop-tracker/releases/tag/v9.9.9", "body": "- x",
						 "assets": [{"name": "RareDropTracker-v9.9.9-MC26.2.jar", "size": 1234, "digest": "sha256:HASH",
						   "browser_download_url": "https://github.com/KrogenDK/rare-drop-tracker/releases/download/v9.9.9/RareDropTracker-v9.9.9-MC26.2.jar"}]}
						""".replace("HASH", hash);
				var withJar = com.droptracker.client.UpdateChecker.parse(assets, "1.6.0", "26.2");
				check(withJar != null && withJar.jarUrl() != null && withJar.sha256().equals(hash) && withJar.jarSize() == 1234, "the release's jar and fingerprint are read");
				check(com.droptracker.client.UpdateChecker.parse(assets, "1.6.0", "26.3").jarUrl() == null, "a jar for another Minecraft version is never used");
				check(com.droptracker.client.UpdateChecker.parse(assets.replace("https://github.com/KrogenDK/rare-drop-tracker/releases/download/", "https://evil.example/"), "1.6.0", "26.2").jarUrl() == null, "a jar outside the mod's releases is never used");
				check(com.droptracker.client.UpdateChecker.parse(assets.replace("sha256:" + hash, "md5:abc"), "1.6.0", "26.2").jarUrl() == null, "a jar without a SHA-256 fingerprint is never used");
				check(com.droptracker.client.UpdateChecker.parse(assets.replace("\"size\": 1234", "\"size\": 999999999"), "1.6.0", "26.2").jarUrl() == null, "a huge jar is never used");
				var noJar = com.droptracker.client.UpdateChecker.parse(assets.replace("\"assets\"", "\"other\""), "1.6.0", "26.2");
				check(noJar != null && noJar.jarUrl() == null, "a release without a jar still shows, with Download only");

				// The downloaded file is checked before it's kept.
				byte[] jar = fakeJar("{\"id\": \"raredroptracker\", \"version\": \"9.9.9\"}");
				var real = new com.droptracker.client.UpdateChecker.Release("9.9.9", "u", List.of(), "j", com.droptracker.client.AutoUpdater.sha256(jar), jar.length);
				check(rejects(jar, real) == null, "the right jar passes the checks");
				byte[] tampered = jar.clone();
				tampered[tampered.length / 2] ^= 1;
				check(String.valueOf(rejects(tampered, real)).contains("fingerprint"), "a changed jar is refused (" + rejects(tampered, real) + ")");
				byte[] other = fakeJar("{\"id\": \"someothermod\", \"version\": \"9.9.9\"}");
				check(String.valueOf(rejects(other, withHash(real, other))).contains("isn't Rare Drop Tracker"), "another mod's jar is refused");
				byte[] old = fakeJar("{\"id\": \"raredroptracker\", \"version\": \"1.0.0\"}");
				check(String.valueOf(rejects(old, withHash(real, old))).contains("isn't version"), "a jar of the wrong version is refused");

				// Waiting in the mods folder, then swapped in when the game closes.
				try {
					java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("rdt-mods");
					java.nio.file.Path installed = java.nio.file.Files.write(dir.resolve("RareDropTracker-v1.6.0-MC26.2.jar"), new byte[] {1});
					java.nio.file.Path pending = com.droptracker.client.AutoUpdater.stage(dir, "9.9.9", "26.2", jar);
					check(pending.getFileName().toString().equals("RareDropTracker-v9.9.9-MC26.2.jar.pending")
							&& !java.nio.file.Files.exists(dir.resolve("RareDropTracker-v9.9.9-MC26.2.jar.part")), "the download waits as .jar.pending, which the game doesn't load");
					check(pending.equals(com.droptracker.client.AutoUpdater.newestPending(dir)), "the waiting update is found");
					java.nio.file.Path target = com.droptracker.client.AutoUpdater.targetFor(pending);

					// The old jar still in use (Windows locks it): nothing may change, or the game would start with two copies.
					boolean locked;
					try (var hold = new java.io.RandomAccessFile(installed.toFile(), "r")) {
						boolean swapped = com.droptracker.client.AutoUpdater.apply(installed, pending, target);
						locked = java.nio.file.Files.exists(installed);
						if (locked) {
							check(!swapped && !java.nio.file.Files.exists(target) && java.nio.file.Files.exists(pending), "if the old jar is in use, everything is put back for next time");
						}
					}
					if (locked) {
						check(com.droptracker.client.AutoUpdater.apply(installed, pending, target), "the swap works once the old jar is free");
					}
					check(java.nio.file.Files.exists(target) && !java.nio.file.Files.exists(installed) && !java.nio.file.Files.exists(pending)
							&& java.util.Arrays.equals(java.nio.file.Files.readAllBytes(target), jar), "after closing: only the new jar is left");

					// The helper that swaps after the game has exited (Windows locks the jar until then).
					java.nio.file.Path oldJar = java.nio.file.Files.write(dir.resolve("RareDropTracker-v1.5.0-MC26.2.jar"), new byte[] {2});
					java.nio.file.Path waiting = com.droptracker.client.AutoUpdater.stage(dir, "9.9.10", "26.2", jar);
					java.nio.file.Path newJar = com.droptracker.client.AutoUpdater.targetFor(waiting);
					try (var hold = new java.io.RandomAccessFile(oldJar.toFile(), "r")) {
						boolean swapped = com.droptracker.client.UpdateSwapper.swap(oldJar, waiting, newJar, java.time.Duration.ofSeconds(1));
						if (java.nio.file.Files.exists(oldJar)) {
							check(!swapped && java.nio.file.Files.exists(waiting) && !java.nio.file.Files.exists(newJar), "helper: a still-locked jar leaves everything as it was");
						}
					}
					check(com.droptracker.client.UpdateSwapper.swap(oldJar, waiting, newJar, java.time.Duration.ofSeconds(5))
							&& java.nio.file.Files.exists(newJar) && !java.nio.file.Files.exists(oldJar) && !java.nio.file.Files.exists(waiting), "helper: swaps once the game has let go");
					try (var files = java.nio.file.Files.list(dir)) {
						files.forEach(f -> f.toFile().delete());
					}
					java.nio.file.Files.delete(dir);
				} catch (java.io.IOException e) {
					check(false, "update files: " + e);
				}

				com.droptracker.client.UpdateChecker.setAvailableForTest(withJar);
				com.droptracker.client.AutoUpdater.setForTest(true, com.droptracker.client.AutoUpdater.State.IDLE, "");
			});
			context.setScreen(DropTrackerScreen::new);
			context.waitTicks(10);
			context.takeScreenshot("drop-tracker-update-now");
			context.runOnClient(mc -> com.droptracker.client.AutoUpdater.setForTest(true, com.droptracker.client.AutoUpdater.State.FAILED, "the download didn't match its fingerprint"));
			context.waitTicks(5);
			context.takeScreenshot("drop-tracker-update-failed");
			context.runOnClient(mc -> {
				com.droptracker.client.AutoUpdater.setForTest(false, com.droptracker.client.AutoUpdater.State.IDLE, "");
				com.droptracker.client.UpdateChecker.setAvailableForTest(null);
			});
			context.setScreen(() -> null);
			context.setScreen(() -> new com.droptracker.client.SettingsScreen(null));
			context.waitTicks(10);
			context.takeScreenshot("drop-tracker-settings");

			// Themes and sizes.
			setLook(context, "Ocean", 0.85f, 95, "Slayers");
			context.setScreen(DropTrackerScreen::new);
			context.waitTicks(10);
			context.takeScreenshot("drop-tracker-theme-ocean-85");
			setLook(context, "Sunset", 1.0f, 70, "Pinned");
			context.setScreen(DropTrackerScreen::new);
			context.waitTicks(10);
			context.takeScreenshot("drop-tracker-theme-sunset-seethrough");
			setLook(context, "Emerald", 0.75f, 95, "All");
			context.setScreen(() -> new com.droptracker.client.SettingsScreen(null));
			context.waitTicks(10);
			context.takeScreenshot("drop-tracker-settings-emerald-75");
			setLook(context, "Violet", 1.0f, 95, "All");
			context.runOnClient(mc -> DropData.get().lastTab = "All");
			context.setScreen(() -> new HudEditScreen(null));
			context.waitTicks(10);
			context.takeScreenshot("drop-tracker-hud-editor");
			context.setScreen(() -> null);

			// 1.7: drops you already own, from menus that hold your own things (made-up menus with Hypixel's titles).
			context.runOnClient(mc -> com.droptracker.client.ChatRecorder.toggle());
			context.setScreen(() -> {
				var inv = net.minecraft.client.Minecraft.getInstance().player.getInventory();
				var shop = net.minecraft.world.inventory.ChestMenu.threeRows(1, inv);
				shop.getSlot(0).set(sbItem(net.minecraft.world.item.Items.PLAYER_HEAD, "FEL_SKULL", "Fel Skull"));
				return new net.minecraft.client.gui.screens.inventory.ContainerScreen(shop, inv, Component.literal("Auction House"));
			});
			context.waitTicks(30);
			context.runOnClient(mc -> check(!find("Fel Skull").checked, "items in the Auction House aren't yours, so they aren't ticked"));
			context.setScreen(() -> {
				var inv = net.minecraft.client.Minecraft.getInstance().player.getInventory();
				var ender = net.minecraft.world.inventory.ChestMenu.threeRows(1, inv);
				ender.getSlot(3).set(sbItem(net.minecraft.world.item.Items.FEATHER, "HOLLOW_WAND", "Hollow Wand"));
				ender.getSlot(5).set(sbItem(net.minecraft.world.item.Items.LEATHER_BOOTS, "TERROR_BOOTS", "Terror Boots"));
				return new net.minecraft.client.gui.screens.inventory.ContainerScreen(ender, inv, Component.literal("Ender Chest (1/9)"));
			});
			context.waitTicks(30);
			context.runOnClient(mc -> {
				com.droptracker.client.ChatRecorder.toggle();
				DropData.Entry wand = find("Hollow Wand");
				check(wand.checked && wand.rarity.equals("OWNED") && find("Terror Boots").checked, "ender chest: drops you own are ticked as owned");
				java.util.function.Predicate<String> own = DropDetector::isOwnMenu;
				check(own.test("Jumbo Backpack (Slot #3)") && own.test("Wardrobe (1/2)") && own.test("Pets") && own.test("Ender Chest (1/5)")
						&& own.test("(1/6) Accessory Bag") && own.test("Backpack") && own.test("(2/3) Armor Sets") && own.test("Greater Backpack (Slot #1)"),"your backpacks, wardrobe, pets and accessory bag count as yours (Hypixel's titles)");
				check(!own.test("Combat Sack") && !own.test("Bazaar") && !own.test("Auction House") && !own.test("Storage") && !own.test("Your Bags")
						&& !own.test("SkyBlock Menu") && !own.test("Backpack Shop") && !own.test("Petsitter") && !own.test("(1/3) Loadouts")
						&& !own.test("Sack of Sacks") && !own.test("Potion Bag"), "sacks, shops, Storage, Loadouts and the Bazaar never count as yours");
				// Player chat stays out of /droptracker debug logs, in every form Hypixel sends it.
				var priv = com.droptracker.client.ChatRecorder.PRIVATE;
				check(priv.matcher("[51]  Steve_Miner42: dd").find() && priv.matcher("[MVP+] Alex_Builder7: hi").find() && priv.matcher("[302] ♲ [VIP] Bob_2: gg").find()
						&& priv.matcher("Party > [MVP+] Krogen: go").find() && priv.matcher("Profile ID: 00000000-0000").find(), "player chat and your profile ID stay out of the debug log");
				check(!priv.matcher("RARE DROP! Wither Blood").find() && !priv.matcher("You are playing on profile: Mango (Co-op)").find()
						&& !priv.matcher("Switching to profile Blueberry...").find() && !priv.matcher("COMMON! +2,000 Coins gift with [MVP+] Alex_Builder7!").find(), "drop and profile messages still get into the debug log");
				try {
					String log = java.nio.file.Files.readString(com.droptracker.client.ChatRecorder.file());
					check(log.contains("[menu] Ender Chest (1/9)") && log.contains("Hollow Wand  [HOLLOW_WAND]"), "debug log records menus and their items");
				} catch (java.io.IOException e) {
					check(false, "debug log: " + e);
				}
			});
			context.setScreen(() -> null);

			// 1.7: one checklist per SkyBlock profile.
			context.runOnClient(mc -> DropData.get().profile = "");
			int[] before = new int[1];
			context.runOnClient(mc -> before[0] = DropData.get().checkedCount());
			server.runCommand("tellraw @a \"You are playing on profile: Apple\"");
			context.waitTicks(5);
			context.runOnClient(mc -> check(DropData.get().profile.equals("Apple") && DropData.get().checkedCount() == before[0], "the first profile seen keeps your progress"));
			server.runCommand("tellraw @a \"Switching to profile Banana...\"");
			context.waitTicks(5);
			context.runOnClient(mc -> check(DropData.get().profile.equals("Banana") && DropData.get().checkedCount() == 0, "another profile starts with its own empty checklist"));
			server.runCommand("tellraw @a \"RARE DROP! Wither Blood\"");
			context.waitTicks(5);
			// Back to Apple, read from the SkyBlock Menu's "Playing on: Apple" (no chat line this time).
			context.setScreen(() -> {
				var inv = net.minecraft.client.Minecraft.getInstance().player.getInventory();
				var sbMenu = net.minecraft.world.inventory.ChestMenu.sixRows(1, inv);
				var item = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.NAME_TAG);
				item.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("Profile Management"));
				item.set(net.minecraft.core.component.DataComponents.LORE, new net.minecraft.world.item.component.ItemLore(List.of(
						Component.literal("Profiles: 3/4"), Component.literal("Playing on: Apple"))));
				sbMenu.getSlot(48).set(item);
				return new net.minecraft.client.gui.screens.inventory.ContainerScreen(sbMenu, inv, Component.literal("SkyBlock Menu"));
			});
			context.waitTicks(30);
			context.setScreen(() -> null);
			context.runOnClient(mc -> {
				DropData d = DropData.get();
				check(d.profile.equals("Apple") && d.checkedCount() == before[0] && !find("Wither Blood").checked, "switching back brings your progress back");
				var banana = d.otherProfiles.get("Banana");
				check(banana != null && banana.containsKey("wither blood") && banana.get("wither blood").checked, "the other profile keeps its own drops");
			});

			// 1.7: compare codes.
			context.runOnClient(mc -> {
				var data = DropData.get();
				String code = com.droptracker.client.CompareCode.encode("Krogen_", data.entries);
				var d = com.droptracker.client.CompareCode.decode(code);
				var mine = data.entries.stream().filter(e -> e.checked && com.droptracker.client.CompareCode.comparable(e)).map(DropData.Entry::key).collect(java.util.stream.Collectors.toSet());
				check(d != null && d.name().equals("Krogen_") && d.found().equals(mine), "a compare code holds exactly what you've found (" + code.length() + " chars)");
				check(code.length() < 100, "a compare code is short enough for chat");
				char[] c = code.toCharArray();
				int i = code.length() - 3;
				c[i] = c[i] == 'A' ? 'B' : 'A';
				check(com.droptracker.client.CompareCode.decode(new String(c)) == null, "a mistyped code is refused");
				check(com.droptracker.client.CompareCode.decode(code.replace("Krogen_", "Someone")) == null, "a code with another name put in is refused");
				check(com.droptracker.client.CompareCode.decode("hello there") == null, "text that isn't a code is refused");
			});
			context.runOnClient(mc -> {
				List<DropData.Entry> friendList = new ArrayList<>();
				for (String n : List.of("Necron's Handle", "Wither Cloak Sword", "Dark Claymore", "Overflux Capacitor")) {
					DropData.Entry e = new DropData.Entry(n);
					e.checked = true;
					friendList.add(e);
				}
				String friendCode = com.droptracker.client.CompareCode.encode("Victoria", friendList);
				mc.player.connection.sendUnattendedCommand("droptracker compare " + friendCode, null);
			});
			context.waitTicks(10);
			context.runOnClient(mc -> check(mc.gui.screen() instanceof DropTrackerScreen, "/droptracker compare opens the Compare page"));
			context.takeScreenshot("drop-tracker-compare");
			context.runOnClient(mc -> DropData.get().lastTab = "All");
			context.setScreen(() -> null);
		}

		// Leaving the world lets go of every built icon, so the old world's data can be freed.
		context.waitTicks(20);
		context.runOnClient(mc -> {
			boolean anyHeld = DropData.get().entries.stream().anyMatch(e -> e.cachedIcon != null);
			check(com.droptracker.client.CatalogIcons.cachedCount() == 0 && !anyHeld, "leaving the world frees the icon caches");
		});

		if (!failures.isEmpty()) {
			throw new AssertionError("Drop tracker test failures:\n - " + String.join("\n - ", failures));
		}
		System.out.println("[DropTrackerTest] ALL CHECKS PASSED");
	}

	private static void setLook(ClientGameTestContext context, String theme, float scale, int opacity, String tab) {
		context.runOnClient(mc -> {
			DropData d = DropData.get();
			d.theme = theme;
			d.menuScale = scale;
			d.panelOpacity = opacity;
			d.lastTab = tab;
			com.droptracker.client.RareDropTrackerClient.applyTheme(theme);
		});
	}

	/** An item the way Hypixel sends it: a Skyblock ID in its custom data, and a name. */
	private static net.minecraft.world.item.ItemStack sbItem(net.minecraft.world.item.Item item, String id, String name) {
		var stack = new net.minecraft.world.item.ItemStack(item);
		var tag = new net.minecraft.nbt.CompoundTag();
		tag.putString("id", id);
		stack.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(tag));
		stack.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal(name));
		return stack;
	}

	/** A tiny jar holding only a fabric.mod.json and some filler. */
	private static byte[] fakeJar(String modJson) {
		try {
			var out = new java.io.ByteArrayOutputStream();
			try (var zip = new java.util.zip.ZipOutputStream(out)) {
				zip.putNextEntry(new java.util.zip.ZipEntry("fabric.mod.json"));
				zip.write(modJson.getBytes(java.nio.charset.StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new java.util.zip.ZipEntry("com/droptracker/Filler.class"));
				zip.write(new byte[512]);
				zip.closeEntry();
			}
			return out.toByteArray();
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	/** The same release, but with the fingerprint and size of {@code jar}, so only the other checks can fail. */
	private static com.droptracker.client.UpdateChecker.Release withHash(com.droptracker.client.UpdateChecker.Release r, byte[] jar) {
		return new com.droptracker.client.UpdateChecker.Release(r.version(), r.url(), r.points(), r.jarUrl(), com.droptracker.client.AutoUpdater.sha256(jar), jar.length);
	}

	/** Why the jar is refused, or null if it passes. */
	private static String rejects(byte[] jar, com.droptracker.client.UpdateChecker.Release r) {
		try {
			com.droptracker.client.AutoUpdater.verify(jar, r);
			return null;
		} catch (com.droptracker.client.AutoUpdater.UpdateException e) {
			return e.getMessage();
		}
	}

	private void check(boolean ok, String what) {
		System.out.println("[DropTrackerTest] " + (ok ? "PASS " : "FAIL ") + what);
		if (!ok) failures.add(what);
	}

	private static DropData.Entry find(String name) {
		String key = DropData.normalize(name);
		for (DropData.Entry e : DropData.get().entries) {
			if (e.key().equals(key)) return e;
		}
		return null;
	}

	private static DropData.Entry entry(ClientGameTestContext context, String name) {
		return context.computeOnClient(mc -> find(name));
	}
}
