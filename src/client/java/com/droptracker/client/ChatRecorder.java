package com.droptracker.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/**
 * /droptracker debug: writes every chat message (with hover text) to config/raredroptracker-chatlog.txt,
 * so the exact wording of Hypixel's messages can be checked. Off by default and never saved as on.
 */
public final class ChatRecorder {
	private static boolean recording;
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
	private static final long MAX_BYTES = 5L * 1024 * 1024;
	/**
	 * Private messages, party/guild/co-op chat, player chat like "[51] ♲ [MVP+] Name: text" (level, emblem and rank in
	 * front, with any spacing), and your profile's ID.
	 */
	public static final java.util.regex.Pattern PRIVATE = java.util.regex.Pattern.compile(
			"^(From|To) |^(Party|Guild|Officer|Co-op) >|^(\\[[^\\]]+\\]\\s*|[^A-Za-z0-9_\\s\\[]{1,3}\\s*)*[A-Za-z0-9_]{2,16}: |^Profile ID: ");

	private ChatRecorder() {}

	public static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("raredroptracker-chatlog.txt");
	}

	public static boolean toggle() {
		recording = !recording;
		write("==== recording " + (recording ? "started" : "stopped") + " ====");
		return recording;
	}

	public static void record(Component message, boolean overlay) {
		// The action bar (health/defense/mana) updates twice a second and never has drops in it.
		if (!recording || overlay) return;
		try {
			String plain = ChatFormatting.stripFormatting(message.getString());
			// Keep people's conversations out of the log: drops never come as private, party, guild or player chat.
			if (plain == null || PRIVATE.matcher(plain).find()) return;
			if (Files.exists(file()) && Files.size(file()) > MAX_BYTES) {
				write("==== stopped: the log reached 5 MB ====");
				recording = false;
				return;
			}
			StringBuilder sb = new StringBuilder();
			sb.append(plain);
			for (Component part : message.toFlatList()) {
				if (part.getStyle().getHoverEvent() instanceof HoverEvent.ShowText showText) {
					String hover = ChatFormatting.stripFormatting(showText.value().getString());
					if (hover != null && !hover.isBlank()) {
						sb.append("\n    hover: ").append(hover.replace("\n", "\n           "));
					}
				}
			}
			write(sb.toString());
		} catch (Exception e) {
			RareDropTrackerClient.LOGGER.debug("Chat recorder failed", e);
		}
	}

	private static String lastMenu = "";

	/**
	 * Writes the open menu's title and items (name, Skyblock ID, first lore lines) when it changes, so the exact text of
	 * Hypixel's menus can be checked too. Only the menu's own slots, not your inventory below it.
	 */
	public static void recordMenu(String title, java.util.List<net.minecraft.world.item.ItemStack> stacks) {
		if (!recording) return;
		try {
			StringBuilder sb = new StringBuilder("[menu] ").append(title);
			// Only the title and item names decide whether the menu changed, so ticking timers don't write it again.
			StringBuilder names = new StringBuilder(title);
			for (int i = 0; i < stacks.size(); i++) {
				var stack = stacks.get(i);
				String itemName = SkyblockItems.plainName(stack);
				if (itemName.isBlank()) continue; // glass panes and other fillers
				names.append('\n').append(itemName).append(' ').append(stack.getCount());
				sb.append("\n    ").append(itemName);
				if (stack.getCount() > 1) sb.append(" x").append(stack.getCount());
				String id = SkyblockItems.skyblockId(stack);
				if (id != null) sb.append("  [").append(id).append("]");
				var lore = stack.get(net.minecraft.core.component.DataComponents.LORE);
				if (lore != null) {
					int n = 0;
					for (Component line : lore.lines()) {
						String text = ChatFormatting.stripFormatting(line.getString());
						if (text == null || text.isBlank()) continue;
						sb.append("\n        | ").append(text);
						if (++n == 6) break;
					}
				}
			}
			String key = names.toString();
			if (key.equals(lastMenu)) return;
			lastMenu = key;
			String text = sb.toString();
			if (Files.exists(file()) && Files.size(file()) > MAX_BYTES) {
				write("==== stopped: the log reached 5 MB ====");
				recording = false;
				return;
			}
			write(text);
		} catch (Exception e) {
			RareDropTrackerClient.LOGGER.debug("Menu recorder failed", e);
		}
	}

	private static void write(String line) {
		try {
			Files.writeString(file(), LocalTime.now().format(TIME) + "  " + line + System.lineSeparator(),
					StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException e) {
			RareDropTrackerClient.LOGGER.warn("Could not write {}", file(), e);
		}
	}
}
