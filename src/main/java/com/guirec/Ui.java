package com.guirec;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

/**
 * v1.1.0 UI toolkit: one look for every menu of the mod ("night-city" theme: deep violet glass, hot-pink -> orange accent,
 * custom anti-aliased icons, rounded cards, soft glow, animated synth-grid backdrop).
 * Everything is drawn with plain fills + blits, so it works on every GUI scale / on phones.
 */
public final class Ui {
    private Ui() {}

    // ---- palette (ARGB) ----
    public static final int BG0 = 0xFF06040D, BG1 = 0xFF120924, BG2 = 0xFF2B0F3F;
    public static final int GLASS = 0xE5130C22, GLASS_HI = 0xEE1E1436, CARD = 0xF0160F29, CARD_HI = 0xF0221646;
    public static final int STROKE = 0xFF34264F, STROKE_HI = 0xFF6C4FA3;
    public static final int PINK = 0xFFFF2E7E, ORANGE = 0xFFFFA23A, CYAN = 0xFF35E0FF, GREEN = 0xFF3DFF9A, RED = 0xFFFF4D5E, GOLD = 0xFFFFD25A;
    public static final int WHITE = 0xFFFFFFFF, TEXT = 0xFFF2ECFF, MUTED = 0xFFA595C7, DIM = 0xFF6F6190;

    /** Custom icons (assets/guirec/textures/gui/icon/<px>/<name>.png, white glyphs, tinted when drawn). Several pixel sizes exist
     *  because the GUI samples textures "nearest": the icon is drawn from the size closest to its real size on screen = always crisp. */
    public enum Icon {
        PLAY, PENCIL, EXPORT, PERSON, CAPE, FOLDER, REFRESH, REC, STOP, CURSOR, MERGE, CUBE, GRID, BACK, CHECK, CLOCK, FILM,
        GEAR, PLUS, STAR, TRASH, MOUNTAIN, SLIDERS, ARROWS;
        private final Identifier[] ids = new Identifier[VARIANTS.length];
        Identifier id(int variant) {
            if (ids[variant] == null) ids[variant] = Identifier.parse("guirec:textures/gui/icon/" + VARIANTS[variant] + "/" + name().toLowerCase(java.util.Locale.ROOT) + ".png");
            return ids[variant];
        }
    }
    private static final int[] VARIANTS = {16, 24, 32, 48, 64, 96, 128};

    private static final long T0 = System.nanoTime();
    /** seconds since the game started this class (animations) */
    public static float time() { return (System.nanoTime() - T0) / 1.0e9f; }

    private static Font font() { return Minecraft.getInstance().font; }

