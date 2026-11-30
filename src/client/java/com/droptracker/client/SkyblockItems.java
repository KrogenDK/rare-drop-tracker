package com.droptracker.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;

import java.util.Locale;
import java.util.Set;

/** Reads Hypixel Skyblock data out of the game: item IDs, item icons and whether you're on Skyblock. */
public final class SkyblockItems {
	private SkyblockItems() {}

	/**
	 * The hidden Skyblock ID Hypixel puts on every item, e.g. "JUDGEMENT_CORE".
	 * Enchanted books become "ENCHANTMENT_ULTIMATE_CHIMERA_1", the same naming other Skyblock mods use.
	 * Returns null for items without one (vanilla items, menu items).
	 */
	public static String skyblockId(ItemStack stack) {
		if (stack == null || stack.isEmpty()) return null;
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		if (data == null || data.isEmpty()) return null;
		CompoundTag tag = data.copyTag();
		// Newer Hypixel items keep the fields at the top level; older ones nest them in ExtraAttributes.
		if (tag.getString("id").isEmpty()) {
			tag = tag.getCompoundOrEmpty("ExtraAttributes");
		}
		String id = tag.getStringOr("id", "");
		if (id.isEmpty()) return null;

		if (id.equals("PET")) {
			// Pets carry their type and rarity as a JSON string: {"type":"ENDERMAN","tier":"EPIC",...}
			try {
				var info = JsonParser.parseString(tag.getStringOr("petInfo", "{}")).getAsJsonObject();
				if (info.has("type") && info.has("tier")) {
					return "PET:" + info.get("type").getAsString() + ":" + info.get("tier").getAsString();
				}
			} catch (Exception ignored) {
				// Not the shape we expected; fall through to the plain ID.
			}
		}
		if (id.equals("ENCHANTED_BOOK")) {
			CompoundTag enchants = tag.getCompoundOrEmpty("enchantments");
			Set<String> keys = enchants.keySet();
			if (keys.size() == 1) {
				String ench = keys.iterator().next();
				return "ENCHANTMENT_" + ench.toUpperCase(Locale.ROOT) + "_" + enchants.getIntOr(ench, 1);
			}
		}
		return id;
	}

	/** True if a typed name looks like an item ID ("JUDGEMENT_CORE") rather than a display name. */
	public static boolean looksLikeId(String s) {
		return s.matches("[A-Z0-9_:;-]+") && (s.contains("_") || s.length() > 3);
	}

	/** "JUDGEMENT_CORE" -> "Judgement Core". */
	public static String prettyName(String id) {
		String[] parts = id.toLowerCase(Locale.ROOT).split("_");
		StringBuilder sb = new StringBuilder();
		for (String p : parts) {
			if (p.isEmpty()) continue;
			if (!sb.isEmpty()) sb.append(' ');
			sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
		}
		return sb.toString();
	}

	public static String plainName(ItemStack stack) {
		String s = ChatFormatting.stripFormatting(stack.getHoverName().getString());
		return s == null ? "" : s.trim();
	}

	/** True while the sidebar scoreboard says SKYBLOCK, which is how Skyblock mods tell they're on it. */
	public static boolean onSkyblock(Minecraft mc) {
		if (mc.level == null) return false;
		Objective sidebar = mc.level.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
		if (sidebar == null) return false;
		String title = ChatFormatting.stripFormatting(sidebar.getDisplayName().getString());
		return title != null && title.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "").contains("SKYBLOCK");
	}

	/** Saves an item (including custom head textures) as JSON so its icon can be drawn later. */
	public static String encodeIcon(ItemStack stack) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || stack.isEmpty()) return "";
		try {
			ItemStack one = stack.copy();
			one.setCount(1);
			RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, mc.level.registryAccess());
			return ItemStack.CODEC.encodeStart(ops, one).result().map(JsonElement::toString).orElse("");
		} catch (Exception e) {
			RareDropTrackerClient.LOGGER.debug("Could not save icon", e);
			return "";
		}
	}

	public static ItemStack decodeIcon(String json) {
		Minecraft mc = Minecraft.getInstance();
		if (json == null || json.isEmpty() || mc.level == null) return null;
		try {
			RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, mc.level.registryAccess());
			return ItemStack.CODEC.parse(ops, JsonParser.parseString(json)).result().orElse(ItemStack.EMPTY);
		} catch (Exception e) {
			return ItemStack.EMPTY;
		}
	}
}
