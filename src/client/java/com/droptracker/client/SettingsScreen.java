package com.droptracker.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The ⚙ page, in four sections: Tracking, Look, HUD and Progress. Switches flip on click; value rows
 * (theme, sizes, see-through) step forward on left click and back on right click.
 */
public class SettingsScreen extends ScaledScreen {
	private final Screen parent;
	private int left, top, panelW, panelH;
	private int listY, listH;
	private int scrollPx;
	private long resetArmedUntil;
	private String flash = "";
	private long flashUntil;

	private static final int ROW_H = 28;
	private static final int SECTION_H = 18;

	/** One row in the settings list. */
	private sealed interface Item permits Section, Toggle, Choice, Action {}

	private record Section(String title) implements Item {}

	private record Toggle(String title, String hint, Predicate<DropData> get, Consumer<DropData> flip) implements Item {}

	/** A value you step through; step(+1/-1). */
	private record Choice(String title, String hint, Supplier<String> value, IntConsumer step, boolean swatch) implements Item {}

	private record Action(String title, String hint, Runnable run, BooleanSupplier visible, boolean danger) implements Item {}

	private final List<Item> items = new ArrayList<>();
	/** Rows actually shown (actions can be hidden), with their y offset. */
	private final List<int[]> rowY = new ArrayList<>();

	public SettingsScreen(Screen parent) {
		super(Component.literal("Rare Drop Tracker settings"));
		this.parent = parent;
		buildItems();
	}

	private static <T> T step(List<T> values, T current, int dir) {
		int i = Math.max(0, values.indexOf(current));
		return values.get(Math.floorMod(i + dir, values.size()));
	}

	private void buildItems() {
		items.add(new Section("Tracking"));
		items.add(new Toggle("Count pickups", "Tick off drops you pick up", d -> d.scanInventory, d -> d.scanInventory = !d.scanInventory));
		items.add(new Toggle("Only on Skyblock", "Ignore drops outside Skyblock", d -> d.onlySkyblock, d -> d.onlySkyblock = !d.onlySkyblock));
		items.add(new Toggle("Celebrate drops", "Sound and pop-up when one is found", d -> d.celebrate, d -> d.celebrate = !d.celebrate));
		items.add(new Toggle("Tick what you own", "From your chests, bags and pets", d -> d.importOwned, d -> d.importOwned = !d.importOwned));
		items.add(new Toggle("One list per profile", "A separate list for each profile", d -> d.splitProfiles, d -> d.splitProfiles = !d.splitProfiles));

		items.add(new Section("Look"));
		items.add(new Choice("Colour theme", "Accent colour everywhere",
				() -> DropData.get().theme,
				dir -> {
					List<String> names = Ui.THEMES.stream().map(Ui.Theme::name).toList();
					DropData.get().theme = step(names, DropData.get().theme, dir);
					Ui.applyTheme(DropData.get().theme);
				}, true));
		items.add(new Choice("Menu size", "How big this window is",
				() -> Math.round(DropData.get().menuScale * 100) + "%",
				dir -> {
					List<Float> sizes = List.of(0.75f, 0.85f, 1.0f, 1.15f, 1.3f, 1.5f);
					DropData.get().menuScale = step(sizes, DropData.get().menuScale, dir);
					relayout();
				}, false));
		items.add(new Choice("Window see-through", "How solid the background is",
				() -> DropData.get().panelOpacity + "%",
				dir -> DropData.get().panelOpacity = step(List.of(60, 70, 80, 90, 95, 100), DropData.get().panelOpacity, dir), false));
		items.add(new Toggle("Show drop chances", "The % next to drops you don't have", d -> d.showRates, d -> d.showRates = !d.showRates));

		items.add(new Section("HUD"));
		items.add(new Toggle("Show HUD", "Your pinned drops, on screen", d -> d.hudEnabled, d -> d.hudEnabled = !d.hudEnabled));
		items.add(new Toggle("Only missing", "Hide pinned drops you have found", d -> d.hideCheckedOnHud, d -> d.hideCheckedOnHud = !d.hideCheckedOnHud));
		items.add(new Choice("HUD size", "Also: scroll in Move & resize",
				() -> Math.round(DropData.get().hudScale * 100) + "%",
				dir -> DropData.get().hudScale = step(List.of(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f), DropData.get().hudScale, dir), false));
		items.add(new Choice("HUD see-through", "How solid the HUD background is",
				() -> DropData.get().hudOpacity + "%",
				dir -> DropData.get().hudOpacity = step(List.of(0, 25, 50, 65, 80, 100), DropData.get().hudOpacity, dir), false));
		items.add(new Choice("HUD rows", "Most pinned drops it lists",
				() -> String.valueOf(DropData.get().hudRows),
				dir -> DropData.get().hudRows = step(List.of(3, 5, 8, 10, 15, 20), DropData.get().hudRows, dir), false));
		items.add(new Action("Move & resize HUD", "Drag it anywhere on screen",
				() -> minecraft.gui.setScreen(new HudEditScreen(this)), () -> true, false));

		items.add(new Section("Updates"));
		items.add(new Toggle("Check for updates", "Ask GitHub once per game start", d -> d.checkUpdates, d -> d.checkUpdates = !d.checkUpdates));
		items.add(new Action("Open the mod's page", "Downloads and notes on GitHub",
				() -> net.minecraft.client.gui.screens.ConfirmLinkScreen.confirmLinkNow(this, java.net.URI.create(UpdateChecker.REPO_PAGE)),
				() -> true, false));

		items.add(new Section("Progress"));
		items.add(new Action("Open backups folder", "Saved automatically, one copy per day",
				() -> net.minecraft.util.Util.getPlatform().openPath(DropData.backupDir()), () -> true, false));
		items.add(new Action("Undo last reset", "Bring back what you had before",
				() -> setFlash(DropData.undoReset() ? "Progress restored" : "Nothing to restore"), DropData::canUndoReset, false));
		items.add(new Action("Reset all progress", "Untick everything (can be undone)",
				() -> {
					long now = System.currentTimeMillis();
					if (resetArmedUntil > now) {
						DropData.get().resetAll();
						resetArmedUntil = 0;
						setFlash("Progress reset. Undo is above.");
					} else {
						resetArmedUntil = now + 3000;
					}
				}, () -> true, true));
	}

