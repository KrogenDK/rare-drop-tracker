package com.droptracker.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.item.ItemStack;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The checklist and drop history, saved to config/raredroptracker.json. */
public final class DropData {
	public static final String CUSTOM = "Custom";
	public static final List<String> CATEGORIES = List.of("Slayers", "Dungeons", "Kuudra", "Fishing", "Mining", "Misc", CUSTOM);
	private static final Set<String> RARITIES = Set.of("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC");

	/** One item on the checklist. */
	public static final class Entry {
		public String name;
		/** Slayers, Dungeons, Kuudra, Fishing, Mining, Misc or Custom. */
		public String category = CUSTOM;
		/** Where it drops, e.g. "Voidgloom Seraph" or "Floor 7". */
		public String source = "";
		/** Drop chance as text, e.g. "0.06%". */
		public String rate = "";
		public boolean checked;
		/** Pinned items are what the HUD shows. */
		public boolean pinned;
		/** How many times this drop has been seen. */
		public int count;
		/** When it was first checked off (epoch millis), 0 if never. */
		public long obtainedAt;
		/** Rarity tier from the chat message, e.g. "CRAZY RARE". Empty if checked by hand. */
		public String rarity = "";
		/** Hypixel's hidden item ID, e.g. "JUDGEMENT_CORE". Learned automatically when the item is seen. */
		public String itemId = "";
		/** The item saved as JSON, for drawing its icon. Captured the first time the item is seen. */
		public String icon = "";

		public transient long flashUntil;
		/** When a chat or sack message last counted this, so a pickup isn't counted twice. */
		public transient long lastMessageHit;
		/** Decoded icon; EMPTY means "tried and failed". */
		public transient ItemStack cachedIcon;
		private transient String cachedKey;
		private transient List<String> cachedGuesses;
		private transient List<String> cachedTerms;
		private transient String cachedSearch;

		public Entry(String name) {
			this.name = name;
		}

		void rename(String newName) {
			name = newName;
			cachedKey = null;
			cachedGuesses = null;
			cachedTerms = null;
			cachedSearch = null;
		}

		public String key() {
			if (cachedKey == null) cachedKey = normalize(name);
			return cachedKey;
		}

		/** True if a text (item name, chat line) names this entry, as whole words. */
		public boolean matchesText(String text) {
			return matchesNormalized(" " + normalize(text) + " ");
		}

		/** Same, for text already passed through {@link #normalize} and padded with spaces. */
		public boolean matchesNormalized(String paddedNormalized) {
			return matchLength(paddedNormalized) > 0;
		}

		/**
		 * How long the longest of this entry's names found in the text is (0 = not found). When one drop
		 * names several entries ("Auto Recombobulator" also contains "Recombobulator"), the longest wins.
		 */
		public int matchLength(String paddedNormalized) {
			int best = 0;
			String shortPet = shortPetName();
			for (String term : terms()) {
				if (term.length() <= best) continue;
				boolean found = term.contains("*")
						? wildcard(term).matcher(paddedNormalized).find()
						// A pet's short name ("Spirit") must end the text ("[Lvl 1] Spirit"), or "Spirit Leap" would count.
						: term.equals(shortPet) ? paddedNormalized.endsWith(" " + term + " ")
						: paddedNormalized.contains(" " + term + " ");
				if (found) best = term.length();
			}
			return best;
		}

		/** True if a normalized item name is exactly one of this entry's names. */
		public boolean isNamed(String normalized) {
			for (String term : terms()) {
				if (term.contains("*") ? wildcard(term).matcher(" " + normalized + " ").matches() : term.equals(normalized)) return true;
			}
			return false;
		}

		private static java.util.regex.Pattern wildcard(String term) {
			StringBuilder re = new StringBuilder(".* ");
			String[] parts = term.split(" ");
			for (int i = 0; i < parts.length; i++) {
				if (i > 0) re.append(' ');
				re.append(parts[i].equals("*") ? "[a-z0-9']+" : java.util.regex.Pattern.quote(parts[i]));
			}
			return java.util.regex.Pattern.compile(re.append(" .*").toString());
		}

