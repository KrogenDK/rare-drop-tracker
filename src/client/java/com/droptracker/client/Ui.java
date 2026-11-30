package com.droptracker.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Shared colours and small drawing helpers, so every screen looks the same. */
final class Ui {
	private Ui() {}

	// Palette: deep navy background, soft violet accent, quiet greys for secondary text.
	static final int PANEL = 0xF20F1020;
	static final int SURFACE = 0xFF171933;
	static final int SURFACE_HOVER = 0xFF20233F;
	static int SURFACE_ACTIVE = 0xFF2A2752;
	static final int BORDER = 0xFF2B2E4F;
	static int ACCENT = 0xFF9B7BFF;
	static int ACCENT_SOFT = 0xFF6D58C9;
	static final int TEXT = 0xFFEDEBFA;
	static final int TEXT_MUTED = 0xFF8E8FB2;
	static final int TEXT_FAINT = 0xFF5C5E80;
	static final int GOOD = 0xFF7EE0A1;
	static final int PIN = 0xFFFFD36B;
	static final int TRACK = 0xFF262946;

	/** A colour theme: the accent, a darker accent for buttons, and a tinted background for selected rows. */
	record Theme(String name, int accent, int accentSoft, int surfaceActive) {}

	static final java.util.List<Theme> THEMES = java.util.List.of(
			new Theme("Violet", 0xFF9B7BFF, 0xFF6D58C9, 0xFF2A2752),
			new Theme("Ocean", 0xFF5AB8FF, 0xFF3B7FC4, 0xFF1F3352),
			new Theme("Emerald", 0xFF5FD99A, 0xFF3A9C6C, 0xFF1E3B33),
			new Theme("Crimson", 0xFFFF6B7A, 0xFFC2414F, 0xFF45222E),
			new Theme("Sunset", 0xFFFFA552, 0xFFC7742E, 0xFF46301F),
			new Theme("Rose", 0xFFFF8FD1, 0xFFC25E9C, 0xFF45253F),
			new Theme("Mono", 0xFFD0D0DC, 0xFF8A8AA0, 0xFF33344A));

	static void applyTheme(String name) {
		Theme t = THEMES.getFirst();
		for (Theme candidate : THEMES) if (candidate.name().equals(name)) t = candidate;
		ACCENT = t.accent();
		ACCENT_SOFT = t.accentSoft();
		SURFACE_ACTIVE = t.surfaceActive();
	}

	static Theme theme(String name) {
		for (Theme t : THEMES) if (t.name().equals(name)) return t;
		return THEMES.getFirst();
	}

	/** The window background with the chosen see-through level. */
	static int panel() {
		int alpha = Math.round(255 * DropData.get().panelOpacity / 100f);
		return (alpha << 24) | (PANEL & 0x00FFFFFF);
	}

	/** A filled rectangle with its four corner pixels cut off, which reads as slightly rounded. */
	static void round(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int color) {
		if (x1 - x0 < 3 || y1 - y0 < 3) {
			g.fill(x0, y0, x1, y1, color);
			return;
		}
		g.fill(x0 + 1, y0, x1 - 1, y1, color);
		g.fill(x0, y0 + 1, x0 + 1, y1 - 1, color);
		g.fill(x1 - 1, y0 + 1, x1, y1 - 1, color);
	}

	/** A rounded 1px outline. */
	static void roundOutline(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int color) {
		g.fill(x0 + 1, y0, x1 - 1, y0 + 1, color);
		g.fill(x0 + 1, y1 - 1, x1 - 1, y1, color);
		g.fill(x0, y0 + 1, x0 + 1, y1 - 1, color);
		g.fill(x1 - 1, y0 + 1, x1, y1 - 1, color);
	}

	/** 11x11 pixel-art gear: eight teeth around a ring with a hollow centre. */
	private static final String[] GEAR = {
			"....###....",
			".#..###..#.",
			"..#######..",
			"..##...##..",
			"###.....###",
			"###.....###",
			"###.....###",
			"..##...##..",
			"..#######..",
			".#..###..#.",
			"....###....",
	};

	static void gear(GuiGraphicsExtractor g, int x, int y, int color) {
		for (int row = 0; row < GEAR.length; row++) {
			String line = GEAR[row];
			int run = -1;
			for (int col = 0; col <= line.length(); col++) {
				boolean on = col < line.length() && line.charAt(col) == '#';
				if (on && run < 0) run = col;
				if (!on && run >= 0) {
					g.fill(x + run, y + row, x + col, y + row + 1, color);
					run = -1;
				}
			}
		}
	}

	/** A small solid arrow: pointing right when closed, down when open. (cx, cy) is its centre. */
	static void chevron(GuiGraphicsExtractor g, int cx, int cy, boolean open, int color) {
		if (open) {
			for (int i = 0; i < 4; i++) g.fill(cx - 3 + i, cy - 1 + i, cx + 4 - i, cy + i, color);
		} else {
			for (int i = 0; i < 4; i++) g.fill(cx - 1 + i, cy - 3 + i, cx + i, cy + 4 - i, color);
		}
	}

	/** A thin progress bar; the filled part is a soft violet gradient. */
	static void bar(GuiGraphicsExtractor g, int x, int y, int w, int h, int done, int total) {
		round(g, x, y, x + w, y + h, TRACK);
		if (total <= 0 || done <= 0) return;
		int filled = Math.max(h, w * done / total);
		int color = done >= total ? GOOD : ACCENT;
		round(g, x, y, x + filled, y + h, color);
	}
}
