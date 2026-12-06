package com.droptracker.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * The checklist window. A sidebar of pages (All, Pinned, each category, your own items, recent drops)
 * on the left, and one calm list on the right. Settings live on their own page behind the ⚙.
 */
public class DropTrackerScreen extends ScaledScreen {
	private static final String ALL = "All";
	private static final String PINNED = "Pinned";
	private static final String RECENT = "Recent";
	static final String WHATS_NEW = "What's new";
	static final String COMPARE = "Compare";

	private static final int ROW_H = 20;
	private static final int GROUP_H = 20;
	/** Drops inside an open dropdown are shifted right by this much. */
	private static final int INDENT = 10;
	private static final int NAV_H = 17;
	private static final int SIDEBAR_W = 100;

	/** Sidebar pages; null is a small gap. */
	private static final List<String> NAV = buildNav();

	private final SimpleDateFormat dateFormat = new SimpleDateFormat("MMM d");

	private int left, top, panelW, panelH;
	private int sideX, sideY;
	private int contentX, contentY, contentW, contentH;
	private int listY, listH;
	private int scrollPx;
	private String page;
	private boolean hideFound;

	private final List<Row> rows = new ArrayList<>();
	/** What's new: versions whose notes are open. The newest starts open. */
	private final java.util.Set<String> openVersions = new java.util.HashSet<>();
	/** What's new: where each version's header was drawn, for clicks. */
	private final List<int[]> versionBoxes = new ArrayList<>();
	private final List<int[]> navBoxes = new ArrayList<>();

	private EditBox searchBox;
	private EditBox addBox;
	private EditBox compareBox;
	/** Compare: the friend's code that was read, or null. */
	private CompareCode.Decoded friend;
	private final List<CompareRow> compareRows = new ArrayList<>();
	private long copiedUntil;
	private String initialCompare = "";

	/** Opens with a friend's code already filled in (from /droptracker compare). */
	public DropTrackerScreen withCompareCode(String code) {
		initialCompare = code == null ? "" : code.strip();
		friend = CompareCode.decode(initialCompare);
		return this;
	}

	private record CompareRow(String header, DropData.Entry entry, int y) {}

	private record Row(String group, int done, int total, boolean open, DropData.Entry entry, boolean indented, int y, int h) {}

	private static List<String> buildNav() {
		List<String> nav = new ArrayList<>();
		nav.add(ALL);
		nav.add(PINNED);
		nav.add(null);
		nav.addAll(DropData.CATEGORIES);
		nav.add(null);
		nav.add(RECENT);
		nav.add(WHATS_NEW);
		nav.add(COMPARE);
		return nav;
	}

	/** Greys out an item you haven't found yet by laying the window colour over it. */
	static void fadeIcon(GuiGraphicsExtractor g, int x, int y, int size, int alpha) {
		if (alpha <= 0) return;
		// A new layer, so the shade lands on top of the item instead of under it.
		g.nextStratum();
		g.fill(x, y, x + size, y + size, (Math.min(alpha, 255) << 24) | (Ui.PANEL & 0xFFFFFF));
	}

	public DropTrackerScreen() {
		CatalogIcons.refresh();
		super(Component.literal("Rare Drop Tracker"));
		String last = DropData.get().lastTab;
		if ("★ Pinned".equals(last)) last = PINNED;
		page = NAV.contains(last) && last != null ? last : ALL;
		if (!Changelog.all().isEmpty()) openVersions.add(Changelog.all().getFirst().version());
		if (page.equals(WHATS_NEW)) Changelog.markSeen();
	}

	private static String label(String p) {
		return switch (p) {
			case PINNED -> "★ Pinned";
			case DropData.CUSTOM -> "Your items";
			case RECENT -> "Recent drops";
			case WHATS_NEW -> "What's new";
			default -> p;
		};
	}

	// ------------------------------------------------------------------ layout

	@Override
	protected void layout() {
		panelW = Math.min(440, vw - 20);
		panelH = Math.min(290, vh - 16);
		left = (vw - panelW) / 2;
		top = (vh - panelH) / 2;

		sideX = left + 8;
		sideY = top + 32;
		contentX = sideX + SIDEBAR_W + 8;
		contentY = top + 32;
		contentW = left + panelW - 10 - contentX;
		contentH = top + panelH - 8 - contentY;

		String oldSearch = searchBox == null ? "" : searchBox.getValue();
		searchBox = new EditBox(font, contentX + 7, contentY + 4, contentW - 90, 12, Component.literal("Search"));
		searchBox.setBordered(false);
		searchBox.setHint(Component.literal("Search drops…"));
		searchBox.setTextColor(Ui.TEXT);
		searchBox.setValue(oldSearch);
		searchBox.setResponder(s -> scrollPx = 0);
		addRenderableWidget(searchBox);

		String oldAdd = addBox == null ? "" : addBox.getValue();
		addBox = new EditBox(font, contentX + 7, contentY + contentH - 15, contentW - 110, 12, Component.literal("Add item"));
		addBox.setBordered(false);
		addBox.setHint(Component.literal("Item name or ID…"));
		addBox.setTextColor(Ui.TEXT);
		addBox.setMaxLength(64);
		addBox.setValue(oldAdd);
		addRenderableWidget(addBox);

		String oldCompare = compareBox == null ? initialCompare : compareBox.getValue();
		compareBox = new EditBox(font, contentX + 7, contentY + 29, contentW - 76, 12, Component.literal("Friend's code"));
		compareBox.setBordered(false);
		compareBox.setHint(Component.literal("Paste a friend's code…"));
		compareBox.setTextColor(Ui.TEXT);
		compareBox.setMaxLength(400);
		compareBox.setValue(oldCompare);
		compareBox.setResponder(s -> {
			friend = CompareCode.decode(s);
			scrollPx = 0;
		});
		addRenderableWidget(compareBox);

		layoutForPage();
	}

