package com.droptracker.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Asks GitHub once per game start whether a newer Rare Drop Tracker has been released.
 * Only the request itself is sent (GitHub sees your IP address, like any website); nothing about you or your
 * progress. Runs in the background, so the game never waits for it, and can be turned off in Settings.
 */
public final class UpdateChecker {
	/** The project's own page; links from GitHub's answer are only used if they point inside it. */
	public static final String REPO_PAGE = "https://github.com/KrogenDK/rare-drop-tracker";
	private static final String LATEST_API = "https://api.github.com/repos/KrogenDK/rare-drop-tracker/releases/latest";
	private static final int MAX_NOTES = 8;
	private static final int MAX_NOTE_LENGTH = 200;

	/**
	 * A newer version found on GitHub. {@code jarUrl}, {@code sha256} and {@code jarSize} describe the release's jar
	 * for "Update now"; jarUrl is null when the release has no jar that passes the checks (then only Download works).
	 */
	public record Release(String version, String url, List<String> points, String jarUrl, String sha256, long jarSize) {
		public Release(String version, String url, List<String> points) {
			this(version, url, points, null, null, 0);
		}
	}

	/** The jar can only come from this project's own release downloads. */
	private static final String DOWNLOADS = REPO_PAGE + "/releases/download/";
	private static final long MAX_JAR_SIZE = 20L * 1024 * 1024;

	private static volatile Release available;
	private static boolean checkedThisStart;
	private static boolean announcedThisStart;

	private UpdateChecker() {}

	/** The newer version, or null if you're up to date (or the check is off / hasn't finished / failed). */
	public static Release available() {
		return DropData.get().checkUpdates ? available : null;
	}