		/**
		 * The names this entry goes by: its own, without a trailing "Pet" (chat says "PET DROP! Scatha"),
		 * and Hypixel's spelling if the catalogue's differs ("Aspect of the Dragons").
		 */
		/** "spirit" for "Spirit Pet", else null. */
		private String shortPetName() {
			String k = key();
			return k.endsWith(" pet") && k.length() > 4 ? k.substring(0, k.length() - 4) : null;
		}

		private List<String> terms() {
			if (cachedTerms != null) return cachedTerms;
			Set<String> t = new LinkedHashSet<>();
			String k = key();
			if (!k.isEmpty()) t.add(k);
			if (k.endsWith(" pet") && k.length() > 4) t.add(k.substring(0, k.length() - 4));
			String hypixel = CatalogIcons.hypixelNameFor(k);
			if (hypixel.contains("*")) {
				// "Flawless * Gemstone": the * stands for any one word (Ruby, Jade, ...).
				List<String> parts = new ArrayList<>();
				for (String part : hypixel.split("\\*", -1)) parts.add(normalize(part));
				t.add(String.join(" * ", parts).trim());
			} else if (!normalize(hypixel).isEmpty()) {
				t.add(normalize(hypixel));
			}
			cachedTerms = List.copyOf(t);
			return cachedTerms;
		}

		/** Lowercase text the search box looks through. */
		public String searchText() {
			if (cachedSearch == null) cachedSearch = normalize(name + " " + source + " " + category);
			return cachedSearch;
		}

		/** True if the entry has a real Skyblock ID: learned from the item, or from the catalogue. */
		public boolean hasKnownId() {
			return (itemId != null && !itemId.isEmpty()) || !CatalogIcons.idFor(key()).isEmpty();
		}

		/** True if a Skyblock ID is this entry's (known, or guessed from the name). */
		public boolean matchesId(String stackId) {
			if (stackId == null) return false;
			// Master Mode drops are the same item with a STARRED_ ID.
			if (stackId.startsWith("STARRED_") && matchesId(stackId.substring(8))) return true;
			if (itemId != null && !itemId.isEmpty() && itemId.equals(stackId)) return true;
			for (String guess : guessedIds()) {
				if (guess.endsWith("*") ? stackId.startsWith(guess.substring(0, guess.length() - 1)) : guess.equals(stackId)) {
					return true;
				}
			}
			return false;
		}

		/**
		 * True if an inventory item is this entry: by Skyblock ID, or by name. An item whose ID is known to be
		 * something else never matches by name, so "Auto Recombobulator 3000" doesn't count as "Recombobulator".
		 */
		public boolean matchesStack(String stackId, String paddedNormalizedName) {
			if (stackId != null) {
				if (matchesId(stackId)) return true;
				if (hasKnownId()) return false;
			}
			return paddedNormalizedName.length() > 2 && matchesNormalized(paddedNormalizedName);
		}

		/** Likely Skyblock IDs for this name: "Giant's Sword" -> GIANTS_SWORD, "Smite 6" -> ENCHANTMENT_SMITE_6, pets -> PET:TYPE:TIER. */
		private List<String> guessedIds() {
			if (cachedGuesses != null) return cachedGuesses;
			Set<String> guesses = new LinkedHashSet<>();
			String base = normalize(name).replace("'", "").toUpperCase(Locale.ROOT).replace(' ', '_');
			String catalogId = CatalogIcons.idFor(key());
			if (!catalogId.isEmpty()) guesses.add(catalogId);
			if (!base.isEmpty()) {
				guesses.add(base);
				if (base.matches(".*_\\d+$")) {
					guesses.add("ENCHANTMENT_" + base);
					guesses.add("ENCHANTMENT_ULTIMATE_" + base);
				}
				List<String> words = new ArrayList<>(List.of(base.split("_")));
				if (words.size() > 1 && words.getLast().equals("PET")) words.removeLast();
				if (!words.isEmpty() && RARITIES.contains(words.getFirst()) && words.size() > 1) {
					String tier = words.removeFirst();
					guesses.add("PET:" + String.join("_", words) + ":" + tier);
				} else if (!words.isEmpty()) {
					guesses.add("PET:" + String.join("_", words) + ":*");
				}
			}
			cachedGuesses = List.copyOf(guesses);
			return cachedGuesses;
		}