	private void setFlash(String text) {
		flash = text;
		flashUntil = System.currentTimeMillis() + 3000;
	}

	@Override
	protected void layout() {
		panelW = Math.min(300, vw - 20);
		panelH = Math.min(330, vh - 16);
		left = (vw - panelW) / 2;
		top = (vh - panelH) / 2;
		listY = top + 30;
		listH = top + panelH - 8 - listY;
	}

	private void computeRows() {
		rowY.clear();
		int y = 0;
		for (int i = 0; i < items.size(); i++) {
			Item it = items.get(i);
			if (it instanceof Action a && !a.visible().getAsBoolean()) continue;
			int h = it instanceof Section ? SECTION_H : ROW_H;
			rowY.add(new int[] {i, y, h});
			y += h;
		}
	}

	private int contentHeight() {
		if (rowY.isEmpty()) return 0;
		int[] last = rowY.getLast();
		return last[1] + last[2] + 4;
	}

	@Override
	protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		computeRows();
		scrollPx = Math.clamp(scrollPx, 0, Math.max(0, contentHeight() - listH));
		DropData data = DropData.get();

		Ui.round(g, left, top, left + panelW, top + panelH, Ui.panel());
		Ui.roundOutline(g, left, top, left + panelW, top + panelH, Ui.BORDER);
		g.text(font, "Settings", left + 12, top + 10, Ui.TEXT, false);
		if (flashUntil > System.currentTimeMillis()) {
			g.text(font, flash, left + 18 + font.width("Settings"), top + 10, Ui.GOOD, false);
		}
		boolean backHover = mouseX >= left + panelW - 48 && mouseX < left + panelW - 8 && mouseY >= top + 6 && mouseY < top + 22;
		if (backHover) Ui.round(g, left + panelW - 48, top + 6, left + panelW - 8, top + 22, Ui.SURFACE_HOVER);
		g.text(font, "← Back", left + panelW - 44, top + 10, backHover ? Ui.TEXT : Ui.TEXT_MUTED, false);
		g.horizontalLine(left + 8, left + panelW - 9, top + 25, Ui.BORDER);

