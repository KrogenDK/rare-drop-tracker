package com.droptracker.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * "Update now": downloads the new jar from the mod's GitHub release, checks it, and swaps it in when the game closes.
 *
 * <ol>
 * <li>The jar is downloaded only from this project's GitHub releases, and only when you press the button.</li>
 * <li>It must match the SHA-256 fingerprint and size GitHub lists for it, and be Rare Drop Tracker of the
 *     expected version; otherwise it's thrown away.</li>
 * <li>It waits in the mods folder as "….jar.pending". Fabric only loads ".jar" files, so it's ignored for now.</li>
 * <li>When the game closes, the pending file becomes the jar and the old jar is deleted. If the old jar can't be
 *     deleted, the swap is undone, so the game never starts with two copies; it's tried again next time.</li>
 * </ol>
 */
public final class AutoUpdater {
	public enum State { IDLE, DOWNLOADING, READY, FAILED }

	private static final String PREFIX = "RareDropTracker-v";
	private static final String PENDING = ".jar.pending";
	private static final String PART = ".jar.part";
	/** The real jar is about 130 KB; anything far bigger isn't it. */
	private static final int MAX_BYTES = 20 * 1024 * 1024;
	private static final Pattern PENDING_NAME = Pattern.compile("^" + Pattern.quote(PREFIX) + "(\\d+(?:\\.\\d+){0,3})-MC.+" + Pattern.quote(PENDING) + "$");

	private static volatile State state = State.IDLE;
	private static volatile String failure = "";
	private static volatile String readyVersion = "";
	/** For tests: act as if the mod runs from a jar in the mods folder. */
	private static volatile boolean pretendInstalledForTest;

	private AutoUpdater() {}

	public static State state() {
		return state;
	}

	/** Why the last try failed, in plain words. */
	public static String failure() {
		return failure;
	}

	/** True if "Update now" can work for this release: the release lists a checked jar, and this copy runs from a jar in the mods folder. */
	public static boolean canUpdate(UpdateChecker.Release release) {
		return release != null && release.jarUrl() != null && (pretendInstalledForTest || installedJar() != null);
	}

	/** For tests: show "Update now" even though tests don't run from a jar, or show the given state. */
	public static void setForTest(boolean pretendInstalled, State newState, String newFailure) {
		pretendInstalledForTest = pretendInstalled;
		state = newState;
		failure = newFailure;
	}

	/** True if the given release has been downloaded and installs when the game closes. */
	public static boolean isReady(UpdateChecker.Release release) {
		return release != null && state == State.READY && readyVersion.equals(release.version());
	}

	// ------------------------------------------------------------------ download

