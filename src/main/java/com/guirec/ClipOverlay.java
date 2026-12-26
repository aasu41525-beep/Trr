package com.guirec;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * v1.0.49: draws the text clips on top of the picture (also in the exported video: the export grabs the finished frame, HUD included)
 * and plays the sound clips. Only the clips of the replay that plays right now (Clips.active) are used.
 */
public final class ClipOverlay {
    private ClipOverlay() {}

    /** the clip that is selected in the clip screen: its place is shown with a frame, also outside its time */
    public static volatile Clips.Clip guide;

    private static final Map<Integer, Style> STYLES = new HashMap<>();
    private static int lastT = -1;

    // ---------------------------------------------------------------- style (font through reflection: if this Minecraft names it differently the normal font is used)
    private static Style withFont(Style base, String id) {
        try {
            Object ident = net.minecraft.resources.Identifier.parse(id);
            Method wf = null;
            for (Method m : Style.class.getMethods()) if (m.getName().equals("withFont") && m.getParameterCount() == 1) { wf = m; break; }
            if (wf == null) return base;
            Class<?> pt = wf.getParameterTypes()[0];
            Object arg;
            if (pt.isInstance(ident)) arg = ident;
            else {                                                         // newer versions: FontDescription.Resource(Identifier)
                Class<?> res = Class.forName(pt.getName() + "$Resource");
                arg = res.getConstructor(ident.getClass()).newInstance(ident);
            }
            return (Style) wf.invoke(base, arg);
        } catch (Throwable t) { return base; }
    }

    private static final Map<Integer, Boolean> INSTALLED = new HashMap<>();
    /** false = this font's .ttf / .otf file is not in the game (public version: you add it yourself). Unknown -> true (never blocks anything). */
    public static boolean fontInstalled(Minecraft mc, int font) {
        if (font <= 0 || font >= Clips.FONTS.length) return true;
        String id = Clips.FONTS[font][1];
        if (!id.startsWith("guirec:")) return true;
        Boolean b = INSTALLED.get(font);
        if (b != null) return b;
        boolean ok = true;
        try {
            Object rm = mc.getResourceManager();
            Method gr = null;
            for (Method m : rm.getClass().getMethods()) if (m.getName().equals("getResource") && m.getParameterCount() == 1) { gr = m; break; }
            if (gr != null) {
                boolean found = false;
                for (String ext : new String[]{".ttf", ".otf"}) {
                    Object ident = net.minecraft.resources.Identifier.parse("guirec:font/" + id.substring(7) + ext);
                    Object r = gr.invoke(rm, ident);
                    if (r instanceof java.util.Optional<?> o && o.isPresent()) { found = true; break; }
                }
                ok = found;
            }
        } catch (Throwable ignored) { ok = true; }
        INSTALLED.put(font, ok);
        return ok;
    }
    /** forget the answers (after a resource reload the fonts may have been added) */
    public static void resetInstalled() { INSTALLED.clear(); STYLES.clear(); }

    private static Style style(int font, int flags) {
        int key = font * 16 + (flags & 15);
        Style s = STYLES.get(key);
        if (s != null) return s;
        s = Style.EMPTY;
        if ((flags & Clips.F_BOLD) != 0) s = s.withBold(true);
        if ((flags & Clips.F_ITALIC) != 0) s = s.withItalic(true);
        if ((flags & Clips.F_UNDER) != 0) s = s.withUnderlined(true);
        if ((flags & Clips.F_STRIKE) != 0) s = s.withStrikethrough(true);
        if (font > 0 && font < Clips.FONTS.length && !Clips.FONTS[font][1].isEmpty()) s = withFont(s, Clips.FONTS[font][1]);
        STYLES.put(key, s);
        return s;
    }

    // ---------------------------------------------------------------- animation maths
    private static final class Fx {
        float alpha = 1, dx, dy, sx = 1, sy = 1, rot, chars = 1;
        int letterMode;            // 1 = letters rise in one after another, 2 = letters pop in
        float letterA = 1;         // how far that letter animation is (0..1)
        boolean waveChars, rainbow, gradient, glitch, neon;
        float neonA = 1;
    }

    private static float clamp01(float v) { return v < 0 ? 0 : Math.min(v, 1f); }
    private static float easeOut(float x) { float p = 1 - clamp01(x); return 1 - p * p * p; }
    private static float easeOutBack(float x) { float c1 = 1.70158f, c3 = c1 + 1, p = x - 1; return 1 + c3 * p * p * p + c1 * p * p; }