		int x0 = left + 8, x1 = left + panelW - 10;
		g.enableScissor(x0, listY, x1 + 6, listY + listH);
		for (int[] r : rowY) {
			Item it = items.get(r[0]);
			int y = listY + r[1] - scrollPx;
			if (y + r[2] < listY || y > listY + listH) continue;
			boolean hover = mouseX >= x0 && mouseX < x1 && mouseY >= y && mouseY < y + r[2] - 2
					&& mouseY >= listY && mouseY < listY + listH;

			switch (it) {
				case Section s -> {
					g.text(font, s.title().toUpperCase(java.util.Locale.ROOT), x0 + 4, y + 7, Ui.ACCENT, false);
					g.horizontalLine(x0 + 10 + font.width(s.title().toUpperCase(java.util.Locale.ROOT)), x1, y + 11, Ui.BORDER);
				}
				case Toggle t -> {
					if (hover) Ui.round(g, x0, y, x1, y + ROW_H - 2, Ui.SURFACE_HOVER);
					title(g, t.title(), t.hint(), x0, y);
					drawSwitch(g, x1 - 28, y + 8, t.get().test(data));
				}
				case Choice c -> {
					if (hover) Ui.round(g, x0, y, x1, y + ROW_H - 2, Ui.SURFACE_HOVER);
					title(g, c.title(), c.hint(), x0, y);
					String v = c.value().get();
					int vw = font.width(v);
					int px1 = x1 - 6, px0 = px1 - vw - 26 - (c.swatch() ? 12 : 0);
					Ui.round(g, px0, y + 5, px1, y + 21, hover ? Ui.SURFACE_ACTIVE : Ui.SURFACE);
					Ui.chevron(g, px0 + 6, y + 13, false, Ui.TEXT_FAINT);
					int tx = px0 + 12;
					if (c.swatch()) {
						Ui.round(g, tx, y + 9, tx + 8, y + 17, Ui.theme(v).accent());
						tx += 12;
					}
					g.text(font, v, tx, y + 9, Ui.TEXT, false);
				}
				case Action a -> {
					boolean armed = a.danger() && resetArmedUntil > System.currentTimeMillis();
					if (hover || armed) Ui.round(g, x0, y, x1, y + ROW_H - 2, armed ? 0xFF5A2330 : Ui.SURFACE_HOVER);
					title(g, armed ? "Click again to reset" : a.title(), a.hint(), x0, y);
					int color = a.danger() ? 0xFFFF7B8A : Ui.ACCENT;
					g.text(font, "›", x1 - 12, y + 9, hover ? color : Ui.TEXT_FAINT, false);
				}
			}
		}
		g.disableScissor();

		int content = contentHeight();
		if (content > listH) {
			int thumbH = Math.max(14, listH * listH / content);
			int thumbY = listY + (listH - thumbH) * scrollPx / Math.max(1, content - listH);
			Ui.round(g, x1 + 3, thumbY, x1 + 6, thumbY + thumbH, Ui.ACCENT_SOFT);
		}
		drawWidgets(g, mouseX, mouseY, partialTick);
	}

	private void title(GuiGraphicsExtractor g, String title, String hint, int x0, int y) {
		g.text(font, title, x0 + 6, y + 4, Ui.TEXT, false);
		g.text(font, font.plainSubstrByWidth(hint, panelW - 110), x0 + 6, y + 15, Ui.TEXT_FAINT, false);
	}

	private void drawSwitch(GuiGraphicsExtractor g, int x, int y, boolean on) {
		Ui.round(g, x, y, x + 22, y + 10, on ? Ui.ACCENT : Ui.TRACK);
		int kx = on ? x + 13 : x + 1;
		Ui.round(g, kx, y + 1, kx + 8, y + 9, on ? 0xFFFFFFFF : Ui.TEXT_FAINT);
	}

	@Override
	public void tick() {
		if (resetArmedUntil != 0 && resetArmedUntil < System.currentTimeMillis()) resetArmedUntil = 0;
	}

	@Override
	protected boolean clicked(MouseButtonEvent event, boolean doubleClick) {
		double mx = event.x(), my = event.y();
		int button = event.button();
		if (button != 0 && button != 1) return false;

		if (button == 0 && mx >= left + panelW - 48 && mx < left + panelW - 8 && my >= top + 6 && my < top + 22) {
			click();
			onClose();
			return true;
		}
		int x0 = left + 8, x1 = left + panelW - 10;
		if (mx < x0 || mx >= x1 || my < listY || my >= listY + listH) return false;
		computeRows();
		for (int[] r : rowY) {
			int y = listY + r[1] - scrollPx;
			if (my < y || my >= y + r[2] - 2) continue;
			Item it = items.get(r[0]);
			DropData data = DropData.get();
			switch (it) {
				case Section s -> {
					return true;
				}
				case Toggle t -> t.flip().accept(data);
				case Choice c -> c.step().accept(button == 1 ? -1 : 1);
				case Action a -> {
					if (button != 0) return true;
					a.run().run();
				}
			}
			data.save();
			click();
			return true;
		}
		return false;
	}

	@Override
	protected boolean scrolled(double mouseX, double mouseY, double scrollY) {
		scrollPx += scrollY > 0 ? -ROW_H : scrollY < 0 ? ROW_H : 0;
		return true;
	}

	private void click() {
		minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}
}
