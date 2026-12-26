package com.guirec;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Themed button (drop-in for Button.builder(msg, onPress).bounds(x, y, w, h).build()):
 * glass body, hot-pink glow on hover, optional custom icon, PRIMARY = pink -> orange gradient.
 */
public class UiButton extends AbstractWidget {
    public interface OnPress { void onPress(UiButton b); }
    public enum Kind { NORMAL, PRIMARY, DANGER, GHOST, ON }

    private final OnPress press;
    private Ui.Icon icon;
    private Kind kind = Kind.NORMAL;
    private float hover;

    protected UiButton(int x, int y, int w, int h, Component msg, OnPress press) {
        super(x, y, w, h, msg);
        this.press = press;
    }

    public static Builder builder(Component msg, OnPress press) { return new Builder(msg, press); }

    public static final class Builder {
        private final Component msg; private final OnPress press;
        private int x, y, w = 120, h = 20; private Ui.Icon icon; private Kind kind = Kind.NORMAL; private Tooltip tip;
        Builder(Component msg, OnPress press) { this.msg = msg; this.press = press; }
        public Builder bounds(int x, int y, int w, int h) { this.x = x; this.y = y; this.w = w; this.h = h; return this; }
        public Builder pos(int x, int y) { this.x = x; this.y = y; return this; }
        public Builder width(int w) { this.w = w; return this; }
        public Builder size(int w, int h) { this.w = w; this.h = h; return this; }
        public Builder icon(Ui.Icon i) { this.icon = i; return this; }
        public Builder kind(Kind k) { this.kind = k; return this; }
        public Builder tooltip(Tooltip t) { this.tip = t; return this; }
        public UiButton build() {
            UiButton b = new UiButton(x, y, w, h, msg, press);
            b.icon = icon; b.kind = kind;
            if (tip != null) b.setTooltip(tip);
            return b;
        }
    }

    public UiButton icon(Ui.Icon i) { this.icon = i; return this; }
    public UiButton kind(Kind k) { this.kind = k; return this; }
    public Kind kind() { return kind; }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean hot = this.active && this.isHoveredOrFocused();
        hover = Ui.ease(hover, hot ? 1f : 0f);
        int accent = kind == Kind.DANGER ? Ui.RED : kind == Kind.ON ? Ui.GREEN : Ui.PINK;
        int r = h >= 18 ? 4 : 3;
        float a = this.active ? 1f : 0.45f;

        if (kind == Kind.GHOST) {
            if (hover > 0.02f) Ui.rrect(g, x, y, w, h, r, Ui.alpha(accent, 0.20f * hover));
        } else if (kind == Kind.PRIMARY) {
            if (hover > 0.02f) Ui.glow(g, x, y, w, h, r, Ui.ORANGE, 0.9f * hover);
            Ui.rrect(g, x, y, w, h, r, Ui.alpha(Ui.PINK, a));
            // vertical sheen + orange tail
            g.fillGradient(x + 1, y + 1, x + w - 1, y + h / 2, Ui.alpha(0x55FFFFFF, a), 0x00FFFFFF);
            Ui.hbar(g, x + 2, y + h - 3, w - 4, 2, Ui.alpha(Ui.PINK, 0f), Ui.alpha(Ui.ORANGE, a));
            Ui.rring(g, x, y, w, h, r, Ui.alpha(Ui.mix(Ui.ORANGE, Ui.WHITE, 0.4f * hover), a));
        } else {
            if (hover > 0.02f) Ui.glow(g, x, y, w, h, r, accent, 0.6f * hover);
            int base = kind == Kind.ON ? Ui.mix(0xF0143A2C, 0xF01C5A42, hover) : Ui.mix(0xF01A1230, 0xF02A1B52, hover);
            Ui.rrect(g, x, y, w, h, r, base);
            g.fillGradient(x + 1, y + 1, x + w - 1, y + 1 + Math.max(3, h / 3), Ui.alpha(0x30FFFFFF, a), 0x00FFFFFF);
            int stroke = kind == Kind.ON ? Ui.GREEN : Ui.mix(Ui.STROKE, accent, 0.25f + 0.75f * hover);
            Ui.rring(g, x, y, w, h, r, Ui.alpha(stroke, a));
        }

        // content: [icon] label, centred together
        String s = getMessage().getString();
        int isz = icon == null ? 0 : (h >= 18 ? 12 : 10);
        int gap = icon != null && !s.isEmpty() ? 4 : 0;
        int maxText = w - 8 - isz - gap;
        String label = s.isEmpty() ? "" : Ui.fit(s, Math.max(8, maxText));
        int cw = isz + gap + Ui.tw(label);
        int cx = x + (w - cw) / 2;
        int ty = y + (h - 8) / 2;
        int col = !this.active ? Ui.DIM : kind == Kind.GHOST ? Ui.mix(Ui.MUTED, Ui.WHITE, hover) : Ui.WHITE;
        if (icon != null) {
            Ui.icon(g, icon, cx, y + (h - isz) / 2, isz, col);
            cx += isz + gap;
        }
        if (!label.isEmpty()) {
            if (this.active) Ui.text(g, label, cx, ty, col); else Ui.textNoShadow(g, label, cx, ty, col);
        }
    }

    @Override
    public void onClick(MouseButtonEvent e, boolean dbl) { if (press != null) press.onPress(this); }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (!this.active || !this.visible || !this.isFocused()) return false;
        int k = e.key();
        if (k == 257 || k == 335 || k == 32) {            // enter, keypad enter, space
            playDownSound(net.minecraft.client.Minecraft.getInstance().getSoundManager());
            if (press != null) press.onPress(this);
            return true;
        }
        return false;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
}
