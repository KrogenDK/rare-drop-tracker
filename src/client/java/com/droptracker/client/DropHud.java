package com.droptracker.client;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

/** Small always-on checklist. Its position and size are set with /droptracker hud. */
public class DropHud implements HudElement {
	static final int WIDTH = 160;
	static final int ROW_H = 12;

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, DeltaTracker delta) {
		try {
			Minecraft mc = Minecraft.getInstance();
			DropData data = DropData.get();
			if (!data.hudEnabled || mc.gui.hud.isHidden() || data.entries.isEmpty()) return;
			// Stay out of the way while a screen of ours is open.
			if (mc.gui.screen() instanceof DropTrackerScreen || mc.gui.screen() instanceof HudEditScreen) return;
			draw(g, mc.font, data);
		} catch (Exception e) {
			RareDropTrackerClient.LOGGER.warn("Drop Tracker: HUD draw failed", e);
		}
	}

	/** The items the HUD lists: the pinned ones (minus finished ones if that option is on). */
	static java.util.List<DropData.Entry> hudEntries(DropData data) {
		java.util.List<DropData.Entry> list = new java.util.ArrayList<>();
		for (DropData.Entry e : data.entries) {
			if (!e.pinned) continue;
			if (data.hideCheckedOnHud && e.checked) continue;
			list.add(e);
			if (list.size() >= data.hudRows) break;
		}
		return list;
	}

	/** Unscaled height of the HUD box. */
	static int height(DropData data) {
		int rows = hudEntries(data).size();
		if (rows == 0) rows = data.anyPinned() ? 1 : 2;
		return 28 + rows * ROW_H;
	}

	static void draw(GuiGraphicsExtractor g, Font font, DropData data) {
		int width = g.guiWidth();
		int screenH = g.guiHeight();
		float scale = data.hudScale;
		int height = height(data);
		// Keep it on screen even after a resize.
		int x = Math.clamp(data.hudX, 0, Math.max(0, width - (int) (WIDTH * scale)));
		int y = Math.clamp(data.hudY, 0, Math.max(0, screenH - (int) (height * scale)));

		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(scale, scale);
		drawAtOrigin(g, font, data, height);
		g.pose().popMatrix();
	}

	private static void drawAtOrigin(GuiGraphicsExtractor g, Font font, DropData data, int height) {
		int done = 0;
		int total = 0;
		for (DropData.Entry e : data.entries) {
			if (!e.pinned) continue;
			total++;
			if (e.checked) done++;
		}

		// Soft rounded card, no heavy border.
		int alpha = Math.round(255 * data.hudOpacity / 100f);
		boolean shadow = data.hudOpacity < 50;
		if (alpha > 0) {
			Ui.round(g, 0, 0, WIDTH, height, (alpha << 24) | 0x0F1020);
			Ui.roundOutline(g, 0, 0, WIDTH, height, ((alpha / 2) << 24) | 0x2B2E4F);
		}
		g.text(font, "Rare Drops", 7, 6, Ui.TEXT, shadow);
		String progress = done + " / " + total;
		g.text(font, progress, WIDTH - 7 - font.width(progress), 6, done == total && total > 0 ? Ui.GOOD : Ui.TEXT_MUTED, shadow);
		Ui.bar(g, 7, 17, WIDTH - 14, 2, done, total);

		long now = System.currentTimeMillis();
		int rowY = 24;
		java.util.List<DropData.Entry> rows = hudEntries(data);
		if (rows.isEmpty()) {
			if (data.anyPinned()) {
				g.text(font, "All pinned drops found!", 7, rowY + 1, Ui.GOOD, shadow);
			} else {
				g.text(font, "Press J and click ☆ on a", 7, rowY + 1, Ui.TEXT_MUTED, shadow);
				g.text(font, "drop to pin it here", 7, rowY + 1 + ROW_H, Ui.TEXT_MUTED, shadow);
			}
		}
		for (DropData.Entry e : rows) {
			if (e.flashUntil > now) {
				int flashAlpha = (int) (0x70 * ((e.flashUntil - now) / 3000f));
				Ui.round(g, 3, rowY - 1, WIDTH - 3, rowY + ROW_H - 1, (flashAlpha << 24) | 0xFFD36B);
			}
			DropTrackerScreen.drawCheckbox(g, 7, rowY + 1, 8, e.checked, e.rarity);

			ItemStack icon = e.iconStack();
			int textX = 20;
			if (icon != null) {
				g.pose().pushMatrix();
				g.pose().translate(19, rowY);
				g.pose().scale(0.625f, 0.625f);
				g.item(icon, 0, 0);
				if (!e.checked) DropTrackerScreen.fadeIcon(g, 0, 0, 16, Math.max(0x60, alpha * 0xA8 / 255));
				g.pose().popMatrix();
				textX = 31;
			}
			int color = e.checked ? RarityColors.argb(e.rarity) : Ui.TEXT;
			g.text(font, font.plainSubstrByWidth(e.name, WIDTH - textX - 6), textX, rowY + 2, color, shadow);
			rowY += ROW_H;
		}
	}
}