    // ---- colour helpers ----
    public static int alpha(int c, float a) { int al = Math.max(0, Math.min(255, Math.round(((c >>> 24) & 255) * a))); return (al << 24) | (c & 0xFFFFFF); }
    public static int mix(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int aa = (int) (((a >>> 24) & 255) + (((b >>> 24) & 255) - ((a >>> 24) & 255)) * t);
        int ar = (int) (((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * t);
        int ag = (int) (((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * t);
        int ab = (int) ((a & 255) + ((b & 255) - (a & 255)) * t);
        return (aa << 24) | (ar << 16) | (ag << 8) | ab;
    }
    public static float ease(float cur, float target) { float d = target - cur; return Math.abs(d) < 0.003f ? target : cur + d * 0.28f; }
    public static boolean in(int mx, int my, int x, int y, int w, int h) { return mx >= x && my >= y && mx < x + w && my < y + h; }

    // ---- rounded rectangles (row-by-row fills, radius 1..6) ----
    private static final int[][] INS = new int[16][];
    private static int[] ins(int r) {
        r = Math.max(0, Math.min(15, r));
        if (INS[r] == null) {
            int[] a = new int[r];
            for (int i = 0; i < r; i++) {
                double dy = r - i - 0.5;
                a[i] = r - (int) Math.round(Math.sqrt(Math.max(0, (double) r * r - dy * dy)));
            }
            INS[r] = a;
        }
        return INS[r];
    }

    public static void rrect(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int c) {
        if (w <= 0 || h <= 0) return;
        r = Math.min(15, Math.min(r, Math.min(w, h) / 2));
        if (r <= 0) { g.fill(x, y, x + w, y + h, c); return; }
        int[] in = ins(r);
        for (int i = 0; i < r; i++) {
            g.fill(x + in[i], y + i, x + w - in[i], y + i + 1, c);
            g.fill(x + in[i], y + h - 1 - i, x + w - in[i], y + h - i, c);
        }
        g.fill(x, y + r, x + w, y + h - r, c);
    }

    /** 1 px rounded outline (does not touch the inside, so translucent colours stay clean). */
    public static void rring(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int c) {
        if (w <= 2 || h <= 2) return;
        r = Math.min(15, Math.min(r, Math.min(w, h) / 2));
        if (r <= 1) { g.outline(x, y, w, h, c); return; }
        int[] o = ins(r);
        g.fill(x + o[0], y, x + w - o[0], y + 1, c);
        g.fill(x + o[0], y + h - 1, x + w - o[0], y + h, c);
        for (int i = 1; i < r; i++) {                       // each row is a short piece that meets the row above it
            int l0 = x + o[i], l1 = x + Math.max(o[i] + 1, o[i - 1]);
            int r0 = x + w - (l1 - x), r1 = x + w - (l0 - x);
            g.fill(l0, y + i, l1, y + i + 1, c);
            g.fill(r0, y + i, r1, y + i + 1, c);
            g.fill(l0, y + h - 1 - i, l1, y + h - i, c);
            g.fill(r0, y + h - 1 - i, r1, y + h - i, c);
        }
        g.fill(x, y + r, x + 1, y + h - r, c);
        g.fill(x + w - 1, y + r, x + w, y + h - r, c);
    }

    /** soft glow: a few translucent rings around a rounded rect. */
    public static void glow(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int color, float strength) {
        for (int i = 1; i <= 4; i++) {
            float a = strength * (0.5f / (i * 1.35f));
            rring(g, x - i, y - i, w + 2 * i, h + 2 * i, r + i, alpha(color, a));
        }
    }

    /** horizontal gradient bar (pink -> orange by default) */
    public static void hbar(GuiGraphicsExtractor g, int x, int y, int w, int h, int left, int right) {
        int step = w > 160 ? 3 : 2;
        for (int i = 0; i < w; i += step) g.fill(x + i, y, x + Math.min(w, i + step), y + h, mix(left, right, (float) i / Math.max(1, w - 1)));
    }

    // ---- text ----
    public static int tw(String s) { return font().width(s); }
    public static String fit(String s, int maxW) {
        Font f = font();
        if (f.width(s) <= maxW) return s;
        return f.plainSubstrByWidth(s, Math.max(0, maxW - f.width("..."))) + "...";
    }
    public static void text(GuiGraphicsExtractor g, String s, int x, int y, int color) { g.text(font(), s, x, y, color, true); }
    public static void textNoShadow(GuiGraphicsExtractor g, String s, int x, int y, int color) { g.text(font(), s, x, y, color, false); }
    public static void center(GuiGraphicsExtractor g, String s, int cx, int y, int color) { g.text(font(), s, cx - font().width(s) / 2, y, color, true); }
    public static void right(GuiGraphicsExtractor g, String s, int rx, int y, int color) { g.text(font(), s, rx - font().width(s), y, color, true); }
    /** scaled text (1.5 = headline). x,y = top-left. */
    public static void big(GuiGraphicsExtractor g, String s, int x, int y, int color, float scale) {
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(scale, scale);
        g.text(font(), s, 0, 0, color, true);
        g.pose().popMatrix();
    }
    public static int bigW(String s, float scale) { return Math.round(font().width(s) * scale); }

    // ---- icons ----
    public static void icon(GuiGraphicsExtractor g, Icon ic, int x, int y, int size, int color) {
        if (size <= 0) return;
        int scale = 2;
        try { scale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale()); } catch (Throwable ignored) {}
        double dev = (double) size * scale;
        int best = 0; double bd = 1e9;
        for (int i = 0; i < VARIANTS.length; i++) {
            double d = Math.abs(Math.log(VARIANTS[i] / dev));
            if (d < bd) { bd = d; best = i; }
        }
        int v = VARIANTS[best];
        g.blit(RenderPipelines.GUI_TEXTURED, ic.id(best), x, y, 0f, 0f, size, size, v, v, v, v, color);
    }

    /** the LMC REC camera logo (assets/guirec/textures/gui/logo/<px>.png), crisp variant picked like the icons */
    public static void logo(GuiGraphicsExtractor g, int x, int y, int size, int color) {
        int scale = 2;
        try { scale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale()); } catch (Throwable ignored) {}
        int[] vs = {64, 128, 256};
        int v = 256; double bd = 1e9;
        for (int c : vs) { double d = Math.abs(Math.log(c / ((double) size * scale))); if (d < bd) { bd = d; v = c; } }
        g.blit(RenderPipelines.GUI_TEXTURED, Identifier.parse("guirec:textures/gui/logo/" + v + ".png"), x, y, 0f, 0f, size, size, v, v, v, v, color);
    }

    // ---- backdrop: deep gradient + sunset haze + synth grid + drifting sparks ----
    public static void backdrop(GuiGraphicsExtractor g, int w, int h) {
        float t = time();
        g.fillGradient(0, 0, w, h, BG0, BG1);
        g.fillGradient(0, h / 2, w, h, 0x00FF2E7E, 0x4DFF2E7E);
        g.fillGradient(0, h - h / 5, w, h, 0x00FFA23A, 0x33FFA23A);
        // perspective-ish grid floor: lines get further apart towards the bottom, and slide down slowly
        int top = h * 58 / 100;
        for (int i = 0; i < 9; i++) {
            float p = ((i + (t * 0.12f) % 1f) / 9f);
            int y = top + Math.round((h - top) * p * p);
            g.fill(0, y, w, y + 1, alpha(PINK, 0.05f + 0.20f * p));
        }
        for (int i = -8; i <= 8; i++) {
            int xb = w / 2 + i * (w / 14);
            int x0 = w / 2 + (xb - w / 2) / 6;
            // a vertical-ish line drawn as a handful of short fills
            for (int s = 0; s < 6; s++) {
                float p0 = s / 6f, p1 = (s + 1) / 6f;
                int ya = top + Math.round((h - top) * p0), yb = top + Math.round((h - top) * p1);
                int xx = x0 + Math.round((xb - x0) * (p0 + p1) / 2f);
                g.fill(xx, ya, xx + 1, yb, alpha(CYAN, 0.03f + 0.10f * p1));
            }
        }
        g.fill(0, top, w, top + 1, alpha(ORANGE, 0.35f));
        // sparks
        for (int i = 0; i < 22; i++) {
            float sx = (float) ((Math.sin(i * 12.9898) * 43758.5453) % 1.0); if (sx < 0) sx = -sx;
            float sy = (float) ((Math.sin(i * 78.233) * 24634.6345) % 1.0); if (sy < 0) sy = -sy;
            float px = sx * w + (float) Math.sin(t * 0.4f + i) * 6f;
            float py = ((sy * h) - t * (4f + (i % 5) * 2f) + h * 4) % h;
            float tw = 0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(t * 1.8f + i * 1.7f));
            int sz = (i % 4 == 0) ? 2 : 1;
            g.fill((int) px, (int) py, (int) px + sz, (int) py + sz, alpha(i % 3 == 0 ? CYAN : i % 3 == 1 ? PINK : GOLD, 0.45f * tw));
        }
        logo(g, w - 46, h - 46, 38, alpha(WHITE, 0.55f));   // watermark
        // vignette
        g.fillGradient(0, 0, w, 26, 0x99000000, 0x00000000);
        g.fillGradient(0, h - 26, w, h, 0x00000000, 0x99000000);
    }

    /** Title bar: big headline + sub-line + accent underline. Returns the bar height. */
    public static int header(GuiGraphicsExtractor g, int w, String title, String sub, int leftPad) {
        int bh = 30;
        g.fill(0, 0, w, bh, 0xCC0A0614);
        g.fillGradient(0, bh, w, bh + 5, 0x55000000, 0x00000000);
        hbar(g, 0, bh - 1, w, 1, alpha(PINK, 0.9f), alpha(ORANGE, 0.9f));
        if (leftPad < 20) { logo(g, 5, 3, 24, WHITE); leftPad += 26; }
        big(g, title, leftPad, 5, WHITE, 1.4f);
        if (sub != null && !sub.isEmpty()) text(g, fit(sub, w - leftPad - 60), leftPad + 1, 19, MUTED);
        return bh;
    }

    // ---- cards / panels / chips ----
    public static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h, int r) {
        rrect(g, x, y, w, h, r, GLASS);
        rring(g, x, y, w, h, r, STROKE);
    }