	private void layoutForPage() {
		boolean compare = page.equals(COMPARE);
		boolean list = !page.equals(RECENT) && !page.equals(WHATS_NEW) && !compare;
		boolean custom = page.equals(DropData.CUSTOM);
		searchBox.setVisible(list);
		addBox.setVisible(custom);
		compareBox.setVisible(compare);
		listY = contentY + (list ? 24 : compare ? 48 : 0);
		listH = contentY + contentH - listY - (custom ? 26 : 0);
	}

	private void setPage(String p) {
		page = p;
		if (p.equals(WHATS_NEW)) Changelog.markSeen();
		scrollPx = 0;
		DropData.get().lastTab = p;
		DropData.get().save();
		layoutForPage();
		click();
	}

	// ------------------------------------------------------------------ data

	private static boolean inPage(DropData.Entry e, String p) {
		return switch (p) {
			case ALL -> true;
			case PINNED -> e.pinned;
			default -> e.category.equals(p);
		};
	}

	private int[] progress(String p) {
		int done = 0, total = 0;
		for (DropData.Entry e : DropData.get().entries) {
			if (!inPage(e, p)) continue;
			total++;
			if (e.checked) done++;
		}
		return new int[] {done, total};
	}

	private String groupOf(DropData.Entry e) {
		if (page.equals(ALL)) return e.category.equals(DropData.CUSTOM) ? "Your items" : e.category;
		if (page.equals(PINNED)) return null;
		return e.source.isEmpty() ? null : e.source;
	}

	private void rebuildRows() {
		rows.clear();
		if (page.equals(RECENT) || page.equals(WHATS_NEW) || page.equals(COMPARE)) return;
		String query = DropData.normalize(searchBox.getValue());
		String lastGroup = "";
		int y = 0;
		List<DropData.Entry> entries = DropData.get().entries;
		for (DropData.Entry e : entries) {
			if (!inPage(e, page)) continue;
			if (hideFound && e.checked) continue;
			if (!query.isEmpty() && !e.searchText().contains(query)) continue;
			String group = groupOf(e);
			boolean open = group == null || !query.isEmpty() || isOpen(group);
			if (group != null && !group.equals(lastGroup)) {
				int[] c = groupCount(group);
				rows.add(new Row(group, c[0], c[1], open, null, false, y, GROUP_H));
				y += GROUP_H;
			}
			lastGroup = group == null ? "" : group;
			if (!open) continue;
			rows.add(new Row(null, 0, 0, false, e, group != null, y, ROW_H));
			y += ROW_H;
		}
	}

	private int[] groupCount(String group) {
		int done = 0, total = 0;
		for (DropData.Entry e : DropData.get().entries) {
			if (!inPage(e, page) || !group.equals(groupOf(e))) continue;
			total++;
			if (e.checked) done++;
		}
		return new int[] {done, total};
	}

	private boolean isOpen(String group) {
		return DropData.get().expanded.contains(page + "/" + group);
	}

	private void toggleGroup(String group) {
		String key = page + "/" + group;
		var expanded = DropData.get().expanded;
		if (!expanded.remove(key)) expanded.add(key);
		DropData.get().save();
	}

	private int contentHeight() {
		if (page.equals(RECENT)) return DropData.get().log.size() * 24 + 4;
		if (page.equals(WHATS_NEW)) return whatsNewHeight();
		if (page.equals(COMPARE)) return compareRows.isEmpty() ? 0 : compareRows.getLast().y() + ROW_H + 4;
		if (rows.isEmpty()) return 0;
		Row last = rows.getLast();
		return last.y + last.h + 4;
	}

	// ------------------------------------------------------------------ drawing

	@Override
	protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		rebuildRows();

		Ui.round(g, left, top, left + panelW, top + panelH, Ui.panel());
		Ui.roundOutline(g, left, top, left + panelW, top + panelH, Ui.BORDER);

		drawHeader(g, mouseX, mouseY);
		drawSidebar(g, mouseX, mouseY);
		if (page.equals(RECENT)) {
			drawRecent(g);
		} else if (page.equals(WHATS_NEW)) {
			drawWhatsNew(g, mouseX, mouseY);
		} else if (page.equals(COMPARE)) {
			drawCompare(g, mouseX, mouseY);
		} else {
			drawSearch(g, mouseX, mouseY);
			drawList(g, mouseX, mouseY);
			if (page.equals(DropData.CUSTOM)) drawAddBar(g, mouseX, mouseY);
		}

