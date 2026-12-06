package com.droptracker.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Watches chat, sack messages and inventory pickups, and ticks checklist entries off.
 * Uses only Fabric API events (no mixins), never cancels or edits messages, and catches its own
 * errors, so it can't interfere with other mods that also read chat.
 */
public final class DropDetector {
	/**
	 * Hypixel drop lines, for example:
	 * "RARE DROP! Enchanted Ender Pearl (+201% ✯ Magic Find)"
	 * "CRAZY RARE DROP! (Warden Heart) (+300% ✯ Magic Find)"
	 * "PET DROP! Legendary Ender Dragon"
	 */
	private static final Pattern DROP = Pattern.compile("^([A-Z][A-Z ]*?) (DROP|REWARD)! *(.+)$");
	private static final Pattern MAGIC_FIND = Pattern.compile("\\s*\\(\\+[^)]*\\)\\s*$");
	/** "RNG DROP! [VIP+] someone just found a Necron's Handle!": a drop announced for a player, maybe not you. */
	private static final Pattern PLAYER_FOUND = Pattern.compile("^(?:\\[[^\\]]*\\]\\s*)*([A-Za-z0-9_]{2,16}) (?:just )?found (?:an? )?(.+?)!?$");
	private static final Pattern AMOUNT = Pattern.compile("\\s*x\\d[\\d,]*\\s*$");
	/** One line of the [Sacks] hover text: "  +1 Judgement Core (Combat Sack)". */
	private static final Pattern SACK_LINE = Pattern.compile("^\\s*\\+([\\d,]+) (.+?) \\((.+?)\\)\\s*$");
	/** A pickup within this long of a chat/sack message for the same item is the same drop. */
	private static final long SAME_DROP_MS = 15_000;

	private int tickCounter;
	/** How many of each checklist item were in the inventory at the last scan. */
	private final Map<DropData.Entry, Integer> lastCounts = new HashMap<>();
	/** Checklist items that existed at the last scan; newer ones get counted from the next scan on. */
	/** Drops whose count went up at the last look; they're counted only if still up at the next one. */
	private final java.util.Set<DropData.Entry> pendingGain = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
	private final java.util.Set<DropData.Entry> knownEntries =java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
	private boolean needsBaseline = true;
	private LocalPlayer lastPlayer;
	private ClientLevel lastLevel;

	// ---------------------------------------------------------------- chat

	/**
	 * Messages that mean items are about to land in your inventory without being a drop: taking items out of
	 * sacks (/gfs), claiming the item stash, Bazaar and Auction House purchases. Matched loosely on purpose,
	 * since Hypixel's exact wording varies.
	 */
	private static final Pattern NOT_A_DROP = Pattern.compile(
			"(?i)^\\[Bazaar\\]|^\\[Auction\\]|from your sacks|^\\[Sacks\\].*-\\d|item stash|material stash"
					+ "|^You (claimed|purchased|collected|picked up)\\b|^Moved \\d");
	/** How long pickups are ignored after one of those messages. */
	private static final long NOT_A_DROP_MS = 5_000;
	private long ignorePickupsUntil;

	/** "CRYSTAL NUCLEUS LOOT BUNDLE" is followed by one line per item; those lines count as drops. */
	private static final Pattern NUCLEUS_HEADER = Pattern.compile("(?i)CRYSTAL NUCLEUS LOOT BUNDLE");
	private static final long NUCLEUS_LINES_MS = 3_000;
	private long nucleusLinesUntil;

	/**
	 * Dungeon reward chests list what you got after "  OBSIDIAN CHEST REWARDS", one item per line, ending with
	 * an empty line. Only "RARE REWARD!" lines say they're rare, so the rest are read here.
	 */
	private static final Pattern CHEST_HEADER = Pattern.compile("^(?:[A-Z]+ )+CHEST REWARDS$");
	private static final long CHEST_LINES_MS = 3_000;
	private long chestLinesUntil;