	/** Starts downloading the release (does nothing if it's already downloading or downloaded). */
	public static void start(UpdateChecker.Release release) {
		if (!canUpdate(release) || installedJar() == null || state == State.DOWNLOADING || isReady(release)) return;
		Path mods = modsDir();
		String mc = minecraftVersion();
		if (mc == null) {
			fail("this Minecraft version can't be read");
			return;
		}
		state = State.DOWNLOADING;
		failure = "";
		HttpRequest request = HttpRequest.newBuilder(URI.create(release.jarUrl()))
				.timeout(Duration.ofSeconds(60))
				.header("User-Agent", "RareDropTracker/" + Changelog.current())
				.GET()
				.build();
		// GitHub sends the file from its download server through a redirect; the fingerprint check below is what
		// makes sure it's the right file, wherever it came from.
		HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
		client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream())
				.thenApply(response -> {
					try (InputStream in = response.body()) {
						if (response.statusCode() != 200) throw new UpdateException("GitHub answered " + response.statusCode());
						byte[] jar = readAtMost(in, MAX_BYTES);
						verify(jar, release);
						return stage(mods, release.version(), mc, jar);
					} catch (IOException e) {
						throw new UpdateException("the download stopped partway");
					}
				})
				// The request timeout only covers the start of the answer; this covers a download that stalls halfway.
				.orTimeout(2, java.util.concurrent.TimeUnit.MINUTES)
				.whenComplete((pending, error) -> {
					// One download: let the connection and its thread go straight away (and stop a stalled one).
					if (error != null) client.shutdownNow();
					else client.shutdown();
					Minecraft.getInstance().execute(() -> {
						if (error != null) {
							Throwable cause = error.getCause() != null ? error.getCause() : error;
							RareDropTrackerClient.LOGGER.warn("Drop Tracker: update download failed", cause);
							fail(cause instanceof UpdateException u ? u.getMessage()
									: cause instanceof java.util.concurrent.TimeoutException ? "the download took too long" : "the download failed");
						} else {
							readyVersion = release.version();
							state = State.READY;
							tell(Component.literal("Version " + release.version() + " is downloaded. It installs when you close the game.").withStyle(ChatFormatting.GREEN));
						}
					});
				});
	}

	private static void fail(String why) {
		failure = why;
		state = State.FAILED;
		tell(Component.literal("Couldn't update: " + why + ". You can still use [Download].").withStyle(ChatFormatting.RED));
	}

	private static void tell(Component text) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;
		mc.player.sendSystemMessage(Component.empty()
				.append(Component.literal("[Drop Tracker] ").withStyle(ChatFormatting.LIGHT_PURPLE))
				.append(text));
	}

	private static byte[] readAtMost(InputStream in, int max) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] buf = new byte[16384];
		int n;
		while ((n = in.read(buf)) != -1) {
			if (out.size() + n > max) throw new UpdateException("the download was too large");
			out.write(buf, 0, n);
		}
		return out.toByteArray();
	}

	/** Throws if the downloaded bytes aren't exactly the release's jar. Public for the tests. */
	public static void verify(byte[] jar, UpdateChecker.Release release) {
		if (jar.length != release.jarSize()) throw new UpdateException("the download was " + jar.length + " bytes, not " + release.jarSize());
		if (!sha256(jar).equals(release.sha256())) throw new UpdateException("the download didn't match its fingerprint");
		JsonObject meta = modJson(jar);
		if (meta == null || !meta.has("id") || !RareDropTrackerClient.MOD_ID.equals(meta.get("id").getAsString())) {
			throw new UpdateException("the file isn't Rare Drop Tracker");
		}
		if (!meta.has("version") || !release.version().equals(meta.get("version").getAsString())) {
			throw new UpdateException("the file isn't version " + release.version());
		}
	}

	private static JsonObject modJson(byte[] jar) {
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(jar))) {
			ZipEntry entry;
			while ((entry = zip.getNextEntry()) != null) {
				if (!entry.getName().equals("fabric.mod.json")) continue;
				byte[] text = readAtMost(zip, 64 * 1024);
				return JsonParser.parseString(new String(text, StandardCharsets.UTF_8)).getAsJsonObject();
			}
		} catch (Exception e) {
			return null;
		}
		return null;
	}

	public static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e); // every Java has SHA-256
		}
	}

	/** Writes the checked jar as "RareDropTracker-vX-MCY.jar.pending" in {@code dir}. Public for the tests. */
	public static Path stage(Path dir, String version, String mc, byte[] jar) {
		try {
			clearPending(dir);
			Path part = dir.resolve(PREFIX + version + "-MC" + mc + PART);
			Path pending = dir.resolve(PREFIX + version + "-MC" + mc + PENDING);
			Files.write(part, jar);
			Files.move(part, pending, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			return pending;
		} catch (IOException e) {
			throw new UpdateException("the mods folder couldn't be written to");
		}
	}

	/** Removes our half-finished and waiting downloads. */
	private static void clearPending(Path dir) throws IOException {
		try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, PREFIX + "*.jar.{part,pending}")) {
			for (Path f : files) Files.deleteIfExists(f);
		}
	}

	/** After a restart: an update downloaded earlier but not installed yet still counts as ready. */
	static void restoreWaiting(String version) {
		if (version == null) return;
		readyVersion = version;
		state = State.READY;
	}

	// ------------------------------------------------------------------ install

	/** Called when the game closes: swaps in a downloaded update, if there is one. */
	public static void onGameClosing() {
		try {
			Path installed = installedJar();
			Path pending = newestPending(modsDir());
			if (installed == null || pending == null) return;
			Path target = targetFor(pending);
			if (apply(installed, pending, target)) {
				RareDropTrackerClient.LOGGER.info("Drop Tracker: installed {}", pending.getFileName());
			} else if (Files.isRegularFile(pending) && !Files.exists(target)) {
				// Windows keeps the jar locked until the game has exited: a small helper finishes the swap then.
				startSwapper(installed, pending, target);
			}
		} catch (Exception e) {
			RareDropTrackerClient.LOGGER.warn("Drop Tracker: couldn't install the update", e);
		}
	}

	/**
	 * Starts {@link UpdateSwapper} as its own small program, from a copy of its class in the temp folder (so it holds
	 * no jar open). It waits for this game to exit, then swaps the jars.
	 */
	private static void startSwapper(Path installed, Path pending, Path target) throws IOException {
		String exe = ProcessHandle.current().info().command().orElse(null);
		if (exe == null) return;
		// javaw has no console window to flash up.
		Path javaw = Path.of(exe).resolveSibling("javaw.exe");
		if (exe.toLowerCase(java.util.Locale.ROOT).endsWith("java.exe") && Files.isRegularFile(javaw)) exe = javaw.toString();

		Path dir = Path.of(System.getProperty("java.io.tmpdir"), "raredroptracker-update");
		Path classFile = dir.resolve("com/droptracker/client/UpdateSwapper.class");
		Files.createDirectories(classFile.getParent());
		try (InputStream in = AutoUpdater.class.getResourceAsStream("/com/droptracker/client/UpdateSwapper.class")) {
			if (in == null) return;
			Files.copy(in, classFile, StandardCopyOption.REPLACE_EXISTING);
		}
		new ProcessBuilder(exe, "-cp", dir.toString(), "com.droptracker.client.UpdateSwapper",
				Long.toString(ProcessHandle.current().pid()), installed.toString(), pending.toString(), target.toString())
				.redirectErrorStream(true)
				.redirectOutput(ProcessBuilder.Redirect.appendTo(dir.resolve("swap.log").toFile()))
				.start();
		RareDropTrackerClient.LOGGER.info("Drop Tracker: {} installs once the game has closed", pending.getFileName());
	}

	/**
	 * Puts {@code pending} in place as {@code target} and deletes {@code installed}. If the old jar can't be deleted,
	 * everything is put back as it was, so the game never starts with two copies. Public for the tests.
	 */
	public static boolean apply(Path installed, Path pending, Path target) throws IOException {
		if (!Files.isRegularFile(pending) || Files.exists(target)) return false;
		Files.move(pending, target);
		try {
			Files.delete(installed);
			return true;
		} catch (IOException e) {
			// Still in use: undo. The pending file stays and the swap is tried again when the game next closes.
			try {
				Files.move(target, pending);
			} catch (IOException e2) {
				Files.deleteIfExists(target);
			}
			RareDropTrackerClient.LOGGER.debug("Drop Tracker: the old jar is still in use, so the helper will swap it after the game closes");
			return false;
		}
	}

	/** "RareDropTracker-v1.6.0-MC26.2.jar.pending" -> "RareDropTracker-v1.6.0-MC26.2.jar". */
	public static Path targetFor(Path pending) {
		String name = pending.getFileName().toString();
		return pending.resolveSibling(name.substring(0, name.length() - ".pending".length()));
	}

	/** At game start: drops leftovers, and returns the version of an update still waiting to be installed (or null). */
	public static String cleanUpAtStart() {
		Path dir = modsDir();
		if (installedJar() == null || !Files.isDirectory(dir)) return null;
		String current = Changelog.current();
		String waiting = null;
		try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, PREFIX + "*.jar.{part,pending}")) {
			for (Path f : files) {
				String version = versionOf(f);
				if (version == null || UpdateChecker.compare(version, current) <= 0) {
					Files.deleteIfExists(f); // half-finished, or already installed
				} else {
					waiting = version;
				}
			}
		} catch (IOException e) {
			RareDropTrackerClient.LOGGER.warn("Drop Tracker: couldn't tidy the mods folder", e);
		}
		return waiting;
	}

	/** The newest waiting update in {@code dir}, or null. Public for the tests. */
	public static Path newestPending(Path dir) throws IOException {
		Path best = null;
		String bestVersion = null;
		try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, PREFIX + "*" + PENDING)) {
			for (Path f : files) {
				String version = versionOf(f);
				if (version == null) continue;
				if (bestVersion == null || UpdateChecker.compare(version, bestVersion) > 0) {
					best = f;
					bestVersion = version;
				}
			}
		}
		return best;
	}

	private static String versionOf(Path f) {
		Matcher m = PENDING_NAME.matcher(f.getFileName().toString());
		return m.matches() ? m.group(1) : null;
	}

	// ------------------------------------------------------------------ where we are

	static Path modsDir() {
		// Fabric's own setting for a different mods folder (some launchers use it); otherwise "mods" in the game folder.
		String custom = System.getProperty("fabric.modsFolder");
		Path dir = custom != null && !custom.isBlank() ? Path.of(custom) : FabricLoader.getInstance().getGameDir().resolve("mods");
		return dir.toAbsolutePath().normalize();
	}

	/** The jar this copy of the mod runs from, if it's a jar straight in the mods folder (not in a dev setup). */
	static Path installedJar() {
		try {
			ModOrigin origin = FabricLoader.getInstance().getModContainer(RareDropTrackerClient.MOD_ID)
					.map(m -> m.getOrigin()).orElse(null);
			if (origin == null || origin.getKind() != ModOrigin.Kind.PATH) return null;
			Path mods = modsDir();
			for (Path p : origin.getPaths()) {
				Path abs = p.toAbsolutePath().normalize();
				if (Files.isRegularFile(abs) && abs.getFileName().toString().endsWith(".jar") && mods.equals(abs.getParent())) return abs;
			}
		} catch (Exception e) {
			RareDropTrackerClient.LOGGER.debug("Drop Tracker: couldn't find the mod's jar", e);
		}
		return null;
	}

	/** "26.2", checked to be safe in a file name; null if it can't be read. */
	static String minecraftVersion() {
		String v = FabricLoader.getInstance().getModContainer("minecraft")
				.map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");
		return v.matches("[0-9A-Za-z.+-]{1,24}") ? v : null;
	}

	/** A failure with a message meant for the player. */
	public static final class UpdateException extends RuntimeException {
		UpdateException(String message) {
			super(message, null, false, false);
		}
	}
}