    /** a = how much of the text is "there" (0 = just before it appears / just after it is gone, 1 = fully shown) */
    private static void anim(int kind, float a, Fx f, int W, int H) {
        if (kind <= 0 || a >= 1f) return;
        switch (kind) {
            case 1 -> f.alpha *= a;
            case 2 -> { f.alpha *= a; f.dx -= (1 - a) * W * 0.2f; }
            case 3 -> { f.alpha *= a; f.dx += (1 - a) * W * 0.2f; }
            case 4 -> { f.alpha *= a; f.dy += (1 - a) * H * 0.12f; }
            case 5 -> { f.alpha *= a; f.dy -= (1 - a) * H * 0.12f; }
            case 6 -> { f.alpha *= clamp01(a * 2); f.sx *= a; f.sy *= a; }
            case 7 -> { float s = 1 + (1 - a) * 2; f.alpha *= a; f.sx *= s; f.sy *= s; }
            case 8 -> { float e = easeOutBack(a); f.alpha *= clamp01(a * 3); f.sx *= e; f.sy *= e; }
            case 9 -> { f.rot += (1 - a) * 6.2832f; f.sx *= a; f.sy *= a; f.alpha *= a; }
            case 10 -> { f.rot += (1 - a) * 0.9f; f.alpha *= a; f.dy -= (1 - a) * H * 0.05f; }
            case 11 -> f.chars = Math.min(f.chars, a);
            case 12 -> { f.letterMode = 1; f.letterA = Math.min(f.letterA, a); }
            case 13 -> { f.letterMode = 2; f.letterA = Math.min(f.letterA, a); }
            case 14 -> { f.sx *= 1 + (1 - a) * 1.5f; f.sy *= a; f.alpha *= a; }
            case 15 -> { f.dy -= (float) Math.abs(Math.sin(a * Math.PI * 3.0)) * (1 - a) * H * 0.12f; f.alpha *= clamp01(a * 4); }
            default -> { }
        }
    }

    private static void loop(int kind, float t, Fx f) {
        switch (kind) {
            case 1 -> { float s = 1 + 0.08f * (float) Math.sin(t * 6); f.sx *= s; f.sy *= s; }
            case 2 -> { f.dx += (float) Math.sin(t * 47) * 2.5f; f.dy += (float) Math.cos(t * 53) * 2.5f; }
            case 3 -> f.waveChars = true;
            case 4 -> f.rainbow = true;
            case 5 -> f.alpha *= Math.sin(t * 8) > 0 ? 1f : 0.15f;
            case 6 -> f.dy += (float) Math.sin(t * 2.2) * 6f;
            case 7 -> f.rot += (float) Math.sin(t * 2.5) * 0.12f;
            case 8 -> {
                int n = (int) (t * 8), h = (n * 7919 + 13) & 0xFF;
                if (h % 5 == 0) { f.dx += ((h % 7) - 3) * 3f; f.glitch = true; }
            }
            case 9 -> {
                double ph = (t * 1.4) % 1.0;
                double b = Math.exp(-Math.pow((ph - 0.1) * 8, 2)) + 0.6 * Math.exp(-Math.pow((ph - 0.3) * 8, 2));
                float s = 1 + 0.12f * (float) b; f.sx *= s; f.sy *= s;
            }
            case 10 -> { float w = 0.1f * (float) Math.sin(t * 7); f.sx *= 1 + w; f.sy *= 1 - w; }
            case 11 -> f.alpha *= 0.7f + 0.3f * (float) (Math.sin(t * 91) * Math.sin(t * 37));
            case 12 -> f.gradient = true;
            case 13 -> { f.neon = true; f.neonA = 0.6f + 0.4f * (float) Math.sin(t * 4); }
            default -> { }
        }
    }

    private static int hsv(float h, float s, float v) {
        h = h - (float) Math.floor(h);
        float r, g, b;
        int i = (int) (h * 6); float fr = h * 6 - i, p = v * (1 - s), q = v * (1 - fr * s), t = v * (1 - (1 - fr) * s);
        switch (i % 6) {
            case 0 -> { r = v; g = t; b = p; }
            case 1 -> { r = q; g = v; b = p; }
            case 2 -> { r = p; g = v; b = t; }
            case 3 -> { r = p; g = q; b = v; }
            case 4 -> { r = t; g = p; b = v; }
            default -> { r = v; g = p; b = q; }
        }
        return ((int) (r * 255) << 16) | ((int) (g * 255) << 8) | (int) (b * 255);
    }