	/** "Switching to profile Blueberry..." (seen on Hypixel) or "You are playing on profile: Mango". */
	private static final Pattern PROFILE = Pattern.compile("^(?:You are playing on profile: |Switching to profile )([A-Za-z]{1,32})\\b.*");
	/** The SkyBlock Menu's Profile Management item says "Playing on: Mango". */
	private static final Pattern PLAYING_ON = Pattern.compile("^Playing on: ([A-Za-z]{1,32})$");
	/** A page number in front of a menu's title, like Hypixel's "(1/6) Accessory Bag". */
	private static final Pattern PAGE_PREFIX = Pattern.compile("^\\(\\d+/\\d+\\)\\s*");

	/**
	 * Menus that only hold your own things: what's in them is yours, so those drops can be ticked as owned.
	 * Shops, the Auction House, the Bazaar, recipes and sacks (which list items you have 0 of) never match.
	 */
	public static final Pattern OWN_MENU = Pattern.compile("^(Ender Chest|(Small |Medium |Large |Greater |Jumbo )?Backpack|Wardrobe|Armor Sets|Pets|Accessory Bag|Personal Vault)(\\s*\\(.*\\))?$");
	private int menuTicks;

	/** Called for every game message, including ones another mod chose to hide. */
	public void onGameMessage(Component message, boolean overlay) {
		ChatRecorder.record(message, overlay);
		if (overlay) return;
		try {
			if (!active()) return;
			handleMessage(message);
		} catch (Exception e) {
			RareDropTrackerClient.LOGGER.warn("Drop Tracker: could not read a chat message", e);
		}
	}

	/** Same as above but skips the Skyblock check, for /droptracker test. */
	public void testMessage(Component message) {
		handleMessage(message);
	}

	private void handleMessage(Component message) {
		String plain = ChatFormatting.stripFormatting(message.getString());
		if (plain == null) return;
		plain = plain.trim();
		// Our own "[Drop Tracker] Checked off ..." lines come back through chat; never count them.
		if (plain.startsWith("[Drop Tracker]")) return;

		Matcher profileLine = PROFILE.matcher(plain);
		if (profileLine.matches()) {
			onProfile(profileLine.group(1));
			return;
		}

		if (NOT_A_DROP.matcher(plain).find()) {
			ignorePickupsUntil = System.currentTimeMillis() + NOT_A_DROP_MS;
		}

		if (plain.startsWith("[Sacks]")) {
			handleSacks(message);
			return;
		}

		if (NUCLEUS_HEADER.matcher(plain).find()) {
			nucleusLinesUntil = System.currentTimeMillis() + NUCLEUS_LINES_MS;
			return;
		}
		if (CHEST_HEADER.matcher(plain).matches()) {
			chestLinesUntil = System.currentTimeMillis() + CHEST_LINES_MS;
			return;
		}
		if (plain.isEmpty()) {
			chestLinesUntil = 0; // the chest's list ends with an empty line
			return;
		}

		Matcher m = DROP.matcher(plain);
		if (!m.matches()) {
			long now = System.currentTimeMillis();
			if (now < chestLinesUntil) {
				handleListLine(plain, "CHEST");
			} else if (now < nucleusLinesUntil) {
				handleListLine(plain, "NUCLEUS");
			}
			return;
		}

		String rarity = m.group(1).trim();
		String found = m.group(3).trim();
		Matcher who = PLAYER_FOUND.matcher(found);
		if (who.matches()) {
			// Someone else's drop is shown to the whole party; only count it when it's yours.
			String name = who.group(1);
			if (!name.equals("You") && !name.equalsIgnoreCase(Minecraft.getInstance().getUser().getName())) return;
			found = who.group(2);
		}
		String item = cleanItem(found);
		DropData data = DropData.get();
		// Some drops show their rarity only as the item's colour: "PET DROP! Enderman" (purple = epic),
		// "RARE DROP! Combat Exp Boost" (blue = rare). Try the name with that rarity in front as well;
		// the longest match wins, so "Epic Combat EXP Boost" beats a plain "Combat Exp Boost".
		String tier = tierFromColour(message);
		String withTier = tier != null && !item.toUpperCase(java.util.Locale.ROOT).startsWith(tier)
				? SkyblockItems.prettyName(tier) + " " + item : item;
		List<DropData.Entry> hits = bestMatches(data, " " + DropData.normalize(withTier) + " ");
		data.addLog(rarity, rarity.equals("PET") ? withTier : item);
		for (DropData.Entry entry : hits) {
			entry.lastMessageHit = System.currentTimeMillis();
			markObtained(entry, rarity, 1);
		}
		data.save();
	}