	/** Called when you join a world or server. Checks once per game start. */
	public static void onJoin() {
		if (!DropData.get().checkUpdates) return;
		if (checkedThisStart) {
			announce(); // does nothing if already shown or nothing was found
			return;
		}
		checkedThisStart = true;
		String current = Changelog.current();
		HttpRequest request = HttpRequest.newBuilder(URI.create(LATEST_API))
				.timeout(Duration.ofSeconds(8))
				.header("Accept", "application/vnd.github+json")
				.header("User-Agent", "RareDropTracker/" + current)
				.GET()
				.build();
		HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NORMAL).build();
		client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
				.thenAccept(response -> {
					if (response.statusCode() != 200) return;
					Release release = parse(response.body(), current);
					if (release != null) Minecraft.getInstance().execute(() -> {
						available = release;
						announce();
					});
				})
				.exceptionally(e -> {
					// Offline, GitHub down, blocked network: just stay quiet.
					RareDropTrackerClient.LOGGER.debug("Drop Tracker: update check failed", e);
					return null;
				})
				// One request per game start: let the connection and its thread go straight away.
				// (shutdown, not close: close would wait on itself from inside its own callback.)
				.whenComplete((ignored, e) -> client.shutdown());
	}

	/**
	 * Reads GitHub's answer. Returns the release if it's newer than {@code current}, otherwise null.
	 * Public so the tests can feed it made-up answers.
	 */
	public static Release parse(String json, String current) {
		return parse(json, current, AutoUpdater.minecraftVersion());
	}

	/** Same, for a given Minecraft version: only a jar built for it ("…-MC26.2.jar") is used for "Update now". */
	public static Release parse(String json, String current, String minecraft) {
		// A real answer is a few kilobytes; anything huge isn't what we asked for.
		if (json == null || json.length() > 1_000_000) return null;
		try {
			JsonObject o = JsonParser.parseString(json).getAsJsonObject();
			if (o.has("draft") && o.get("draft").getAsBoolean()) return null;
			if (o.has("prerelease") && o.get("prerelease").getAsBoolean()) return null;
			String version = o.get("tag_name").getAsString().replaceFirst("^[vV]", "").strip();
			if (!version.matches("\\d+(\\.\\d+){0,3}") || compare(version, current) <= 0) return null;
			// Only ever link to this project's own page, whatever the answer says.
			String url = o.has("html_url") ? o.get("html_url").getAsString() : "";
			if (!url.startsWith(REPO_PAGE + "/")) url = REPO_PAGE + "/releases/latest";
			List<String> points = notes(o.has("body") && !o.get("body").isJsonNull() ? o.get("body").getAsString() : "");
			JsonObject jar = jarAsset(o, version, minecraft);
			if (jar == null) return new Release(version, url, points);
			return new Release(version, url, points, jar.get("browser_download_url").getAsString(),
					jar.get("digest").getAsString().substring("sha256:".length()), jar.get("size").getAsLong());
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * The release's jar for this Minecraft version, if it passes every check: the exact expected name, a link inside
	 * this project's releases, a SHA-256 fingerprint and a sensible size. Otherwise null.
	 */
	private static JsonObject jarAsset(JsonObject release, String version, String minecraft) {
		if (minecraft == null || !release.has("assets") || !release.get("assets").isJsonArray()) return null;
		String name = "RareDropTracker-v" + version + "-MC" + minecraft + ".jar";
		for (var element : release.getAsJsonArray("assets")) {
			try {
				JsonObject a = element.getAsJsonObject();
				if (!name.equals(a.get("name").getAsString())) continue;
				String link = a.get("browser_download_url").getAsString();
				String digest = a.get("digest").getAsString();
				long size = a.get("size").getAsLong();
				if (!link.equals(DOWNLOADS + "v" + version + "/" + name)) return null;
				if (!digest.matches("sha256:[0-9a-f]{64}")) return null;
				if (size <= 0 || size > MAX_JAR_SIZE) return null;
				return a;
			} catch (Exception e) {
				return null;
			}
		}
		return null;
	}

	/** The "- point" lines of the release notes, as plain text. */
	private static List<String> notes(String body) {
		List<String> points = new ArrayList<>();
		for (String line : body.split("\\R")) {
			line = line.strip();
			if (!line.startsWith("- ") && !line.startsWith("* ")) continue;
			String text = line.substring(2)
					.replaceAll("\\[([^]]*)]\\([^)]*\\)", "$1") // [text](link) -> text
					.replace("**", "").replace("`", "")
					.replaceAll("[\\p{Cntrl}§]", "")
					.strip();
			if (text.length() > MAX_NOTE_LENGTH) text = text.substring(0, MAX_NOTE_LENGTH) + "…";
			if (!text.isEmpty()) points.add(text);
			if (points.size() == MAX_NOTES) break;
		}
		return List.copyOf(points);
	}

	/** Compares "1.4.0" with "1.3.12" number by number. */
	public static int compare(String a, String b) {
		String[] x = a.split("\\."), y = b.replaceFirst("^[vV]", "").split("[.+-]");
		for (int i = 0; i < Math.max(x.length, y.length); i++) {
			int p = i < x.length ? number(x[i]) : 0, q = i < y.length ? number(y[i]) : 0;
			if (p != q) return Integer.compare(p, q);
		}
		return 0;
	}

	private static int number(String s) {
		try {
			return Integer.parseInt(s.replaceAll("\\D.*", ""));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	/** "[Drop Tracker] Version 1.4.0 is out! [Download] [What's new]", once per game start. */
	static void announce() {
		Minecraft mc = Minecraft.getInstance();
		Release release = available();
		if (release == null || announcedThisStart || mc.player == null) return;
		announcedThisStart = true;
		Component download = Component.literal("[Download]").withStyle(style -> style
				.withColor(ChatFormatting.GREEN).withUnderlined(true)
				.withClickEvent(new ClickEvent.OpenUrl(URI.create(release.url())))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Opens the release page on GitHub"))));
		Component notes = Component.literal("[What's new]").withStyle(style -> style
				.withColor(ChatFormatting.AQUA).withUnderlined(true)
				.withClickEvent(new ClickEvent.RunCommand("/droptracker whatsnew"))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("See what the new version changes"))));
		Component line = Component.empty()
				.append(Component.literal("[Drop Tracker] ").withStyle(ChatFormatting.LIGHT_PURPLE))
				.append(Component.literal("Version " + release.version() + " is out! ").withStyle(ChatFormatting.GRAY));
		if (AutoUpdater.isReady(release)) {
			line = line.copy().append(Component.literal("It's downloaded and installs when you close the game. ").withStyle(ChatFormatting.GREEN));
		} else if (AutoUpdater.canUpdate(release)) {
			Component update = Component.literal("[Update now]").withStyle(style -> style
					.withColor(ChatFormatting.GREEN).withUnderlined(true)
					.withClickEvent(new ClickEvent.RunCommand("/droptracker update"))
					.withHoverEvent(new HoverEvent.ShowText(Component.literal("Downloads it now; it installs when you close the game"))));
			line = line.copy().append(update).append(" ");
		}
		mc.player.sendSystemMessage(line.copy().append(download).append(" ").append(notes));
	}

	/** For tests: pretend GitHub answered. */
	public static void setAvailableForTest(Release release) {
		available = release;
	}
}
