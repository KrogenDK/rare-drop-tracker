package com.droptracker.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * The tiny helper that finishes "Update now" after the game has closed. Windows keeps the game's jars locked until
 * the game has fully exited, so the swap can't happen from inside the game.
 *
 * <p>It's started as its own small Java program when the game closes, and uses plain Java only (no Minecraft or
 * Fabric classes), so it runs from a copy of this one class in the temp folder and never holds a jar open itself.
 * It waits for the game to exit, deletes the old jar, then renames "….jar.pending" to "….jar". If the old jar still
 * can't be deleted, nothing is changed, so the game never starts with two copies.</p>
 */
public final class UpdateSwapper {
	private UpdateSwapper() {}

	/** Arguments: game process id, old jar, pending file, new jar name. */
	public static void main(String[] args) {
		if (args.length != 4) return;
		long pid;
		try {
			pid = Long.parseLong(args[0]);
		} catch (NumberFormatException e) {
			return;
		}
		Path installed = Path.of(args[1]), pending = Path.of(args[2]), target = Path.of(args[3]);
		// Only ever touch the files this was started for: our own jar names, side by side in one folder.
		if (!looksRight(installed, pending, target)) return;
		Optional<ProcessHandle> game = ProcessHandle.of(pid);
		if (game.isPresent()) {
			try {
				game.get().onExit().get(java.util.concurrent.TimeUnit.MINUTES.toSeconds(2), java.util.concurrent.TimeUnit.SECONDS);
			} catch (Exception e) {
				return; // the game didn't close: try again next time instead
			}
		}
		System.out.println(swap(installed, pending, target, Duration.ofSeconds(30)) ? "updated" : "not updated");
	}

	static boolean looksRight(Path installed, Path pending, Path target) {
		Path dir = installed.getParent();
		return dir != null && dir.equals(pending.getParent()) && dir.equals(target.getParent())
				&& installed.getFileName().toString().endsWith(".jar")
				&& pending.getFileName().toString().startsWith("RareDropTracker-v")
				&& pending.getFileName().toString().endsWith(".jar.pending")
				&& target.getFileName().toString().equals(pending.getFileName().toString().replaceFirst("\\.pending$", ""));
	}

	/**
	 * Deletes {@code installed} (retrying until {@code wait} runs out, as Windows may take a moment to let go), then
	 * moves {@code pending} to {@code target}. Returns true if the new jar is in place. Public for the tests.
	 */
	public static boolean swap(Path installed, Path pending, Path target, Duration wait) {
		if (!Files.isRegularFile(pending) || Files.exists(target)) return false;
		// New jar in first, then the old one out: whatever fails, there's always a working copy of the mod.
		try {
			Files.move(pending, target);
		} catch (IOException e) {
			return false;
		}
		Instant until = Instant.now().plus(wait);
		while (true) {
			try {
				Files.deleteIfExists(installed);
				return true;
			} catch (IOException e) {
				if (Instant.now().isAfter(until) || !pause()) break;
			}
		}
		// Still locked: put the new jar back to waiting, so the game never starts with two copies.
		try {
			Files.move(target, pending);
		} catch (IOException e) {
			try {
				Files.deleteIfExists(target);
			} catch (IOException ignored) {
				// nothing more to try
			}
		}
		return false;
	}

	private static boolean pause() {
		try {
			Thread.sleep(500);
			return true;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}
}
