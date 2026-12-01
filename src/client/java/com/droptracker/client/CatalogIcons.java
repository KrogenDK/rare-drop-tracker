package com.droptracker.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Icons for every catalogue drop, so the checklist shows the real item even before you've had it.
 * The data (rng_icons.txt) is made from Hypixel's public item list and the NotEnoughUpdates item repo.
 */
public final class CatalogIcons {
	/** One line of rng_icons.txt. */
	record Def(String id, String item, boolean glint, String color, String skin, String model, String hypixelName) {}

	private static Map<String, Def> defs;
	/** Built icons by entry key. EMPTY means "could not be built". */
	private static final Map<String, ItemStack> cache = new HashMap<>();

	private CatalogIcons() {}

	private static synchronized Map<String, Def> defs() {
		if (defs != null) return defs;
		Map<String, Def> map = new HashMap<>();
		try (InputStream in = CatalogIcons.class.getResourceAsStream("/assets/raredroptracker/rng_icons.txt")) {
			if (in != null) {
				BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
				String line;
				while ((line = reader.readLine()) != null) {
					if (line.isBlank() || line.startsWith("#")) continue;
					String[] p = line.split("\\|", -1);
					if (p.length < 7) continue;
					map.putIfAbsent(DropData.normalize(p[0]), new Def(p[1], p[2], "1".equals(p[3]), p[4], p[5], p[6], p.length > 7 ? p[7] : ""));
				}
			}
		} catch (Exception e) {
			RareDropTrackerClient.LOGGER.warn("Drop Tracker: could not read the icon list", e);
		}
		defs = map;
		return defs;
	}

	/** The Skyblock ID the catalogue knows for this entry, or "" if none. */
	public static String idFor(String key) {
		Def def = defs().get(key);
		return def == null ? "" : def.id();
	}

	/** Hypixel's own name for the item when it differs from the checklist name ("Aspect of the Dragons"), or "". */
	public static String hypixelNameFor(String key) {
		Def def = defs().get(key);
		return def == null ? "" : def.hypixelName();
	}

	public static int size() {
		return defs().size();
	}

	/** Forgets built icons, so a resource pack loaded since (like Hypixel's) is picked up. */
	public static void refresh() {
		cache.clear();
	}

	/** For tests: how many icons are built right now. */
	public static int cachedCount() {
		return cache.size();
	}

	/** The catalogue icon for an entry, or null if there is none or it can't be built yet. */
	public static ItemStack get(DropData.Entry entry) {
		String key = entry.key();
		ItemStack cached = cache.get(key);
		if (cached != null) return cached.isEmpty() ? null : cached;
		Def def = defs().get(key);
		if (def == null) return null;
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) return null; // needs the game's registries; tried again later
		ItemStack stack = build(def, mc, true);
		if (stack.isEmpty()) stack = build(def, mc, false);
		cache.put(key, stack);
		return stack.isEmpty() ? null : stack;
	}

	private static ItemStack build(Def def, Minecraft mc, boolean extras) {
		JsonObject json = new JsonObject();
		json.addProperty("id", def.item());
		json.addProperty("count", 1);
		JsonObject components = new JsonObject();
		if (extras) {
			if (!def.skin().isEmpty()) {
				JsonObject texture = new JsonObject();
				texture.addProperty("name", "textures");
				texture.addProperty("value", def.skin());
				JsonArray properties = new JsonArray();
				properties.add(texture);
				JsonObject profile = new JsonObject();
				profile.add("properties", properties);
				components.add("minecraft:profile", profile);
			}
			int rgb = parseColor(def.color());
			if (rgb >= 0) components.addProperty("minecraft:dyed_color", rgb);
			if (!def.model().isEmpty() && modelExists(mc, def.model())) {
				components.addProperty("minecraft:item_model", def.model());
			}
		}
		if (def.glint()) components.addProperty("minecraft:enchantment_glint_override", true);
		json.add("components", components);
		try {
			RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, mc.level.registryAccess());
			return ItemStack.CODEC.parse(ops, json).resultOrPartial(
					err -> RareDropTrackerClient.LOGGER.debug("Drop Tracker: icon for {} failed: {}", def.item(), err))
					.orElse(ItemStack.EMPTY);
		} catch (Exception e) {
			return ItemStack.EMPTY;
		}
	}

	/** Hypixel's own item art only exists when its resource pack is loaded; otherwise the plain item is used. */
	private static boolean modelExists(Minecraft mc, String model) {
		Identifier id = Identifier.tryParse(model);
		if (id == null) return false;
		Identifier file = Identifier.fromNamespaceAndPath(id.getNamespace(), "items/" + id.getPath() + ".json");
		return mc.getResourceManager().getResource(file).isPresent();
	}

	/** "139,0,0" (Hypixel's list) or a plain number (NEU repo). Returns -1 if there is no colour. */
	static int parseColor(String s) {
		if (s == null || s.isBlank()) return -1;
		try {
			String[] p = s.split(",");
			if (p.length == 3) {
				return (Integer.parseInt(p[0].trim()) << 16) | (Integer.parseInt(p[1].trim()) << 8) | Integer.parseInt(p[2].trim());
			}
			return Integer.parseInt(s.trim()) & 0xFFFFFF;
		} catch (NumberFormatException e) {
			return -1;
		}
	}
}