    /** A card with hover / selected feedback. hover is 0..1 (animated by the caller). */
    public static void card(GuiGraphicsExtractor g, int x, int y, int w, int h, float hover, boolean selected, int accent) {
        if (selected) glow(g, x, y, w, h, 5, accent, 0.9f);
        else if (hover > 0.01f) glow(g, x, y, w, h, 5, accent, 0.45f * hover);
        rrect(g, x, y, w, h, 5, mix(CARD, CARD_HI, hover));
        // top light
        g.fillGradient(x + 2, y + 1, x + w - 2, y + 1 + Math.min(14, h / 4), alpha(accent, selected ? 0.22f : 0.10f + 0.08f * hover), 0x00000000);
        rring(g, x, y, w, h, 5, selected ? accent : mix(STROKE, accent, 0.45f * hover));
    }

    /** small rounded tag, returns its width */
    public static int chip(GuiGraphicsExtractor g, String s, int x, int y, int color) {
        int w = tw(s) + 8;
        rrect(g, x, y, w, 11, 3, alpha(color, 0.22f));
        rring(g, x, y, w, 11, 3, alpha(color, 0.75f));
        textNoShadow(g, s, x + 4, y + 2, color);
        return w;
    }

    /** on/off switch (22 x 11) */
    public static void toggle(GuiGraphicsExtractor g, int x, int y, boolean on, float anim) {
        rrect(g, x, y, 22, 11, 5, mix(0xFF2A2142, GREEN, anim * 0.85f));
        rring(g, x, y, 22, 11, 5, mix(STROKE_HI, GREEN, anim));
        int kx = x + 2 + Math.round(anim * 11);
        rrect(g, kx, y + 2, 7, 7, 3, on ? WHITE : MUTED);
    }

