package com.droptracker.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/**
 * Short codes for comparing progress with a friend, like "RDT1.Krogen.AbC…": your name, then one bit per catalogue
 * drop (found or not) and a check byte, in URL-safe Base64. The code holds everything, so no server is needed; it's
 * short enough to paste in chat or Discord. Your own added items aren't included.
 */
public final class CompareCode {
	private static final String PREFIX = "RDT1";
	private static final Pattern CODE = Pattern.compile("^" + PREFIX + "\\.([A-Za-z0-9_]{1,16})\\.([A-Za-z0-9_-]{2,400})$");

	/** A friend's code, read: their name and which drop keys they've found. */
	public record Decoded(String name, java.util.Set<String> found) {}

	private static List<String> ids;
	private static Map<String, Integer> index;

	private CompareCode() {}

	/** The drop keys in code order, from compare_ids.txt (which only ever grows at the end). */
	static synchronized List<String> ids() {
		if (ids != null) return ids;
		List<String> list = new ArrayList<>();
		try (InputStream in = CompareCode.class.getResourceAsStream("/assets/raredroptracker/compare_ids.txt")) {
			if (in != null) {
				BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
				String line;
				while ((line = reader.readLine()) != null) {
					line = line.strip();
					if (!line.isEmpty() && !line.startsWith("#")) list.add(DropData.normalize(line));
				}
			}
		} catch (IOException e) {
			RareDropTrackerClient.LOGGER.warn("Drop Tracker: couldn't read the compare list", e);
		}
		Map<String, Integer> idx = new HashMap<>();
		for (int i = 0; i < list.size(); i++) idx.putIfAbsent(list.get(i), i);
		ids = List.copyOf(list);
		index = idx;
		return ids;
	}

	/** Your code: {@code name} and the drops ticked in {@code entries}. */
	public static String encode(String name, List<DropData.Entry> entries) {
		List<String> order = ids();
		BitSet bits = new BitSet(order.size());
		for (DropData.Entry e : entries) {
			Integer i = index.get(e.key());
			if (i != null && e.checked) bits.set(i);
		}
		byte[] data = Arrays.copyOf(bits.toByteArray(), (order.size() + 7) / 8);
		String safeName = name == null || !name.matches("[A-Za-z0-9_]{1,16}") ? "Player" : name;
		byte[] withCheck = Arrays.copyOf(data, data.length + 1);
		withCheck[data.length] = check(safeName, data);
		return PREFIX + "." + safeName + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(withCheck);
	}

	/** Reads a friend's code, or returns null if it isn't a valid one (typo, cut off, or not a code at all). */
	public static Decoded decode(String text) {
		if (text == null) return null;
		Matcher m = CODE.matcher(text.strip());
		if (!m.matches()) return null;
		byte[] withCheck;
		try {
			withCheck = Base64.getUrlDecoder().decode(m.group(2));
		} catch (IllegalArgumentException e) {
			return null;
		}
		if (withCheck.length < 2) return null;
		byte[] data = Arrays.copyOf(withCheck, withCheck.length - 1);
		if (withCheck[withCheck.length - 1] != check(m.group(1), data)) return null;
		List<String> order = ids();
		BitSet bits = BitSet.valueOf(data);
		java.util.Set<String> found = new java.util.HashSet<>();
		// A code from a newer version may have more drops than we know; those are skipped.
		for (int i = bits.nextSetBit(0); i >= 0 && i < order.size(); i = bits.nextSetBit(i + 1)) found.add(order.get(i));
		return new Decoded(m.group(1), java.util.Set.copyOf(found));
	}

	/** True if a drop can be compared (it's in the catalogue, not one of your own items). */
	public static boolean comparable(DropData.Entry e) {
		ids();
		return index.containsKey(e.key());
	}

	private static byte check(String name, byte[] data) {
		CRC32 crc = new CRC32();
		crc.update(name.getBytes(StandardCharsets.UTF_8));
		crc.update(data);
		return (byte) crc.getValue();
	}
}