	/** One item line of a Crystal Nucleus loot bundle or a dungeon chest, e.g. "Flawless Ruby Gemstone x2". */
	private void handleListLine(String plain, String source) {
		String item = cleanItem(plain.replaceFirst("^[^A-Za-z0-9(]+", ""));
		int amount = 1;
		Matcher x = Pattern.compile("\\sx([\\d,]+)\\s*$").matcher(plain);
		if (x.find()) amount = parseAmount(x.group(1));
		DropData data = DropData.get();
		List<DropData.Entry> hits = bestMatches(data, " " + DropData.normalize(item) + " ");
		if (hits.isEmpty()) return;
		data.addLog(source, item + (amount > 1 ? " x" + amount : ""));
		for (DropData.Entry entry : hits) {
			entry.lastMessageHit = System.currentTimeMillis();
			markObtained(entry, source, amount);
		}
		data.save();
	}

	/** The entries a drop names, keeping only the longest match ("Auto Recombobulator" over "Recombobulator"). */
	private static java.util.List<DropData.Entry> bestMatches(DropData data, String paddedNormalized) {
		java.util.List<DropData.Entry> best = new java.util.ArrayList<>();
		int bestLength = 0;
		for (DropData.Entry entry : data.entries) {
			int length = entry.matchLength(paddedNormalized);
			if (length == 0 || length < bestLength) continue;
			if (length > bestLength) {
				best.clear();
				bestLength = length;
			}
			best.add(entry);
		}
		return best;
	}

	/**
	 * "[Sacks] +3 items. (Last 30s.)" lists the items in its hover text. Rare drops that go straight
	 * into a sack never reach the inventory, so this is the only place they show up.
	 */
	private void handleSacks(Component message) {
		DropData data = DropData.get();
		boolean changed = false;
		for (Component part : message.toFlatList()) {
			HoverEvent hover = part.getStyle().getHoverEvent();
			if (!(hover instanceof HoverEvent.ShowText showText)) continue;
			String text = ChatFormatting.stripFormatting(showText.value().getString());
			if (text == null) continue;
			for (String line : text.split("\n")) {
				Matcher m = SACK_LINE.matcher(line);
				if (!m.matches()) continue;
				int amount = parseAmount(m.group(1));
				String item = m.group(2).trim();
				for (DropData.Entry entry : bestMatches(data, " " + DropData.normalize(item) + " ")) {
					long now = System.currentTimeMillis();
					if (now - entry.lastMessageHit < SAME_DROP_MS && entry.checked) {
						// The drop message already counted this one; the sack just stored it.
						entry.lastMessageHit = 0;
						continue;
					}
					data.addLog("SACK", item + (amount > 1 ? " x" + amount : ""));
					entry.lastMessageHit = now;
					markObtained(entry, "SACK", amount);
					changed = true;
				}
			}
		}
		if (changed) data.save();
	}

	// ---------------------------------------------------------------- inventory

	public void onTick(Minecraft mc) {
		try {
			tickInventory(mc);
		} catch (Exception e) {
			RareDropTrackerClient.LOGGER.warn("Drop Tracker: inventory scan failed", e);
			needsBaseline = true;
		}
	}