		public ItemStack iconStack() {
			if (cachedIcon == null && icon != null && !icon.isEmpty()) {
				cachedIcon = SkyblockItems.decodeIcon(icon);
			}
			if (cachedIcon != null && !cachedIcon.isEmpty()) return cachedIcon;
			// Not seen yet (or the saved one is broken): use the catalogue's picture of it.
			return CatalogIcons.get(this);
		}

		/** Learns the ID and icon from a matching item, if not known yet. Returns true if anything changed. */
		public boolean learnFrom(ItemStack stack, String stackId) {
			boolean changed = false;
			if ((itemId == null || itemId.isEmpty()) && stackId != null) {
				itemId = stackId;
				changed = true;
			}
			if (icon == null || icon.isEmpty()) {
				String json = SkyblockItems.encodeIcon(stack);
				if (!json.isEmpty()) {
					icon = json;
					cachedIcon = null;
					changed = true;
				}
			}
			return changed;
		}

		/** "Voidgloom Seraph · 0.06%" */
		public String detail() {
			if (source.isEmpty() && rate.isEmpty()) return "";
			if (rate.isEmpty()) return source;
			if (source.isEmpty()) return rate;
			return source + " · " + rate;
		}
	}

	/** One line of the drop log. */
	public static final class LogLine {
		public String rarity;
		public String item;
		public long time;

		public LogLine(String rarity, String item, long time) {
			this.rarity = rarity;
			this.item = item;
			this.time = time;
		}
	}

	/** One drop's progress on a SkyBlock profile that isn't the one shown right now (1.7). */
	public static final class Progress {
		public boolean checked;
		public int count;
		public long obtainedAt;
		public String rarity = "";
	}

	public List<Entry> entries = new ArrayList<>();
	public List<LogLine> log = new ArrayList<>();
	public boolean hudEnabled = true;
	public boolean scanInventory = true;
	public boolean hideCheckedOnHud = false;
	/** Only react to drops while the scoreboard shows SKYBLOCK. */
	public boolean onlySkyblock = true;
	/** HUD position and size, so it can be moved out of the way of other mods' overlays. */
	public int hudX = 4;
	public int hudY = 4;
	public float hudScale = 1.0f;
	/** Last tab open in the checklist window. */
	public String lastTab = "All";
	/** Dropdown groups that are open in the checklist, as "page/group" (e.g. "Slayers/Revenant Horror"). */
	public Set<String> expanded = new java.util.HashSet<>();

	// ---- Look (1.1). Missing in a 1.0 save file, so they simply start at these defaults.
	/** Colour theme for the window and HUD: Violet, Ocean, Emerald, Crimson, Sunset, Rose or Mono. */
	public String theme = "Violet";
	/** Size of the checklist window, 0.75 - 1.5. */
	public float menuScale = 1.0f;
	/** How solid the window background is, in percent (60 - 100). */
	public int panelOpacity = 95;
	/** How solid the HUD background is, in percent (0 - 100). */
	public int hudOpacity = 80;
	/** Most pinned drops the HUD lists. */
	public int hudRows = 10;
	/** Show drop chances next to drops you haven't found. */
	public boolean showRates = true;
	/** Sound and pop-up when a drop is ticked off. */
	public boolean celebrate = true;
	/** Save format version, so later versions know what they're reading. */
	public int dataVersion = 2;

	// ---- What's new (1.3). Missing in older save files, which counts as "not seen yet".
	/** The mod version whose What's new notes you've opened. */
	public String lastSeenVersion = "";
	/** The mod version whose "updated" chat message was shown. */
	public String announcedVersion = "";
	/** Ask GitHub once per game start whether a newer version is out (1.4). */
	public boolean checkUpdates = true;

	// ---- 1.7. Missing in older save files, so they start at these defaults.
	/** Keep a separate checklist for each SkyBlock profile. */
	public boolean splitProfiles = true;
	/** The SkyBlock profile the checklist shows (its progress is in the entries); "" until one has been seen. */
	public String profile = "";
	/** Progress of your other SkyBlock profiles: profile name -> drop key -> progress. */
	public Map<String, Map<String, Progress>> otherProfiles = new HashMap<>();

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final int MAX_LOG = 100;
	/** Most SkyBlock profiles kept (Hypixel allows far fewer). */
	private static final int MAX_PROFILES = 20;
	/** Old starter items whose real ID differs from the name. */
	private static final Map<String, String> KNOWN_IDS = Map.of(
			"necron's handle", "NECRON_HANDLE",
			"recombobulator", "RECOMBOBULATOR_3000");
	private static DropData instance;