    /** a thin scroll bar on the right edge of a list area */
    public static void scrollbar(GuiGraphicsExtractor g, int x, int y, int h, float scroll, float maxScroll, int viewH, int contentH) {
        if (maxScroll <= 0) return;
        rrect(g, x, y, 3, h, 1, 0x40FFFFFF);
        int bh = Math.max(14, Math.round(h * (float) viewH / contentH));
        int by = y + Math.round((h - bh) * (scroll / maxScroll));
        rrect(g, x, by, 3, bh, 1, PINK);
    }

    // ---- tiny animation memory ----
    public static final class Anim {
        private final Map<Object, Float> m = new HashMap<>();
        public float to(Object key, boolean on) {
            float c = m.getOrDefault(key, 0f);
            c = ease(c, on ? 1f : 0f);
            m.put(key, c);
            return c;
        }
        public void clear() { m.clear(); }
    }

    /** "3 min ago", "2 days ago" */
    public static String ago(long ms) {
        long s = Math.max(0, (System.currentTimeMillis() - ms) / 1000);
        if (s < 60) return "just now";
        if (s < 3600) return (s / 60) + " min ago";
        if (s < 86400) return (s / 3600) + " h ago";
        if (s < 86400 * 30) return (s / 86400) + " d ago";
        return (s / 86400 / 30) + " mo ago";
    }
}