    private static int mix(int a, int b, float k) {
        int r = (int) (((a >> 16) & 255) * (1 - k) + ((b >> 16) & 255) * k), g = (int) (((a >> 8) & 255) * (1 - k) + ((b >> 8) & 255) * k), bl = (int) ((a & 255) * (1 - k) + (b & 255) * k);
        return (r << 16) | (g << 8) | bl;
    }

    // ---------------------------------------------------------------- drawing
    /** called from the HUD: draws every text clip that is on screen at the replay time */
    public static void draw(GuiGraphicsExtractor g) {
        if (!ReplayPlayer.isPlaying()) return;
        List<Clips.Clip> l = Clips.active;
        Clips.Clip gd = guide;
        if (l.isEmpty() && gd == null) return;
        Minecraft mc = Minecraft.getInstance();
        int t = ReplayPlayer.timeMs();
        try {
            for (Clips.Clip c : l) if (c.type == 0 && t >= c.start && t < c.end) drawText(g, mc, c, t);
            if (gd != null && gd.type == 0) drawGuide(g, mc, gd);
        } catch (Throwable ignored) {}      // a drawing problem must never break the replay
    }

    /** {width, height} of the clip on screen, in GUI pixels */
    public static float[] measure(Minecraft mc, Clips.Clip c) {
        String[] lines = c.text.split("\\|", -1);
        Style st = style(c.font, c.flags);
        int w = 1;
        for (String ln : lines) w = Math.max(w, mc.font.width(Component.literal(ln).withStyle(st).getVisualOrderText()));
        return new float[]{w * c.size, lines.length * 10 * c.size};
    }

    private static void drawGuide(GuiGraphicsExtractor g, Minecraft mc, Clips.Clip c) {
        float[] m = measure(mc, c);
        int cx = Math.round(c.px * g.guiWidth()), cy = Math.round(c.py * g.guiHeight());
        int x0 = Math.round(cx - m[0] / 2 - 3), x1 = Math.round(cx + m[0] / 2 + 3), y0 = Math.round(cy - m[1] / 2 - 3), y1 = Math.round(cy + m[1] / 2 + 3);
        int col = 0xAA55FFFF;
        g.fill(x0, y0, x1, y0 + 1, col); g.fill(x0, y1 - 1, x1, y1, col); g.fill(x0, y0, x0 + 1, y1, col); g.fill(x1 - 1, y0, x1, y1, col);
    }

