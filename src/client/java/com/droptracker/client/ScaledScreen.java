package com.droptracker.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * A screen drawn at the "Menu size" from settings. Everything (including text boxes) is laid out in a
 * virtual space of {@code vw x vh} and scaled up or down when drawn; mouse positions are converted back,
 * so clicks land where they look like they should.
 */
abstract class ScaledScreen extends Screen {
	/** Virtual width and height that subclasses lay out in. */
	protected int vw, vh;
	protected float scale = 1f;

	protected ScaledScreen(Component title) {
		super(title);
	}

	/** The chosen size, shrunk if needed so the window still fits on small screens. */
	private float effectiveScale() {
		float wanted = DropData.get().menuScale;
		// The window needs about 340 x 270 to show every sidebar page; smaller screens shrink it to fit.
		float fit = Math.min(width / 340f, height / 270f);
		return Math.max(0.5f, Math.min(wanted, fit));
	}

	@Override
	protected final void init() {
		scale = effectiveScale();
		vw = Math.round(width / scale);
		vh = Math.round(height / scale);
		layout();
	}

	/** Like init(), but use vw/vh instead of width/height. */
	protected abstract void layout();

	/** Draw in virtual coordinates. Call drawWidgets() to draw the text boxes and buttons. */
	protected abstract void draw(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick);

	/** Re-run layout (e.g. after the menu size setting changed). */
	protected void relayout() {
		clearWidgets();
		init();
	}

	@Override
	public final void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		g.pose().pushMatrix();
		g.pose().scale(scale, scale);
		draw(g, Math.round(mouseX / scale), Math.round(mouseY / scale), partialTick);
		g.pose().popMatrix();
	}

	protected void drawWidgets(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
	}

	private MouseButtonEvent toVirtual(MouseButtonEvent e) {
		return new MouseButtonEvent(e.x() / scale, e.y() / scale, e.buttonInfo());
	}

	@Override
	public final boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		MouseButtonEvent v = toVirtual(event);
		if (super.mouseClicked(v, doubleClick)) return true;
		return clicked(v, doubleClick);
	}

	/** A click (in virtual coordinates) that no text box or button took. */
	protected boolean clicked(MouseButtonEvent event, boolean doubleClick) {
		return false;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		return super.mouseReleased(toVirtual(event));
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		return super.mouseDragged(toVirtual(event), dx / scale, dy / scale);
	}

	@Override
	public final boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		return scrolled(mouseX / scale, mouseY / scale, scrollY);
	}

	protected boolean scrolled(double mouseX, double mouseY, double scrollY) {
		return false;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