	private void tickInventory(Minecraft mc) {
		LocalPlayer player = mc.player;
		if (player == null || mc.level == null) {
			// Out of the world: let go of the old player and world, or they stay in memory until the next join.
			lastPlayer = null;
			lastLevel = null;
			lastCounts.clear();
			pendingGain.clear();
			needsBaseline = true;
			return;
		}
		// Joining, switching lobbies or changing islands gives a new player/level; start counting fresh.
		if (player != lastPlayer || mc.level != lastLevel) {
			lastPlayer = player;
			lastLevel = mc.level;
			needsBaseline = true;
		}
		// While a chest/menu is open, items moving out of it aren't new drops. Re-count after it closes.
		Screen screen = mc.gui.screen();
		if (screen instanceof AbstractContainerScreen<?> menu
				&& !(screen instanceof InventoryScreen)
				&& !(screen instanceof CreativeModeInventoryScreen)) {
			needsBaseline = true;
			// Hypixel fills menus a moment after they open, so look twice a second while one is open.
			if (++menuTicks >= 10) {
				menuTicks = 0;
				readMenu(menu);
			}
			return;
		}
		menuTicks = 0;
		// Just took items from sacks/stash or bought something: those aren't drops. Re-count afterwards.
		if (System.currentTimeMillis() < ignorePickupsUntil) {
			needsBaseline = true;
			return;
		}
		if (++tickCounter < 10) return;
		tickCounter = 0;

		DropData data = DropData.get();
		boolean counting = data.scanInventory && active();

		Map<DropData.Entry, Integer> counts = new HashMap<>();
		boolean changed = false;
		Inventory inv = player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack stack = inv.getItem(i);
			if (stack.isEmpty()) continue;
			String id = SkyblockItems.skyblockId(stack);
			String name = DropData.normalize(SkyblockItems.plainName(stack));
			String padded = " " + name + " ";
			for (DropData.Entry entry : data.entries) {
				if (entry.matchesStack(id, padded)) {
					counts.merge(entry, stack.getCount(), Integer::sum);
					// Only learn the ID and picture from a sure match, not from a similar name.
					if (entry.matchesId(id) || entry.isNamed(name)) changed |= entry.learnFrom(stack, id);
				}
			}
		}

