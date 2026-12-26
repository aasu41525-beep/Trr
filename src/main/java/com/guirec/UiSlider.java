package com.guirec;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

/** Themed slider (same behaviour as the vanilla one: drag / click / arrow keys). Subclass like AbstractSliderButton. */
public abstract class UiSlider extends AbstractSliderButton {
    private float hover;

    protected UiSlider(int x, int y, int w, int h, Component msg, double value) { super(x, y, w, h, msg, value); }

    @Override
    public void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean hot = this.active && this.isHoveredOrFocused();
        hover = Ui.ease(hover, hot ? 1f : 0f);
        float a = this.active ? 1f : 0.45f;
        if (hover > 0.02f) Ui.glow(g, x, y, w, h, 4, Ui.PINK, 0.5f * hover);
        Ui.rrect(g, x, y, w, h, 4, 0xF0150E27);
        Ui.rring(g, x, y, w, h, 4, Ui.alpha(Ui.mix(Ui.STROKE, Ui.PINK, 0.3f + 0.7f * hover), a));
        int fillW = (int) Math.round((w - 4) * this.value);
        if (fillW > 1) {
            Ui.rrect(g, x + 2, y + 2, fillW, h - 4, 3, Ui.alpha(Ui.PINK, 0.30f * a));
            Ui.hbar(g, x + 2, y + h - 4, fillW, 2, Ui.alpha(Ui.PINK, a), Ui.alpha(Ui.ORANGE, a));
        }
        int kx = x + 2 + (int) Math.round((w - 8) * this.value);
        Ui.rrect(g, kx, y + 1, 4, h - 2, 2, Ui.alpha(Ui.mix(Ui.WHITE, Ui.ORANGE, 0.25f * hover), a));
        String s = Ui.fit(getMessage().getString(), w - 8);
        Ui.text(g, s, x + (w - Ui.tw(s)) / 2, y + (h - 8) / 2, this.active ? Ui.WHITE : Ui.DIM);
    }
}