	public static DropData get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("raredroptracker.json");
	}

	/** config/raredroptracker-backups: one copy per day (last 14 kept) plus one taken before every reset. */
	public static Path backupDir() {
		return FabricLoader.getInstance().getConfigDir().resolve("raredroptracker-backups");
	}

	private static Path beforeResetFile() {
		return backupDir().resolve("before-reset.json");
	}

	private static final int DAILY_BACKUPS_KEPT = 14;

	private static DropData read(Path path) {
		try {
			DropData data = GSON.fromJson(Files.readString(path), DropData.class);
			return data != null && data.entries != null ? data : null;
		} catch (Exception e) {
			RareDropTrackerClient.LOGGER.error("Could not read {}", path, e);
			return null;
		}
	}

	private static DropData load() {
		Path path = file();
		DropData data = null;
		if (Files.exists(path)) {
			data = read(path);
			if (data == null) {
				// The save file is damaged. Keep it for inspection and fall back to the newest backup,
				// so progress is never silently lost.
				try {
					Files.copy(path, path.resolveSibling("raredroptracker.broken.json"),
							java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				} catch (IOException ignored) {
				}
				data = newestBackup();
				if (data != null) RareDropTrackerClient.LOGGER.warn("Restored progress from the newest backup");
			}
		}
		if (data == null) {
			data = new DropData();
			if (!Files.exists(path)) {
				// A brand-new player hasn't updated anything, so there's nothing "new" to point out.
				data.lastSeenVersion = Changelog.current();
				data.announcedVersion = Changelog.current();
			}
		}
		data.repair();
		data.mergeCatalog();
		data.untickOwned();
		data.save();
		if (data.checkedCount() > 0) dailyBackup();
		return data;
	}

	private static DropData newestBackup() {
		try (var files = Files.list(backupDir())) {
			for (Path p : files.filter(f -> f.getFileName().toString().startsWith("progress-"))
					.sorted(java.util.Comparator.reverseOrder()).toList()) {
				DropData d = read(p);
				if (d != null) return d;
			}
		} catch (IOException ignored) {
		}
		return null;
	}

	/** Copies the save file to backups/progress-YYYY-MM-DD.json once a day, and trims old ones. */
	private static void dailyBackup() {
		try {
			Files.createDirectories(backupDir());
			Path today = backupDir().resolve("progress-" + java.time.LocalDate.now() + ".json");
			Files.copy(file(), today, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			try (var files = Files.list(backupDir())) {
				List<Path> daily = files.filter(f -> f.getFileName().toString().startsWith("progress-"))
						.sorted(java.util.Comparator.reverseOrder()).toList();
				for (int i = DAILY_BACKUPS_KEPT; i < daily.size(); i++) Files.deleteIfExists(daily.get(i));
			}
		} catch (IOException e) {
			RareDropTrackerClient.LOGGER.warn("Could not write the daily backup", e);
		}
	}

	/** For tests: forget the in-memory copy so the next get() reads the file again, like a restart. */
	public static void reloadFromDisk() {
		instance = null;
	}

	/** Fills in anything missing from a file written by an older version or edited by hand. */
	private void repair() {
		if (entries == null) entries = new ArrayList<>();
		if (log == null) log = new ArrayList<>();
		entries.removeIf(e -> e == null || e.name == null || e.name.isBlank());
		for (Entry e : entries) {
			if (e.rarity == null) e.rarity = "";
			if (e.icon == null) e.icon = "";
			if (e.source == null) e.source = "";
			if (e.rate == null) e.rate = "";
			if (e.category == null || !CATEGORIES.contains(e.category)) e.category = CUSTOM;
			if (e.itemId == null) e.itemId = "";
			if (e.itemId.isEmpty()) e.itemId = KNOWN_IDS.getOrDefault(e.name.toLowerCase(Locale.ROOT), "");
			// Older versions could learn the wrong ID (and picture) from an item with a similar name.
			// Hypixel's own ID from the catalogue wins.
			String catalogId = CatalogIcons.idFor(e.key());
			if (!catalogId.isEmpty() && !catalogId.contains("*") && !catalogId.equals(e.itemId)) {
				if (!e.itemId.isEmpty()) e.icon = "";
				e.itemId = catalogId;
			}
		}
		// These were in the first version's starter list by mistake or as duplicates; drop them if never used.
		entries.removeIf(e -> (e.name.equals("Kraken Pearl") || e.name.equals("Ender Slayer VII")) && !e.checked && e.count == 0);
		if (hudScale < 0.5f || hudScale > 2.0f) hudScale = 1.0f;
		if (lastTab == null) lastTab = "All";
		if (expanded == null) expanded = new java.util.HashSet<>();
		if (theme == null) theme = "Violet";
		if (profile == null) profile = "";
		if (otherProfiles == null) otherProfiles = new HashMap<>();
		otherProfiles.values().removeIf(java.util.Objects::isNull);
		for (Map<String, Progress> p : otherProfiles.values()) {
			p.values().removeIf(java.util.Objects::isNull);
			for (Progress pr : p.values()) if (pr.rarity == null) pr.rarity = "";
		}
		if (lastSeenVersion == null) lastSeenVersion = "";
		if (announcedVersion == null) announcedVersion = "";
		if (menuScale < 0.75f || menuScale > 1.5f) menuScale = 1.0f;
		panelOpacity = Math.clamp(panelOpacity, 60, 100);
		hudOpacity = Math.clamp(hudOpacity, 0, 100);
		hudRows = Math.clamp(hudRows, 3, 20);
		dataVersion = 2;
	}

	/** Adds every drop from the built-in catalogue that isn't on the list yet, and fills in sources and rates. */
	/** Catalogue names that were corrected; progress saved under the old name moves to the new one. */
	private static final Map<String, String> RENAMED = Map.of("crown of green", "Crown of Greed");

	private void mergeCatalog() {
		for (Entry e : entries) {
			String newName = RENAMED.get(e.key());
			if (newName != null && entries.stream().noneMatch(o -> o.key().equals(normalize(newName)))) e.rename(newName);
		}
		// The same for your other profiles' progress.
		for (Map<String, Progress> p : otherProfiles.values()) {
			RENAMED.forEach((oldKey, newName) -> {
				Progress old = p.remove(oldKey);
				if (old != null) p.putIfAbsent(normalize(newName), old);
			});
		}
		Map<String, Entry> byKey = new HashMap<>();
		for (Entry e : entries) byKey.put(e.key(), e);
		Map<Entry, Integer> order = new HashMap<>();
		try {
			readCatalog(byKey, order);
		} finally {
			// Catalogue order within each category; your own items stay at the end in the order you added them.
			List<Entry> custom = new ArrayList<>(entries);
			entries.sort(java.util.Comparator
					.comparingInt((Entry e) -> CATEGORIES.indexOf(e.category))
					.thenComparingInt(e -> order.getOrDefault(e, Integer.MAX_VALUE))
					.thenComparingInt(custom::indexOf));
		}
	}

	private void readCatalog(Map<String, Entry> byKey, Map<Entry, Integer> order) {

		try (InputStream in = DropData.class.getResourceAsStream("/assets/raredroptracker/rng_catalog.txt")) {
			if (in == null) return;
			BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
			String line;
			while ((line = reader.readLine()) != null) {
				line = line.trim();
				if (line.isEmpty() || line.startsWith("#")) continue;
				String[] parts = line.split("\\|");
				if (parts.length < 4) continue;
				String name = parts[2].trim();
				Entry e = byKey.get(normalize(name));
				if (e == null) {
					e = new Entry(name);
					entries.add(e);
					byKey.put(e.key(), e);
				} else if (e.category.equals(CUSTOM)) {
					e.name = name;
				}
				e.category = parts[0].trim();
				e.source = parts[1].trim();
				e.rate = parts[3].trim();
				order.put(e, order.size());
			}
		} catch (IOException e) {
			RareDropTrackerClient.LOGGER.error("Could not read the RNG catalogue", e);
		}
	}

	/** Set when a new drop was found, so the next save also refreshes today's backup. */
	private transient boolean backupOnSave;

	/** Called when a drop is ticked off for the first time. */
	public void newDropFound() {
		backupOnSave = true;
	}

	private static final java.time.format.DateTimeFormatter STAMP =
			java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
	private static final int CHANGE_BACKUPS_KEPT = 20;

	/**
	 * Saves a copy of the progress as it is right now, before unticking or deleting something
	 * (backups/change-...json, last 20 kept). Open the backups folder from Settings to get one back.
	 */
	/**
	 * 1.7.0 and 1.7.1 ticked drops just because they were in your menus (marked "OWNED"). Only real drops count, so
	 * those are unticked, on every profile, after a backup. Returns how many were unticked.
	 */
	public int untickOwned() {
		long owned = entries.stream().filter(e -> "OWNED".equals(e.rarity)).count()
				+ otherProfiles.values().stream().flatMap(p -> p.values().stream()).filter(p -> "OWNED".equals(p.rarity)).count();
		if (owned == 0) return 0;
		backupBeforeChange("owned");
		for (Entry e : entries) {
			if (!"OWNED".equals(e.rarity)) continue;
			e.checked = false;
			e.count = 0;
			e.obtainedAt = 0;
			e.rarity = "";
		}
		for (Map<String, Progress> p : otherProfiles.values()) p.values().removeIf(pr -> "OWNED".equals(pr.rarity));
		RareDropTrackerClient.LOGGER.info("Drop Tracker: unticked {} drops that were only ticked because you owned them", owned);
		return (int) owned;
	}

	public void backupBeforeChange(String what) {
		try {
			Files.createDirectories(backupDir());
			Files.writeString(backupDir().resolve("change-" + java.time.LocalDateTime.now().format(STAMP) + "-" + what + ".json"),
					GSON.toJson(this));
			try (var files = Files.list(backupDir())) {
				List<Path> changes = files.filter(f -> f.getFileName().toString().startsWith("change-"))
						.sorted(java.util.Comparator.reverseOrder()).toList();
				for (int i = CHANGE_BACKUPS_KEPT; i < changes.size(); i++) Files.deleteIfExists(changes.get(i));
			}
		} catch (IOException e) {
			RareDropTrackerClient.LOGGER.warn("Could not write a backup", e);
		}
	}

	public void save() {
		try {
			Files.createDirectories(file().getParent());
			Path tmp = file().resolveSibling("raredroptracker.json.tmp");
			Files.writeString(tmp, GSON.toJson(this));
			try {
				Files.move(tmp, file(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
						java.nio.file.StandardCopyOption.ATOMIC_MOVE);
			} catch (java.nio.file.AtomicMoveNotSupportedException e) {
				Files.move(tmp, file(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
			if (backupOnSave) {
				backupOnSave = false;
				dailyBackup();
			}
		} catch (IOException e) {
			RareDropTrackerClient.LOGGER.error("Could not save rare drop tracker data", e);
		}
	}

	/** Adds by display name ("Judgement Core") or by Skyblock ID ("JUDGEMENT_CORE"). */
	public boolean add(String name) {
		String trimmed = name.trim();
		if (trimmed.isEmpty()) return false;
		if (SkyblockItems.looksLikeId(trimmed)) {
			return add(SkyblockItems.prettyName(trimmed), trimmed, null);
		}
		return add(trimmed, "", null);
	}

	/** Adds an item, optionally with its ID and icon. If it's already listed, it gets pinned instead. */
	public boolean add(String name, String itemId, ItemStack stack) {
		String key = normalize(name);
		for (Entry e : entries) {
			if (e.key().equals(key) || (!itemId.isEmpty() && itemId.equals(e.itemId))) {
				if (stack != null) e.learnFrom(stack, itemId.isEmpty() ? null : itemId);
				e.pinned = true;
				save();
				return false;
			}
		}
		Entry entry = new Entry(name);
		entry.itemId = itemId;
		entry.pinned = true;
		if (stack != null) entry.learnFrom(stack, itemId.isEmpty() ? null : itemId);
		entries.add(entry);
		save();
		return true;
	}

	public void remove(Entry entry) {
		backupBeforeChange("delete");
		entries.remove(entry);
		save();
	}

	/** Unticks everything. A copy of the progress is saved first, so the reset can be undone. */
	public void resetAll() {
		try {
			Files.createDirectories(backupDir());
			Files.writeString(beforeResetFile(), GSON.toJson(this));
		} catch (IOException e) {
			RareDropTrackerClient.LOGGER.warn("Could not back up before reset", e);
		}
		for (Entry e : entries) {
			e.checked = false;
			e.count = 0;
			e.obtainedAt = 0;
			e.rarity = "";
		}
		save();
	}

	public static boolean canUndoReset() {
		return Files.exists(beforeResetFile());
	}

	/** Puts back the progress from just before the last reset. */
	public static boolean undoReset() {
		DropData old = read(beforeResetFile());
		if (old == null) return false;
		DropData data = get();
		Map<String, Entry> before = new HashMap<>();
		for (Entry e : old.entries) {
			if (e != null && e.name != null) before.put(normalize(e.name), e);
		}
		for (Entry e : data.entries) {
			Entry b = before.get(e.key());
			if (b == null) continue;
			// Merge, so drops found after the reset are kept too.
			if (b.checked && (!e.checked || (b.obtainedAt > 0 && b.obtainedAt < e.obtainedAt))) {
				e.obtainedAt = b.obtainedAt;
				if (b.rarity != null && !b.rarity.isEmpty()) e.rarity = b.rarity;
			}
			e.checked |= b.checked;
			e.count += b.count;
		}
		data.save();
		try {
			Files.deleteIfExists(beforeResetFile());
		} catch (IOException ignored) {
		}
		return true;
	}

	/**
	 * Shows the given SkyBlock profile's progress (1.7). The first profile seen keeps what's already ticked; after that,
	 * the progress you had is put away under its profile and the new profile's is brought out (empty if it's new).
	 * Pins, icons and your own items are shared. Returns true if the checklist changed.
	 */
	public boolean switchProfile(String name) {
		if (!splitProfiles || name == null || name.isBlank() || name.equals(profile)) return false;
		if (profile.isEmpty()) {
			profile = name;
			save();
			return false;
		}
		backupBeforeChange("profile");
		Map<String, Progress> mine = new HashMap<>();
		for (Entry e : entries) {
			if (!e.checked && e.count == 0) continue;
			Progress p = new Progress();
			p.checked = e.checked;
			p.count = e.count;
			p.obtainedAt = e.obtainedAt;
			p.rarity = e.rarity;
			mine.put(e.key(), p);
		}
		Map<String, Progress> next = otherProfiles.remove(name);
		// Hypixel allows a handful of profiles; a brand-new one is only kept if there's room, so the file can't grow forever.
		if (next != null || otherProfiles.size() < MAX_PROFILES) otherProfiles.put(profile, mine);
		else if (!mine.isEmpty()) return false;
		for (Entry e : entries) {
			Progress p = next == null ? null : next.get(e.key());
			e.checked = p != null && p.checked;
			e.count = p == null ? 0 : p.count;
			e.obtainedAt = p == null ? 0 : p.obtainedAt;
			e.rarity = p == null ? "" : p.rarity;
		}
		profile = name;
		save();
		return true;
	}

	public void addLog(String rarity, String item) {
		log.add(0, new LogLine(rarity, item, System.currentTimeMillis()));
		while (log.size() > MAX_LOG) log.remove(log.size() - 1);
	}

	/** Forgets every built icon (they're rebuilt when needed), e.g. after leaving a server. */
	public void forgetIcons() {
		for (Entry e : entries) e.cachedIcon = null;
		CatalogIcons.refresh();
	}

	public int checkedCount() {
		int n = 0;
		for (Entry e : entries) if (e.checked) n++;
		return n;
	}

	public boolean anyPinned() {
		for (Entry e : entries) if (e.pinned) return true;
		return false;
	}

	private static final String[] ROMAN = {"", "i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x"};

	/** Lowercase, colour codes and punctuation removed, roman numerals turned into digits, spaces collapsed. */
	public static String normalize(String s) {
		String noColor = s.replaceAll("§.", "").replace('\u2019', '\'');
		String cleaned = noColor.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9' ]", " ").replaceAll("\\s+", " ").trim();
		if (cleaned.isEmpty()) return cleaned;
		String[] words = cleaned.split(" ");
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < words.length; i++) {
			String w = words[i];
			// Only the last word: "Looting VII" -> "looting 7", without touching words like "I" elsewhere.
			if (i == words.length - 1 && i > 0) {
				for (int n = 1; n < ROMAN.length; n++) {
					if (ROMAN[n].equals(w)) {
						w = Integer.toString(n);
						break;
					}
				}
			}
			if (i > 0) sb.append(' ');
			sb.append(w);
		}
		return sb.toString();
	}
}