		drawWidgets(g, mouseX, mouseY, partialTick);
	}

	private void drawHeader(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		g.text(font, "Rare Drop Tracker", left + 12, top + 10, Ui.TEXT, false);
		boolean onSb = SkyblockItems.onSkyblock(minecraft);
		DropData data = DropData.get();
		String status = onSb ? "● Skyblock" : data.onlySkyblock ? "○ paused" : "○ off Skyblock";
		if (data.splitProfiles && !data.profile.isEmpty()) status += " · " + data.profile;
		g.text(font, status, left + 18 + font.width("Rare Drop Tracker"), top + 10, onSb ? Ui.GOOD : Ui.TEXT_FAINT, false);

		// settings button, top right: a pixel gear in a rounded square that lights up on hover
		int[] gb = gearBox();
		boolean gearHover = mouseX >= gb[0] && mouseX < gb[2] && mouseY >= gb[1] && mouseY < gb[3];
		Ui.round(g, gb[0], gb[1], gb[2], gb[3], gearHover ? Ui.ACCENT_SOFT : Ui.SURFACE);
		Ui.gear(g, gb[0] + 3, gb[1] + 3, gearHover ? 0xFFFFFFFF : Ui.TEXT_MUTED);

		int[] all = progress(ALL);
		String overall = gearHover ? "Settings" : all[0] + " / " + all[1] + " found";
		g.text(font, overall, gb[0] - 8 - font.width(overall), top + 10, gearHover ? Ui.TEXT : Ui.TEXT_MUTED, false);

		g.horizontalLine(left + 8, left + panelW - 9, top + 25, Ui.BORDER);
	}

	private int[] gearBox() {
		int x1 = left + panelW - 8;
		return new int[] {x1 - 17, top + 5, x1, top + 22};
	}

	private void drawSidebar(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		navBoxes.clear();
		int y = sideY;
		for (String p : NAV) {
			if (p == null) {
				y += 5;
				continue;
			}
			boolean active = p.equals(page);
			boolean hover = mouseX >= sideX && mouseX < sideX + SIDEBAR_W && mouseY >= y && mouseY < y + NAV_H - 1;
			if (active) {
				Ui.round(g, sideX, y, sideX + SIDEBAR_W, y + NAV_H - 1, Ui.SURFACE_ACTIVE);
				g.fill(sideX, y + 3, sideX + 2, y + NAV_H - 4, Ui.ACCENT);
			} else if (hover) {
				Ui.round(g, sideX, y, sideX + SIDEBAR_W, y + NAV_H - 1, Ui.SURFACE_HOVER);
			}
			int color = active ? Ui.TEXT : hover ? Ui.TEXT : Ui.TEXT_MUTED;
			if (p.equals(PINNED)) color = active || hover ? Ui.PIN : 0xFFC9A95A;
			g.text(font, label(p), sideX + 7, y + 3, color, false);

			if (p.equals(WHATS_NEW)) {
				boolean updateOut = UpdateChecker.available() != null;
				if (updateOut || Changelog.unseen()) {
					// A small pill so news gets noticed: green when a newer version is out, accent after updating.
					String badge = "NEW";
					int bw = font.width(badge) + 6;
					int bx = sideX + SIDEBAR_W - 4 - bw;
					Ui.round(g, bx, y + 2, bx + bw, y + 13, updateOut ? 0xFF3FA65A : Ui.ACCENT);
					g.text(font, badge, bx + 3, y + 4, 0xFFFFFFFF, false);
				}
			} else if (!p.equals(RECENT) && !p.equals(COMPARE)) {
				int[] pr = progress(p);
				String count = pr[0] + "/" + pr[1];
				g.text(font, count, sideX + SIDEBAR_W - 5 - font.width(count), y + 3, pr[1] > 0 && pr[0] == pr[1] ? Ui.GOOD : Ui.TEXT_FAINT, false);
				if (pr[1] > 0) Ui.bar(g, sideX + 7, y + 13, SIDEBAR_W - 12, 2, pr[0], pr[1]);
			}
			navBoxes.add(new int[] {y, y + NAV_H - 1, NAV.indexOf(p)});
			y += NAV_H;
		}
	}

	private void drawSearch(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		Ui.round(g, contentX, contentY, contentX + contentW - 78, contentY + 18, Ui.SURFACE);
		if (searchBox.isFocused()) Ui.roundOutline(g, contentX, contentY, contentX + contentW - 78, contentY + 18, Ui.ACCENT_SOFT);

		int x0 = contentX + contentW - 72, x1 = contentX + contentW;
		boolean hover = mouseX >= x0 && mouseX < x1 && mouseY >= contentY && mouseY < contentY + 18;
		Ui.round(g, x0, contentY, x1, contentY + 18, hideFound ? Ui.SURFACE_ACTIVE : hover ? Ui.SURFACE_HOVER : Ui.SURFACE);
		String t = hideFound ? "Hiding found" : "Hide found";
		g.text(font, t, x0 + (x1 - x0 - font.width(t)) / 2, contentY + 5, hideFound ? Ui.TEXT : Ui.TEXT_MUTED, false);
	}

	private void drawList(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		long now = System.currentTimeMillis();
		scrollPx = Math.clamp(scrollPx, 0, Math.max(0, contentHeight() - listH));
		boolean custom = page.equals(DropData.CUSTOM);

		g.enableScissor(contentX, listY, contentX + contentW, listY + listH);
		for (Row row : rows) {
			int y = listY + row.y - scrollPx;
			if (y + row.h < listY || y > listY + listH) continue;

			if (row.group != null) {
				boolean hoverH = mouseX >= contentX && mouseX < contentX + contentW && mouseY >= y + 1 && mouseY < y + row.h - 1
						&& mouseY >= listY && mouseY < listY + listH;
				boolean complete = row.total > 0 && row.done == row.total;
				Ui.round(g, contentX, y + 1, contentX + contentW, y + row.h - 1, hoverH ? Ui.SURFACE_HOVER : Ui.SURFACE);
				Ui.chevron(g, contentX + 8, y + row.h / 2, row.open, row.open || hoverH ? Ui.ACCENT : Ui.TEXT_MUTED);
				String count = row.done + " / " + row.total;
				int cw = font.width(count);
				int countX = contentX + contentW - 8 - cw;
				g.text(font, count, countX, y + 6, complete ? Ui.GOOD : Ui.TEXT_MUTED, false);
				int barW = 36;
				Ui.bar(g, countX - 8 - barW, y + 9, barW, 2, row.done, row.total);
				String title = font.plainSubstrByWidth(row.group, countX - 16 - barW - (contentX + 17));
				g.text(font, title, contentX + 17, y + 6, complete ? Ui.GOOD : Ui.TEXT, false);
				continue;
			}

			DropData.Entry e = row.entry;
			int ox = contentX + (row.indented ? INDENT : 0);
			boolean hover = mouseX >= contentX && mouseX < contentX + contentW && mouseY >= y && mouseY < y + ROW_H
					&& mouseY >= listY && mouseY < listY + listH;
			if (e.flashUntil > now) {
				int alpha = (int) (0x70 * ((e.flashUntil - now) / 3000f));
				Ui.round(g, ox, y, contentX + contentW, y + ROW_H - 1, (alpha << 24) | 0xFFD36B);
			} else if (hover) {
				Ui.round(g, ox, y, contentX + contentW, y + ROW_H - 1, Ui.SURFACE_HOVER);
			}

			if (row.indented) g.fill(contentX + 4, y, contentX + 5, y + ROW_H, Ui.BORDER);
			drawCheckbox(g, ox + 6, y + 5, 10, e.checked, e.rarity);
			ItemStack icon = e.iconStack();
			if (icon != null) {
				g.item(icon, ox + 22, y + 2);
				if (!e.checked) fadeIcon(g, ox + 22, y + 2, 16, 0xA8);
			} else {
				Ui.round(g, ox + 25, y + 5, ox + 35, y + 15, Ui.SURFACE);
			}

			// right side: star, then (for your own items) remove, then the detail text
			int starX = contentX + contentW - 14;
			boolean overStar = hover && mouseX >= starX - 3;
			if (e.pinned) {
				g.text(font, "★", starX, y + 6, Ui.PIN, false);
			} else if (hover) {
				g.text(font, "☆", starX, y + 6, overStar ? Ui.PIN : Ui.TEXT_FAINT, false);
			}
			int rightEdge = starX - 8;
			if (custom && hover) {
				boolean overX = mouseX >= starX - 16 && mouseX < starX - 3;
				g.text(font, "✕", starX - 13, y + 6, overX ? 0xFFFF6B6B : Ui.TEXT_FAINT, false);
				rightEdge = starX - 20;
			}

			String right;
			int rightColor;
			if (e.checked) {
				String when = e.obtainedAt > 0 ? dateFormat.format(new Date(e.obtainedAt)) : "found";
				right = (e.count > 1 ? "×" + e.count + " · " : "") + when;
				rightColor = Ui.GOOD;
			} else {
				boolean rates = DropData.get().showRates;
				right = !rates ? (page.equals(PINNED) ? e.source : "") : page.equals(PINNED) || page.equals(ALL) && hover ? e.detail() : e.rate;
				rightColor = Ui.TEXT_FAINT;
			}

			int textX = ox + 42;
			int avail = rightEdge - textX;
			int nameW = font.width(e.name);
			if (!e.checked && nameW + 10 + font.width(right) > avail) right = DropData.get().showRates ? e.rate : "";
			int room = avail - nameW - 10;
			if (font.width(right) > room) right = room >= 24 ? font.plainSubstrByWidth(right, room) : "";
			int rightW = font.width(right);

			int nameColor = e.checked ? RarityColors.argb(e.rarity) : Ui.TEXT;
			String name = font.plainSubstrByWidth(e.name, avail - (rightW > 0 ? rightW + 10 : 0));
			g.text(font, name, textX, y + 6, nameColor, false);
			if (!right.isEmpty()) g.text(font, right, rightEdge - rightW, y + 6, rightColor, false);
		}
		if (rows.isEmpty()) {
			String[] msg = emptyMessage();
			int cy = listY + listH / 2 - 10;
			g.centeredText(font, msg[0], contentX + contentW / 2, cy, Ui.TEXT_MUTED);
			g.centeredText(font, msg[1], contentX + contentW / 2, cy + 12, Ui.TEXT_FAINT);
		}
		g.disableScissor();
		drawScrollbar(g, contentX + contentW + 3, listY, listH);
	}

	private String[] emptyMessage() {
		if (!searchBox.getValue().isBlank()) return new String[] {"Nothing matches your search", "Try a shorter word"};
		if (hideFound) return new String[] {"Everything here is found!", "Click \"Hiding found\" to see them"};
		return switch (page) {
			case PINNED -> new String[] {"Nothing pinned yet", "Hover a drop and click ☆ to show it on your HUD"};
			case DropData.CUSTOM -> new String[] {"No items of your own yet", "Type a name below, or hold one and click + Held"};
			default -> new String[] {"Nothing here", ""};
		};
	}

	private void drawAddBar(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		int y = contentY + contentH - 19;
		int boxX1 = contentX + contentW - 98;
		Ui.round(g, contentX, y, boxX1, y + 18, Ui.SURFACE);
		if (addBox.isFocused()) Ui.roundOutline(g, contentX, y, boxX1, y + 18, Ui.ACCENT_SOFT);
		chip(g, mouseX, mouseY, boxX1 + 4, y, 44, "+ Add");
		chip(g, mouseX, mouseY, boxX1 + 52, y, 46, "+ Held");
	}

	private void chip(GuiGraphicsExtractor g, int mouseX, int mouseY, int x, int y, int w, String text) {
		boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + 18;
		Ui.round(g, x, y, x + w, y + 18, hover ? Ui.ACCENT_SOFT : Ui.SURFACE_ACTIVE);
		g.text(font, text, x + (w - font.width(text)) / 2, y + 5, Ui.TEXT, false);
	}

	private void drawRecent(GuiGraphicsExtractor g) {
		List<DropData.LogLine> log = DropData.get().log;
		scrollPx = Math.clamp(scrollPx, 0, Math.max(0, contentHeight() - listH));
		if (log.isEmpty()) {
			g.centeredText(font, "No drops yet", contentX + contentW / 2, listY + listH / 2 - 10, Ui.TEXT_MUTED);
			g.centeredText(font, "They'll show up here as they happen", contentX + contentW / 2, listY + listH / 2 + 2, Ui.TEXT_FAINT);
			return;
		}
		long now = System.currentTimeMillis();
		g.enableScissor(contentX, listY, contentX + contentW, listY + listH);
		int y = listY + 2 - scrollPx;
		for (DropData.LogLine line : log) {
			if (y > listY + listH) break;
			if (y + 22 >= listY) {
				Ui.round(g, contentX, y, contentX + contentW, y + 21, Ui.SURFACE);
				g.fill(contentX, y + 3, contentX + 2, y + 18, RarityColors.argb(line.rarity));
				String head = line.rarity.equals("SACK") ? "Into sacks" : line.rarity + " DROP";
				g.text(font, head, contentX + 8, y + 3, RarityColors.argb(line.rarity), false);
				g.text(font, font.plainSubstrByWidth(line.item, contentW - 60), contentX + 8, y + 12, Ui.TEXT, false);
				String ago = ago(now - line.time);
				g.text(font, ago, contentX + contentW - 6 - font.width(ago), y + 7, Ui.TEXT_FAINT, false);
			}
			y += 24;
		}
		g.disableScissor();
		drawScrollbar(g, contentX + contentW + 3, listY, listH);
	}

	// ------------------------------------------------------------------ compare

	private String cachedCode;
	private String cachedCodeKey;
	private CompareCode.Decoded rowsFriend;
	private String rowsKey;

	/** Changes whenever what you've found may have changed: a tick, an untick or a profile switch. */
	private static String progressKey() {
		DropData data = DropData.get();
		int ticked = 0;
		for (DropData.Entry e : data.entries) if (e.checked) ticked = 31 * ticked + e.key().hashCode();
		return data.profile + "|" + ticked + "|" + data.entries.size();
	}

	/** Your compare code; rebuilt only when your progress changes. */
	private String myCode() {
		String key = progressKey();
		if (cachedCode == null || !key.equals(cachedCodeKey)) {
			cachedCode = CompareCode.encode(minecraft.getUser().getName(), DropData.get().entries);
			cachedCodeKey = key;
		}
		return cachedCode;
	}

	/** Lists what the friend has that you don't, and what you have that they don't (only when something changed). */
	private void rebuildCompareRows() {
		String key = progressKey();
		if (friend == rowsFriend && key.equals(rowsKey)) return;
		rowsFriend = friend;
		rowsKey = key;
		compareRows.clear();
		if (friend == null) return;
		List<DropData.Entry> theyHave = new ArrayList<>(), youHave = new ArrayList<>();
		for (DropData.Entry e : DropData.get().entries) {
			if (!CompareCode.comparable(e)) continue;
			boolean them = friend.found().contains(e.key());
			if (them && !e.checked) theyHave.add(e);
			if (e.checked && !them) youHave.add(e);
		}
		int y = 22;
		compareRows.add(new CompareRow(friend.name() + " has, you don't (" + theyHave.size() + ")", null, y));
		y += ROW_H;
		for (DropData.Entry e : theyHave) {
			compareRows.add(new CompareRow(null, e, y));
			y += ROW_H;
		}
		y += 4;
		compareRows.add(new CompareRow("You have, " + friend.name() + " doesn't (" + youHave.size() + ")", null, y));
		y += ROW_H;
		for (DropData.Entry e : youHave) {
			compareRows.add(new CompareRow(null, e, y));
			y += ROW_H;
		}
	}

	private int[] copyChip() {
		return new int[] {contentX + contentW - 60, contentY, contentX + contentW, contentY + 18};
	}

	private void drawCompare(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		// Your code, with Copy.
		int[] cc = copyChip();
		Ui.round(g, contentX, contentY, cc[0] - 4, contentY + 18, Ui.SURFACE);
		String label = "Your code: ";
		g.text(font, label, contentX + 7, contentY + 5, Ui.TEXT_MUTED, false);
		String code = font.plainSubstrByWidth(myCode(), cc[0] - 4 - (contentX + 7 + font.width(label)) - 6);
		g.text(font, code, contentX + 7 + font.width(label), contentY + 5, Ui.TEXT_FAINT, false);
		boolean copied = System.currentTimeMillis() < copiedUntil;
		chip(g, mouseX, mouseY, cc[0], cc[1], cc[2] - cc[0], copied ? "Copied!" : "Copy");

		// The friend's code.
		int by = contentY + 24;
		Ui.round(g, contentX, by, contentX + contentW, by + 18, Ui.SURFACE);
		if (compareBox.isFocused()) Ui.roundOutline(g, contentX, by, contentX + contentW, by + 18, Ui.ACCENT_SOFT);
		boolean typed = !compareBox.getValue().isBlank();
		if (typed) {
			String state = friend != null ? "✔ " + friend.name() : "✕ not a code";
			g.text(font, state, contentX + contentW - 6 - font.width(state), by + 5, friend != null ? Ui.GOOD : 0xFFE0605A, false);
		}

		rebuildCompareRows();
		scrollPx = Math.clamp(scrollPx, 0, Math.max(0, contentHeight() - listH));
		if (friend == null) {
			int cy = listY + listH / 2 - 16;
			g.centeredText(font, typed ? "That code doesn't look right" : "Compare with a friend", contentX + contentW / 2, cy, Ui.TEXT_MUTED);
			g.centeredText(font, "Copy your code and send it to them;", contentX + contentW / 2, cy + 14, Ui.TEXT_FAINT);
			g.centeredText(font, "paste theirs in the box above.", contentX + contentW / 2, cy + 26, Ui.TEXT_FAINT);
			return;
		}
		g.enableScissor(contentX, listY, contentX + contentW, listY + listH);
		int mine = 0, theirs = friend.found().size();
		for (DropData.Entry e : DropData.get().entries) if (e.checked && CompareCode.comparable(e)) mine++;
		int y0 = listY - scrollPx;
		g.text(font, "You: " + mine + " found", contentX + 4, y0 + 5, Ui.TEXT, false);
		String them = friend.name() + ": " + theirs + " found";
		g.text(font, them, contentX + contentW - 4 - font.width(them), y0 + 5, Ui.TEXT, false);
		for (CompareRow row : compareRows) {
			int y = listY + row.y() - scrollPx;
			if (y + ROW_H < listY || y > listY + listH) continue;
			if (row.header() != null) {
				Ui.round(g, contentX, y + 1, contentX + contentW, y + ROW_H - 1, Ui.SURFACE);
				g.text(font, row.header(), contentX + 8, y + 6, Ui.TEXT, false);
				continue;
			}
			DropData.Entry e = row.entry();
			ItemStack icon = e.iconStack();
			if (icon != null) g.item(icon, contentX + 8, y + 2);
			int avail = contentW - 40;
			String detail = e.detail();
			int dw = Math.min(font.width(detail), avail / 2);
			g.text(font, font.plainSubstrByWidth(e.name, avail - dw - 8), contentX + 30, y + 6, Ui.TEXT, false);
			if (!detail.isEmpty()) {
				String d = font.plainSubstrByWidth(detail, dw);
				g.text(font, d, contentX + contentW - 6 - font.width(d), y + 6, Ui.TEXT_FAINT, false);
			}
		}
		g.disableScissor();
		drawScrollbar(g, contentX + contentW + 3, listY, listH);
	}

	// ------------------------------------------------------------------ what's new

	private static final int VERSION_H = 22;
	private static final int POINT_LINE_H = 11;

	/** Splits a point into lines that fit the page. */
	private List<String> wrap(String text, int width) {
		List<String> lines = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" ")) {
			String next = line.isEmpty() ? word : line + " " + word;
			if (!line.isEmpty() && font.width(next) > width) {
				lines.add(line.toString());
				line = new StringBuilder(word);
			} else {
				line = new StringBuilder(next);
			}
		}
		if (!line.isEmpty()) lines.add(line.toString());
		return lines;
	}

	private int pointWidth() {
		return contentW - 26;
	}

	private int updateCardHeight(UpdateChecker.Release release) {
		if (release == null) return 0;
		int h = 26;
		String status = updateStatus(release);
		if (status != null) h += wrap(status, pointWidth()).size() * POINT_LINE_H + 5;
		for (String point : release.points()) h += wrap(point, pointWidth()).size() * POINT_LINE_H + 3;
		return h + 6;
	}

	/** Where the Download button was drawn, for clicks; null when there's none. */
	private int[] downloadBox;
	/** Where the Update now button was drawn, for clicks; null when there's none. */
	private int[] updateBox;

	/** A line about "Update now" under the card's title, or null. */
	private static String updateStatus(UpdateChecker.Release release) {
		if (AutoUpdater.isReady(release)) return "Downloaded. It installs when you close the game.";
		if (!AutoUpdater.canUpdate(release)) return null;
		return switch (AutoUpdater.state()) {
			case DOWNLOADING -> "Downloading...";
			case FAILED -> "Couldn't update: " + AutoUpdater.failure() + ".";
			default -> null;
		};
	}

	private int whatsNewHeight() {
		int h = 2 + updateCardHeight(UpdateChecker.available());
		for (Changelog.Version v : Changelog.all()) {
			h += VERSION_H + 2;
			if (openVersions.contains(v.version())) {
				for (String point : v.points()) h += wrap(point, pointWidth()).size() * POINT_LINE_H + 3;
				h += 6;
			}
		}
		return h + 4;
	}

	private void drawWhatsNew(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		versionBoxes.clear();
		List<Changelog.Version> all = Changelog.all();
		scrollPx = Math.clamp(scrollPx, 0, Math.max(0, contentHeight() - listH));
		if (all.isEmpty()) {
			g.centeredText(font, "No notes found", contentX + contentW / 2, listY + listH / 2 - 4, Ui.TEXT_MUTED);
			return;
		}
		String current = Changelog.current();
		g.enableScissor(contentX, listY, contentX + contentW, listY + listH);
		int y = listY + 2 - scrollPx;
		y = drawUpdateCard(g, mouseX, mouseY, y);
		for (int i = 0; i < all.size(); i++) {
			Changelog.Version v = all.get(i);
			boolean open = openVersions.contains(v.version());
			boolean hover = mouseX >= contentX && mouseX < contentX + contentW && mouseY >= y && mouseY < y + VERSION_H
					&& mouseY >= listY && mouseY < listY + listH;
			Ui.round(g, contentX, y, contentX + contentW, y + VERSION_H, hover ? Ui.SURFACE_HOVER : Ui.SURFACE);
			Ui.chevron(g, contentX + 8, y + VERSION_H / 2, open, Ui.ACCENT);
			g.text(font, "Version " + v.version(), contentX + 17, y + 7, Ui.TEXT, false);
			int tagX = contentX + 23 + font.width("Version " + v.version());
			if (v.version().equals(current)) {
				String tag = "You have this";
				Ui.round(g, tagX, y + 5, tagX + font.width(tag) + 6, y + 16, Ui.ACCENT_SOFT);
				g.text(font, tag, tagX + 3, y + 7, Ui.TEXT, false);
			}
			g.text(font, v.date(), contentX + contentW - 7 - font.width(v.date()), y + 7, Ui.TEXT_FAINT, false);
			versionBoxes.add(new int[] {Math.max(y, listY), Math.min(y + VERSION_H, listY + listH), i});
			y += VERSION_H + 2;

			if (open) {
				y += 3;
				for (String point : v.points()) {
					List<String> lines = wrap(point, pointWidth());
					Ui.round(g, contentX + 12, y + 3, contentX + 15, y + 6, Ui.ACCENT);
					for (String line : lines) {
						g.text(font, line, contentX + 20, y, Ui.TEXT_MUTED, false);
						y += POINT_LINE_H;
					}
					y += 3;
				}
				y += 3;
			}
		}
		g.disableScissor();
		drawScrollbar(g, contentX + contentW + 3, listY, listH);
	}

	/** "Version 1.4.0 is available  [Download]" with its notes, when GitHub has a newer version. */
	private int drawUpdateCard(GuiGraphicsExtractor g, int mouseX, int mouseY, int y) {
		downloadBox = null;
		updateBox = null;
		UpdateChecker.Release release = UpdateChecker.available();
		if (release == null) return y;
		int h = updateCardHeight(release) - 6;
		int green = 0xFF3FA65A;
		Ui.round(g, contentX, y, contentX + contentW, y + h, Ui.SURFACE);
		Ui.roundOutline(g, contentX, y, contentX + contentW, y + h, green);
		g.text(font, "Version " + release.version() + " is available", contentX + 9, y + 8, Ui.TEXT, false);

		// "Update now" (when it can work) is the main button; Download opens the release page instead.
		boolean canUpdate = AutoUpdater.canUpdate(release) && !AutoUpdater.isReady(release)
				&& AutoUpdater.state() != AutoUpdater.State.DOWNLOADING;
		int bx1 = contentX + contentW - 5;
		if (canUpdate) {
			int[] box = cardButton(g, mouseX, mouseY, "Update now", bx1, y, true);
			updateBox = box;
			bx1 = box[0] - 4;
		}
		downloadBox = cardButton(g, mouseX, mouseY, "Download", bx1, y, !canUpdate);

		int py = y + 26;
		String status = updateStatus(release);
		if (status != null) {
			int colour = AutoUpdater.state() == AutoUpdater.State.FAILED && !AutoUpdater.isReady(release) ? 0xFFE0605A : green;
			for (String line : wrap(status, pointWidth())) {
				g.text(font, line, contentX + 9, py, colour, false);
				py += POINT_LINE_H;
			}
			py += 5;
		}
		for (String point : release.points()) {
			Ui.round(g, contentX + 12, py + 3, contentX + 15, py + 6, green);
			for (String line : wrap(point, pointWidth())) {
				g.text(font, line, contentX + 20, py, Ui.TEXT_MUTED, false);
				py += POINT_LINE_H;
			}
			py += 3;
		}
		return y + h + 6;
	}

	/** A button on the update card, right-aligned at {@code x1}; green if {@code main}. Returns its click box. */
	private int[] cardButton(GuiGraphicsExtractor g, int mouseX, int mouseY, String label, int x1, int y, boolean main) {
		int x0 = x1 - font.width(label) - 14;
		boolean hover = mouseX >= x0 && mouseX < x1 && mouseY >= y + 4 && mouseY < y + 20 && mouseY >= listY && mouseY < listY + listH;
		int fill = main ? (hover ? 0xFF4FC06C : 0xFF3FA65A) : (hover ? Ui.SURFACE_HOVER : Ui.ACCENT_SOFT);
		Ui.round(g, x0, y + 4, x1, y + 20, fill);
		g.text(font, label, x0 + 7, y + 8, main ? 0xFFFFFFFF : Ui.TEXT, false);
		return new int[] {x0, Math.max(y + 4, listY), x1, Math.min(y + 20, listY + listH)};
	}

	private static String ago(long ms) {
		long s = ms / 1000;
		if (s < 60) return "just now";
		if (s < 3600) return (s / 60) + "m ago";
		if (s < 86400) return (s / 3600) + "h ago";
		return (s / 86400) + "d ago";
	}

	private void drawScrollbar(GuiGraphicsExtractor g, int x, int y, int h) {
		int content = contentHeight();
		if (content <= h) return;
		int thumbH = Math.max(14, h * h / content);
		int thumbY = y + (h - thumbH) * scrollPx / Math.max(1, content - h);
		Ui.round(g, x, thumbY, x + 3, thumbY + thumbH, Ui.ACCENT_SOFT);
	}

	/** A soft rounded checkbox; filled with the drop's rarity colour and a tick when found. Shared with the HUD. */
	static void drawCheckbox(GuiGraphicsExtractor g, int x, int y, int size, boolean checked, String rarity) {
		if (!checked) {
			Ui.round(g, x, y, x + size, y + size, 0xFF101226);
			Ui.roundOutline(g, x, y, x + size, y + size, Ui.TEXT_FAINT);
			return;
		}
		Ui.round(g, x, y, x + size, y + size, RarityColors.argb(rarity));
		int s = size;
		int c = 0xFF101226;
		for (int i = 0; i < s / 3; i++) {
			g.fill(x + 2 + i, y + s / 2 + i - 1, x + 3 + i, y + s / 2 + i, c);
		}
		int bx = x + 2 + s / 3, by = y + s / 2 + s / 3 - 2;
		for (int i = 0; i < s / 2; i++) {
			g.fill(bx + i, by - i, bx + i + 1, by - i + 1, c);
		}
	}

	// ------------------------------------------------------------------ input

	@Override
	protected boolean clicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() != 0) return false;
		double mx = event.x(), my = event.y();

		// settings
		int[] gb = gearBox();
		if (mx >= gb[0] && mx < gb[2] && my >= gb[1] && my < gb[3]) {
			click();
			minecraft.gui.setScreen(new SettingsScreen(this));
			return true;
		}
		// sidebar
		if (mx >= sideX && mx < sideX + SIDEBAR_W) {
			for (int[] box : navBoxes) {
				if (my >= box[0] && my < box[1]) {
					setPage(NAV.get(box[2]));
					return true;
				}
			}
		}
		if (page.equals(RECENT)) return false;
		if (page.equals(COMPARE)) {
			int[] cc = copyChip();
			if (mx >= cc[0] && mx < cc[2] && my >= cc[1] && my < cc[3]) {
				minecraft.keyboardHandler.setClipboard(myCode());
				copiedUntil = System.currentTimeMillis() + 2000;
				click();
				return true;
			}
			return false;
		}
		if (page.equals(WHATS_NEW)) {
			UpdateChecker.Release release = UpdateChecker.available();
			if (release != null && updateBox != null
					&& mx >= updateBox[0] && mx < updateBox[2] && my >= updateBox[1] && my < updateBox[3]) {
				click();
				AutoUpdater.start(release);
				return true;
			}
			if (release != null && downloadBox != null
					&& mx >= downloadBox[0] && mx < downloadBox[2] && my >= downloadBox[1] && my < downloadBox[3]) {
				click();
				net.minecraft.client.gui.screens.ConfirmLinkScreen.confirmLinkNow(this, java.net.URI.create(release.url()));
				return true;
			}
			for (int[] box : versionBoxes) {
				if (my >= box[0] && my < box[1] && mx >= contentX && mx < contentX + contentW) {
					String v = Changelog.all().get(box[2]).version();
					if (!openVersions.remove(v)) openVersions.add(v);
					click();
					return true;
				}
			}
			return false;
		}

		// hide found
		if (mx >= contentX + contentW - 72 && mx < contentX + contentW && my >= contentY && my < contentY + 18) {
			hideFound = !hideFound;
			scrollPx = 0;
			click();
			return true;
		}
		// add bar (your items page)
		if (page.equals(DropData.CUSTOM)) {
			int y = contentY + contentH - 19;
			int boxX1 = contentX + contentW - 98;
			if (my >= y && my < y + 18) {
				if (mx >= boxX1 + 4 && mx < boxX1 + 48) {
					addFromBox();
					return true;
				}
				if (mx >= boxX1 + 52 && mx < boxX1 + 98) {
					Component result = DropDetector.addHeldItem(minecraft);
					if (minecraft.player != null) minecraft.player.sendSystemMessage(result);
					click();
					return true;
				}
			}
		}
		// list
		if (mx < contentX || mx >= contentX + contentW || my < listY || my >= listY + listH) return false;
		int contentPos = (int) my - listY + scrollPx;
		for (Row row : rows) {
			if (contentPos < row.y || contentPos >= row.y + row.h) continue;
			if (row.entry == null) {
				toggleGroup(row.group);
				click();
				return true;
			}
			DropData.Entry e = row.entry;
			DropData data = DropData.get();
			int starX = contentX + contentW - 14;
			if (mx >= starX - 3) {
				e.pinned = !e.pinned;
			} else if (page.equals(DropData.CUSTOM) && mx >= starX - 16) {
				data.remove(e);
			} else {
				if (e.checked) data.backupBeforeChange("untick");
				e.checked = !e.checked;
				if (e.checked) {
					e.obtainedAt = System.currentTimeMillis();
					if (e.count == 0) e.count = 1;
					e.flashUntil = System.currentTimeMillis() + 1500;
				} else {
					e.obtainedAt = 0;
					e.count = 0;
					e.rarity = "";
				}
			}
			data.save();
			click();
			return true;
		}
		return false;
	}

	private void addFromBox() {
		String value = addBox.getValue();
		if (value.isBlank()) return;
		boolean added = DropData.get().add(value);
		addBox.setValue("");
		click();
		if (minecraft.player != null) {
			minecraft.player.sendSystemMessage(Component.literal(added
					? "Added " + value.trim() + " to your items (pinned)"
					: value.trim() + " is already on the list, so it's pinned now"));
		}
	}

	private void click() {
		minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
	}

	@Override
	protected boolean scrolled(double mouseX, double mouseY, double scrollY) {
		int dir = scrollY > 0 ? -1 : scrollY < 0 ? 1 : 0;
		scrollPx += dir * ROW_H * 2;
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (addBox.isVisible() && addBox.isFocused() && event.isConfirmation()) {
			addFromBox();
			return true;
		}
		return super.keyPressed(event);
	}

}
