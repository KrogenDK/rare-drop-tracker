package com.droptracker.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Drag the HUD anywhere and scroll to resize it, so it doesn't cover other mods' overlays. */
public class HudEditScreen extends Screen {
	private final Screen parent;
	private boolean dragging;
	private double grabX, grabY;

	public HudEditScreen(Screen parent) {
		super(Component.literal("Move Drop HUD"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
				.bounds(width / 2 - 102, height - 28, 100, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Reset position"), b -> {
			DropData data = DropData.get();
			data.hudX = 4;
			data.hudY = 4;
			data.hudScale = 1.0f;
			data.save();
		}).bounds(width / 2 + 2, height - 28, 100, 20).build());
	}

	private int[] box() {
		DropData data = DropData.get();
		float s = data.hudScale;
		int w = (int) (DropHud.WIDTH * s);
		int h = (int) (DropHud.height(data) * s);
		int x = Math.clamp(data.hudX, 0, Math.max(0, width - w));
		int y = Math.clamp(data.hudY, 0, Math.max(0, height - h));
		return new int[] {x, y, w, h};
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		DropData data = DropData.get();
		g.centeredText(font, "Drag the checklist to move it  •  Scroll to resize ("
				+ Math.round(data.hudScale * 100) + "%)", width / 2, height - 42, 0xFFFFFFFF);
		DropHud.draw(g, font, data);
		int[] b = box();
		boolean hover = mouseX >= b[0] && mouseX < b[0] + b[2] && mouseY >= b[1] && mouseY < b[1] + b[3];
		g.outline(b[0] - 1, b[1] - 1, b[2] + 2, b[3] + 2, dragging || hover ? 0xFFFFD700 : 0x80FFFFFF);
		super.extractRenderState(g, mouseX, mouseY, partialTick);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) return true;
		int[] b = box();
		if (event.x() >= b[0] && event.x() < b[0] + b[2] && event.y() >= b[1] && event.y() < b[1] + b[3]) {
			dragging = true;
			grabX = event.x() - b[0];
			grabY = event.y() - b[1];
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (!dragging) return super.mouseDragged(event, dx, dy);
		DropData data = DropData.get();
		int[] b = box();
		data.hudX = (int) Math.clamp(event.x() - grabX, 0, Math.max(0, width - b[2]));
		data.hudY = (int) Math.clamp(event.y() - grabY, 0, Math.max(0, height - b[3]));
		return true;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (dragging) {
			dragging = false;
			DropData.get().save();
			return true;
		}
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		DropData data = DropData.get();
		float next = data.hudScale + (scrollY > 0 ? 0.1f : scrollY < 0 ? -0.1f : 0);
		data.hudScale = Math.round(Math.clamp(next, 0.5f, 2.0f) * 10) / 10f;
		data.save();
		return true;
	}

	@Override
	public void onClose() {
		DropData.get().save();
		minecraft.gui.setScreen(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