		Map<DropData.Entry, Integer> remembered = new HashMap<>(counts);
		java.util.Set<DropData.Entry> stillPending = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		if (counting && !needsBaseline) {
			long now = System.currentTimeMillis();
			for (Map.Entry<DropData.Entry, Integer> c : counts.entrySet()) {
				DropData.Entry entry = c.getKey();
				// Just added to the list (e.g. with "+ Held"): what you already hold isn't a new drop.
				if (!knownEntries.contains(entry)) continue;
				int before = lastCounts.getOrDefault(entry, 0);
				int gained = c.getValue() - before;
				if (gained <= 0) continue;
				// Seen for the first time: while you put on armour the game can briefly show the piece twice (in your
				// hand and on you). Only count it if it's still there at the next look.
				if (!pendingGain.contains(entry)) {
					stillPending.add(entry);
					remembered.put(entry, before);
					continue;
				}
				if (now - entry.lastMessageHit < SAME_DROP_MS) {
					// The chat message already counted this drop.
					entry.lastMessageHit = 0;
					continue;
				}
				markObtained(entry, "", gained);
				changed = true;
			}
		}
		lastCounts.clear();
		lastCounts.putAll(remembered);
		pendingGain.clear();
		pendingGain.addAll(stillPending);
		knownEntries.clear();
		knownEntries.addAll(data.entries);
		needsBaseline = false;
		if (changed) data.save();
	}

	// ---------------------------------------------------------------- menus and profiles

	/** Records the open menu for /droptracker debug, and ticks drops found in menus that hold your own things. */
	private void readMenu(AbstractContainerScreen<?> menu) {
		String title = ChatFormatting.stripFormatting(menu.getTitle().getString());
		if (title == null) return;
		title = title.strip();
		List<ItemStack> menuItems = new java.util.ArrayList<>();
		List<ItemStack> all = new java.util.ArrayList<>();
		for (net.minecraft.world.inventory.Slot slot : menu.getMenu().slots) {
			ItemStack stack = slot.getItem();
			if (stack.isEmpty()) continue;
			all.add(stack);
			if (!(slot.container instanceof Inventory)) menuItems.add(stack);
		}
		ChatRecorder.recordMenu(title, menuItems);
		if (!active()) return;
		if (title.equals("SkyBlock Menu")) {
			readProfileFrom(menuItems);
			return;
		}
		String name = PAGE_PREFIX.matcher(title).replaceFirst("");
		if (!DropData.get().importOwned || !OWN_MENU.matcher(name).matches()) return;
		importOwned(all, "your " + name.replaceFirst("\\s*\\(.*$", ""));
	}

	/** True for a menu that only holds your own things, with or without a page number in front ("(1/6) Accessory Bag"). */
	public static boolean isOwnMenu(String title) {
		return OWN_MENU.matcher(PAGE_PREFIX.matcher(title).replaceFirst("")).matches();
	}

	/** Finds "Playing on: Mango" in the SkyBlock Menu, so the right profile's list shows even if the chat line was missed. */
	private static void readProfileFrom(List<ItemStack> items) {
		for (ItemStack stack : items) {
			var lore = stack.get(net.minecraft.core.component.DataComponents.LORE);
			if (lore == null) continue;
			for (Component line : lore.lines()) {
				String text = ChatFormatting.stripFormatting(line.getString());
				if (text == null) continue;
				Matcher m = PLAYING_ON.matcher(text.strip());
				if (m.matches()) {
					onProfile(m.group(1));
					return;
				}
			}
		}
	}

	/**
	 * Ticks every unticked drop among {@code stacks} as "owned" (things you already have, not new drops), and says so in
	 * one chat line. Only sure matches count: the item's Skyblock ID, or its exact name for drops without a known ID.
	 * Returns how many were ticked.
	 */
	public static int importOwned(List<ItemStack> stacks, String where) {
		DropData data = DropData.get();
		List<String> found = new java.util.ArrayList<>();
		for (ItemStack stack : stacks) {
			if (stack.isEmpty()) continue;
			String id = SkyblockItems.skyblockId(stack);
			String name = DropData.normalize(SkyblockItems.plainName(stack));
			for (DropData.Entry entry : data.entries) {
				if (entry.checked) continue;
				if (!entry.matchesId(id) && (entry.hasKnownId() || !entry.isNamed(name))) continue;
				long now = System.currentTimeMillis();
				entry.checked = true;
				if (entry.count == 0) entry.count = 1;
				if (entry.obtainedAt == 0) entry.obtainedAt = now;
				entry.rarity = "OWNED";
				entry.flashUntil = now + 1500;
				entry.learnFrom(stack, id);
				found.add(entry.name);
			}
		}
		if (found.isEmpty()) return 0;
		data.newDropFound();
		data.save();
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) {
			String list = found.size() <= 5 ? String.join(", ", found)
					: String.join(", ", found.subList(0, 5)) + " and " + (found.size() - 5) + " more";
			mc.player.sendSystemMessage(Component.empty()
					.append(Component.literal("[Drop Tracker] ").withStyle(ChatFormatting.LIGHT_PURPLE))
					.append(Component.literal("Found " + found.size() + (found.size() == 1 ? " drop" : " drops") + " you already own in " + where + ": " + list
							+ " (" + data.checkedCount() + "/" + data.entries.size() + ")").withStyle(ChatFormatting.GRAY)));
		}
		return found.size();
	}

	/** Called with the profile name from "You are playing on profile: …". */
	private static void onProfile(String name) {
		DropData data = DropData.get();
		if (!data.switchProfile(name)) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) {
			mc.player.sendSystemMessage(Component.empty()
					.append(Component.literal("[Drop Tracker] ").withStyle(ChatFormatting.LIGHT_PURPLE))
					.append(Component.literal("Showing your " + name + " profile's checklist (" + data.checkedCount() + "/" + data.entries.size()
							+ "). Each profile has its own; turn that off in Settings.").withStyle(ChatFormatting.GRAY)));
		}
	}

	/** Adds the item in your main hand to the checklist, with its Skyblock ID and icon. */
	public static Component addHeldItem(Minecraft mc) {
		if (mc.player == null) return Component.literal("You need to be in a world");
		ItemStack held = mc.player.getMainHandItem();
		if (held.isEmpty()) return Component.literal("Hold the item you want to add");
		String id = SkyblockItems.skyblockId(held);
		String name = SkyblockItems.plainName(held);
		boolean added = DropData.get().add(name, id == null ? "" : id, held);
		return Component.literal(added
				? "Added " + name + (id != null ? " (" + id + ")" : "") + " to the checklist"
				: name + " is already on the checklist");
	}

	// ---------------------------------------------------------------- shared

	private static boolean active() {
		DropData data = DropData.get();
		return !data.onlySkyblock || SkyblockItems.onSkyblock(Minecraft.getInstance());
	}

	/** Counts a drop and celebrates if this is the first time it's been ticked. */
	public static void markObtained(DropData.Entry entry, String rarity, int amount) {
		entry.count += Math.max(1, amount);
		if (!rarity.isEmpty()) entry.rarity = rarity;
		if (entry.checked) return;

		entry.checked = true;
		DropData.get().newDropFound();
		entry.obtainedAt = System.currentTimeMillis();
		entry.flashUntil = System.currentTimeMillis() + 3000;
		celebrate(entry);
	}

	private static void celebrate(DropData.Entry entry) {
		Minecraft mc = Minecraft.getInstance();
		DropData data = DropData.get();
		int done = data.checkedCount();
		int total = data.entries.size();

		if (data.celebrate) {
			mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0F));
			SystemToast.addOrUpdate(mc.gui.toastManager(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
					Component.literal("✔ " + entry.name).withStyle(ChatFormatting.GOLD),
					Component.literal("Checklist " + done + "/" + total));
		}
		if (mc.player != null) {
			mc.player.sendSystemMessage(Component.empty()
					.append(Component.literal("[Drop Tracker] ").withStyle(ChatFormatting.LIGHT_PURPLE))
					.append(Component.literal("Checked off ").withStyle(ChatFormatting.GRAY))
					.append(Component.literal(entry.name).withStyle(RarityColors.chat(entry.rarity), ChatFormatting.BOLD))
					.append(Component.literal(" (" + done + "/" + total + ")").withStyle(ChatFormatting.GRAY)));
		}
	}

	private static final Pattern LEGACY_AFTER_DROP = Pattern.compile("DROP!\\s*(?:§[0-9a-fk-or]\\s*)*?§([0-9a-f])");

	/** Reads the pet rarity from the colour of the pet's name: white common ... pink mythic. */
	private static String tierFromColour(Component message) {
		// Old-style colour codes inside the text.
		Matcher legacy = LEGACY_AFTER_DROP.matcher(message.getString());
		if (legacy.find()) {
			return tierForColour(ChatFormatting.getByCode(legacy.group(1).charAt(0)));
		}
		// Modern styled text: the first coloured part after "DROP!".
		boolean afterDrop = false;
		for (Component part : message.toFlatList()) {
			String text = part.getString();
			if (!afterDrop) {
				if (text.contains("DROP!")) afterDrop = true;
				continue;
			}
			if (text.isBlank() || part.getStyle().getColor() == null) continue;
			int rgb = part.getStyle().getColor().getValue();
			for (ChatFormatting f : new ChatFormatting[] {ChatFormatting.WHITE, ChatFormatting.GREEN, ChatFormatting.BLUE,
					ChatFormatting.DARK_PURPLE, ChatFormatting.GOLD, ChatFormatting.LIGHT_PURPLE}) {
				net.minecraft.network.chat.TextColor c = net.minecraft.network.chat.TextColor.fromLegacyFormat(f);
				if (c != null && c.getValue() == rgb) {
					return tierForColour(f);
				}
			}
			return null;
		}
		return null;
	}

	private static String tierForColour(ChatFormatting f) {
		if (f == null) return null;
		return switch (f) {
			case WHITE -> "COMMON";
			case GREEN -> "UNCOMMON";
			case BLUE -> "RARE";
			case DARK_PURPLE -> "EPIC";
			case GOLD -> "LEGENDARY";
			case LIGHT_PURPLE -> "MYTHIC";
			default -> null;
		};
	}

	private static int parseAmount(String s) {
		try {
			return Integer.parseInt(s.replace(",", ""));
		} catch (NumberFormatException e) {
			return 1;
		}
	}

	private static String cleanItem(String raw) {
		String s = MAGIC_FIND.matcher(raw.trim()).replaceAll("");
		s = AMOUNT.matcher(s).replaceAll("");
		if (s.startsWith("(") && s.endsWith(")")) {
			s = s.substring(1, s.length() - 1);
		}
		return s.trim();
	}
}
