package com.droptracker.client;

import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The "What's new" notes, read from changelog.txt inside the mod, and whether you've seen this version's notes yet.
 * Everything is built in, so it works offline.
 */
public final class Changelog {
	/** One version's notes. */
	public record Version(String version, String date, List<String> points) {}

	private static List<Version> versions;

	private Changelog() {}

	/** All versions, newest first. */
	public static synchronized List<Version> all() {
		if (versions != null) return versions;
		List<Version> list = new ArrayList<>();
		try (InputStream in = Changelog.class.getResourceAsStream("/assets/raredroptracker/changelog.txt")) {
			if (in != null) {
				BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
				String version = null, date = "";
				List<String> points = new ArrayList<>();
				String line;
				while ((line = reader.readLine()) != null) {
					line = line.strip();
					if (line.startsWith("## ")) {
						if (version != null) list.add(new Version(version, date, List.copyOf(points)));
						String[] head = line.substring(3).split("\\|", 2);
						version = head[0].strip();
						date = head.length > 1 ? head[1].strip() : "";
						points.clear();
					} else if (line.startsWith("- ") && version != null) {
						points.add(line.substring(2).strip());
					}
				}
				if (version != null) list.add(new Version(version, date, List.copyOf(points)));
			}
		} catch (Exception e) {
			RareDropTrackerClient.LOGGER.warn("Drop Tracker: could not read the changelog", e);
		}
		versions = List.copyOf(list);
		return versions;
	}

	/** The version of the mod that is running, e.g. "1.3.0". */
	public static String current() {
		return FabricLoader.getInstance().getModContainer(RareDropTrackerClient.MOD_ID)
				.map(m -> m.getMetadata().getVersion().getFriendlyString())
				.orElse("");
	}

	/** True until you've opened the What's new page since updating. */
	public static boolean unseen() {
		String current = current();
		return !current.isEmpty() && !current.equals(DropData.get().lastSeenVersion);
	}

	public static void markSeen() {
		DropData data = DropData.get();
		if (current().equals(data.lastSeenVersion)) return;
		data.lastSeenVersion = current();
		data.save();
	}

	/** True if the "updated" chat message for this version still has to be shown. */
	public static boolean shouldAnnounce() {
		DropData data = DropData.get();
		return unseen() && !current().equals(data.announcedVersion);
	}

	public static void markAnnounced() {
		DropData data = DropData.get();
		data.announcedVersion = current();
		data.save();
	}
}