    private static void drawText(GuiGraphicsExtractor g, Minecraft mc, Clips.Clip c, int t) {
        int W = g.guiWidth(), H = g.guiHeight();
        int len = Math.max(1, c.end - c.start);
        int inD = Math.min(600, len / 3), outD = Math.min(600, len / 3);
        float ain = c.in == 0 || inD <= 0 ? 1f : easeOut((t - c.start) / (float) inD);
        float aout = c.out == 0 || outD <= 0 ? 1f : 1f - clamp01((t - (c.end - outD)) / (float) outD);
        float tl = (t - c.start) / 1000f;
        Fx f = new Fx();
        anim(c.in, ain, f, W, H);
        anim(c.out, aout, f, W, H);
        loop(c.loop, tl, f);
        if (f.alpha < 0.02f) return;

        Style st = style(c.font, c.flags);
        String[] lines = c.text.split("\\|", -1);
        int nl = lines.length;
        int total = 0;
        for (String ln : lines) total += ln.length();
        int showChars = f.chars >= 1f ? Integer.MAX_VALUE : (int) Math.ceil(f.chars * total);

        g.pose().pushMatrix();
        g.pose().translate(c.px * W + f.dx, c.py * H + f.dy);
        if (f.rot != 0) g.pose().rotate(f.rot);
        g.pose().scale(c.size * f.sx, c.size * f.sy);

        int baseAlpha = Math.min(255, Math.max(4, (int) (f.alpha * 255)));
        int rgb = c.color & 0xFFFFFF;

        if ((c.flags & Clips.F_BOX) != 0) {
            int bw = 1;
            for (String ln : lines) bw = Math.max(bw, mc.font.width(Component.literal(ln).withStyle(st).getVisualOrderText()));
            int bh = nl * 10;
            g.fill(-bw / 2 - 3, -bh / 2 - 2, bw / 2 + 3, bh / 2 + 1, (Math.max(4, (int) (f.alpha * 150)) << 24));
        }

        int seen = 0;
        for (int li = 0; li < nl; li++) {
            String ln = lines[li];
            int n = ln.length();
            int[] cw = new int[n];
            int width = 0;
            for (int i = 0; i < n; i++) { cw[i] = mc.font.width(Component.literal(String.valueOf(ln.charAt(i))).withStyle(st).getVisualOrderText()); width += cw[i]; }
            float x = -width / 2f;
            float y = (li - (nl - 1) / 2f) * 10f;       // centre of this line
            for (int i = 0; i < n; i++) {
                if (seen + i >= showChars) break;
                float a = 1f, dyc = 0f, sc = 1f;
                if (f.letterMode != 0) {
                    float ai = clamp01(f.letterA * 2.2f - (i / (float) Math.max(1, n)) * 1.2f);
                    a = ai;
                    if (f.letterMode == 1) dyc += (1 - ai) * 6f; else sc = easeOutBack(ai);
                }
                if (f.waveChars) dyc += (float) Math.sin(tl * 5 + i * 0.6) * 3f;
                float al = f.alpha * a;
                if (al < 0.02f || cw[i] == 0) { x += cw[i]; continue; }
                int alpha = Math.min(255, Math.max(4, (int) (al * 255)));
                int col = rgb;
                if (f.rainbow) col = hsv(tl * 0.5f + i * 0.08f, 0.75f, 1f);
                else if (f.gradient) col = hsv(((c.color >> 8) & 255) / 765f + 0.12f * (float) Math.sin(tl * 2 + i * 0.5), 0.7f, 1f);
                int argb = (alpha << 24) | col;
                var seq = Component.literal(String.valueOf(ln.charAt(i))).withStyle(st).getVisualOrderText();
                g.pose().pushMatrix();
                g.pose().translate(x + cw[i] / 2f, y + dyc);
                if (sc != 1f) g.pose().scale(sc, sc);
                g.pose().translate(-cw[i] / 2f, -4.5f);
                if (f.neon) {
                    int ga = Math.max(4, (int) (al * 90 * f.neonA));
                    for (int dx = -2; dx <= 2; dx++) for (int dy = -2; dy <= 2; dy++) if ((dx != 0 || dy != 0) && Math.abs(dx) + Math.abs(dy) <= 3)
                        g.text(mc.font, seq, dx, dy, (ga << 24) | col);
                }
                if ((c.flags & Clips.F_OUTLINE) != 0) {
                    int ob = Math.max(4, (int) (al * 255)) << 24;
                    for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) if (dx != 0 || dy != 0) g.text(mc.font, seq, dx, dy, ob);
                }
                if ((c.flags & Clips.F_SHADOW) != 0) g.text(mc.font, seq, 1, 1, Math.max(4, (int) (al * 130)) << 24);
                if (f.glitch) {
                    g.text(mc.font, seq, -2, 0, (Math.max(4, (int) (al * 150)) << 24) | 0xFF0040);
                    g.text(mc.font, seq, 2, 0, (Math.max(4, (int) (al * 150)) << 24) | 0x00E5FF);
                }
                g.text(mc.font, seq, 0, 0, argb);
                g.pose().popMatrix();
                x += cw[i];
            }
            seen += n;
        }
        g.pose().popMatrix();
    }

    // ---------------------------------------------------------------- sound clips
    /** once per frame with the replay time: starts the sound clips whose time was passed since the last frame */
    public static void frame(Minecraft mc, int t) {
        if (!ReplayPlayer.isPlaying()) { lastT = -1; return; }
        if (ReplayPlayer.seeking() || lastT < 0 || t < lastT || t - lastT > 2000) { lastT = t; return; }    // a jump: what it skipped is not played
        List<Clips.Clip> l = Clips.active;
        for (Clips.Clip c : l) if (c.type == 1 && c.start > lastT && c.start <= t) playSound(mc, c);
        lastT = t;
    }

    public static void playSound(Minecraft mc, Clips.Clip c) {
        try {
            var inst = new net.minecraft.client.resources.sounds.SimpleSoundInstance(
                    net.minecraft.resources.Identifier.parse(c.sound), net.minecraft.sounds.SoundSource.MASTER,
                    Math.max(0f, c.vol), Math.max(0.5f, Math.min(2f, c.pitch)), net.minecraft.util.RandomSource.create(), false, 0,
                    net.minecraft.client.resources.sounds.SoundInstance.Attenuation.values()[0], 0, 0, 0, true);
            ReplayPlayer.injectingSound = true;           // goes through the same path as the recorded sounds (so the video export hears it too)
            ReplayAudio.clipSound = true;
            try { mc.getSoundManager().play(inst); } finally { ReplayPlayer.injectingSound = false; ReplayAudio.clipSound = false; }
        } catch (Throwable ignored) {}
    }
}
