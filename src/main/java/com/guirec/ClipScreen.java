package com.guirec;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;

/**
 * v1.0.49: text and sound-effect clips for the replay editor. The replay stays paused behind this screen, so a text clip that is at the
 * playhead is shown live on the picture while you change it (with a light-blue frame around it).
 */
public class ClipScreen extends Screen {
    private static final int TAB_LIST = 0, TAB_TEXT = 1, TAB_LOOK = 2, TAB_ANIM = 3, TAB_SOUND = 4;
    private static int tab = TAB_LIST, sel = -1, page;

    private final Screen parent;
    private int step, bh, x0, pw;
    private String note = "";

    public ClipScreen(Screen parent) {
        super(Component.literal("Clips"));
        this.parent = parent;
    }

    private Clips.Clip cur() {
        List<Clips.Clip> l = Clips.active;
        return sel >= 0 && sel < l.size() ? l.get(sel) : null;
    }

    private void changed() { Clips.dirty = true; }

    @Override
    protected void init() {
        ReplayPlayer.setPaused(true);
        ReplayEditor.wantEditor = true;
        Clips.Clip c = cur();
        if (c == null && tab != TAB_LIST) tab = TAB_LIST;
        if (c != null && c.type == 1 && (tab == TAB_TEXT || tab == TAB_LOOK || tab == TAB_ANIM)) tab = TAB_SOUND;
        if (c != null && c.type == 0 && tab == TAB_SOUND) tab = TAB_TEXT;
        ClipOverlay.guide = c;
        pw = Math.min(this.width - 12, 340);
        x0 = (this.width - pw) / 2;
        step = Math.max(14, Math.min(24, (this.height - 62) / 8));
        bh = Math.max(12, step - 2);

        // tabs
        String[] names = c == null ? new String[]{"Clips"} : c.type == 0 ? new String[]{"Clips", "Text", "Look", "Animation"} : new String[]{"Clips", "Sound"};
        int[] ids = c == null ? new int[]{TAB_LIST} : c.type == 0 ? new int[]{TAB_LIST, TAB_TEXT, TAB_LOOK, TAB_ANIM} : new int[]{TAB_LIST, TAB_SOUND};
        int tw = (pw - (names.length - 1) * 3) / names.length;
        for (int i = 0; i < names.length; i++) {
            final int id = ids[i];
            UiButton b = addRenderableWidget(UiButton.builder(Component.literal(names[i]), bt -> { tab = id; page = 0; this.rebuildWidgets(); }).bounds(x0 + i * (tw + 3), 4, tw, bh).build());
            b.active = tab != id;
        }
        int y = 8 + step;
        switch (tab) {
            case TAB_LIST -> listTab(y);
            case TAB_TEXT -> textTab(c, y);
            case TAB_LOOK -> lookTab(c, y);
            case TAB_ANIM -> animTab(c, y);
            case TAB_SOUND -> soundTab(c, y);
            default -> { }
        }
        addRenderableWidget(UiButton.builder(Component.literal("Done"), b -> onClose()).bounds(x0, this.height - bh - 4, pw, bh).build());
    }

    // ---------------------------------------------------------------- helpers
    private UiButton btn(String label, int x, int y, int w, Runnable r) {
        return addRenderableWidget(UiButton.builder(Component.literal(label), b -> r.run()).bounds(x, y, w, bh).build());
    }

    /** [<] [name] [>] cycling through count values */
    private void cycle(int y, String title, String[] names, int curIdx, IntConsumer set) {
        int n = names.length, aw = Math.max(18, bh + 4);
        final int ci = Math.max(0, Math.min(n - 1, curIdx));
        btn("<", x0, y, aw, () -> { set.accept((ci + n - 1) % n); changed(); this.rebuildWidgets(); });
        UiButton mid = btn(title + ": " + names[ci], x0 + aw + 2, y, pw - 2 * aw - 4, () -> { set.accept((ci + 1) % n); changed(); this.rebuildWidgets(); });
        mid.active = true;
        btn(">", x0 + pw - aw, y, aw, () -> { set.accept((ci + 1) % n); changed(); this.rebuildWidgets(); });
    }

    /** a time row: label, -1s -0.1s +0.1s +1s, = playhead */
    private void timeRow(int y, String title, int ms, IntConsumer set) {
        int lw = pw * 30 / 100, bw = (pw - lw - 5 * 2) / 5;
        UiButton lab = btn(title + " " + Clips.fmt(ms), x0, y, lw, () -> ReplayPlayer.seekTo(ms));
        lab.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Click = jump there")));
        int x = x0 + lw + 2;
        int[] d = {-1000, -100, 100, 1000};
        String[] t = {"-1s", "-.1", "+.1", "+1s"};
        for (int i = 0; i < 4; i++) { final int dd = d[i]; btn(t[i], x, y, bw, () -> { set.accept(Math.max(0, ms + dd)); changed(); this.rebuildWidgets(); }); x += bw + 2; }
        btn("Now", x, y, pw - (x - x0), () -> { set.accept(ReplayPlayer.timeMs()); changed(); this.rebuildWidgets(); });
    }

    private void slider(int y, String title, double v, double min, double max, int decimals, DoubleConsumer set) {
        addRenderableWidget(new Sl(x0, y, pw, bh, title, v, min, max, decimals, set));
    }

    private static final class Sl extends UiSlider {
        private final String title; private final double min, max; private final int dec; private final DoubleConsumer set;
        Sl(int x, int y, int w, int h, String title, double v, double min, double max, int dec, DoubleConsumer set) {
            super(x, y, w, h, Component.empty(), Math.max(0, Math.min(1, (v - min) / (max - min))));
            this.title = title; this.min = min; this.max = max; this.dec = dec; this.set = set;
            updateMessage();
        }
        private double val() { return min + this.value * (max - min); }
        @Override protected void updateMessage() { setMessage(Component.literal(title + ": " + String.format(java.util.Locale.ROOT, "%." + dec + "f", val()))); }
        @Override protected void applyValue() { set.accept(val()); Clips.dirty = true; }
    }

    // ---------------------------------------------------------------- tab: list
    private void listTab(int y) {
        List<Clips.Clip> l = Clips.active;
        int half = (pw - 4) / 2;
        btn("+ Text at playhead", x0, y, half, () -> {
            Clips.Clip c = new Clips.Clip(); c.type = 0; c.start = ReplayPlayer.timeMs(); c.end = Math.min(Math.max(c.start + 100, ReplayEditor.total), c.start + 3000);
            Clips.active.add(c); sel = Clips.active.size() - 1; tab = TAB_TEXT; changed(); this.rebuildWidgets();
        });
        btn("+ Sound at playhead", x0 + half + 4, y, half, () -> {
            Clips.Clip c = new Clips.Clip(); c.type = 1; c.start = ReplayPlayer.timeMs();
            Clips.active.add(c); sel = Clips.active.size() - 1; tab = TAB_SOUND; changed(); this.rebuildWidgets();
        });
        y += step;
        int per = Math.max(2, (this.height - y - bh - 8 - step * 2) / step);
        int pages = Math.max(1, (l.size() + per - 1) / per);
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = page * per; i < Math.min(l.size(), (page + 1) * per); i++) {
            final int idx = i;
            Clips.Clip c = l.get(i);
            String s = c.type == 0 ? "T " + Clips.fmt(c.start) + "-" + Clips.fmt(c.end) + "  " + c.text.replace("|", " ") : "S " + Clips.fmt(c.start) + "  " + soundName(c.sound);
            if (s.length() > 46) s = s.substring(0, 46) + "...";
            UiButton b = btn((i == sel ? "> " : "") + s, x0, y, pw, () -> { sel = idx; tab = l.get(idx).type == 0 ? TAB_TEXT : TAB_SOUND; this.rebuildWidgets(); });
            b.active = true;
            y += step;
        }
        if (l.isEmpty()) note = "No clips yet. Put the playhead where it should start, then + Text / + Sound.";
        else if (!note.startsWith("Dup") && !note.startsWith("Del")) note = "Tap a clip to edit it. Text shows on the picture, sounds play at their start.";
        int third = (pw - 4) / 3;
        UiButton del = btn("Delete", x0, y, third, () -> { if (cur() != null) { Clips.active.remove(sel); sel = -1; note = "Deleted"; changed(); this.rebuildWidgets(); } });
        UiButton dup = btn("Copy", x0 + third + 2, y, third, () -> { Clips.Clip c = cur(); if (c != null) { Clips.Clip n = c.copy(); n.start += 500; if (n.type == 0) n.end += 500; Clips.active.add(n); sel = Clips.active.size() - 1; note = "Duplicated"; changed(); this.rebuildWidgets(); } });
        UiButton go = btn("Jump to", x0 + 2 * (third + 2), y, pw - 2 * (third + 2), () -> { Clips.Clip c = cur(); if (c != null) ReplayPlayer.seekTo(c.start + (c.type == 0 ? 50 : 0)); });
        del.active = dup.active = go.active = cur() != null;
        if (pages > 1) {
            y += step;
            UiButton p = btn("< Prev", x0, y, third, () -> { page--; this.rebuildWidgets(); }); p.active = page > 0;
            UiButton n = btn("Next >", x0 + pw - third, y, third, () -> { page++; this.rebuildWidgets(); }); n.active = page < pages - 1;
        }
    }

    private static String soundName(String id) {
        for (String[] s : Clips.SOUNDS) if (s[1].equals(id)) return s[0];
        return id;
    }

    // ---------------------------------------------------------------- tab: text + time
    private void textTab(Clips.Clip c, int y) {
        EditBox box = new EditBox(this.font, x0, y, pw, bh, Component.literal("Text"));
        box.setMaxLength(160);
        box.setHint(Component.literal("Your text ( | = new line )"));
        box.setValue(c.text);
        box.setResponder(v -> { c.text = v.isEmpty() ? " " : v; changed(); });
        addRenderableWidget(box);
        y += step;
        timeRow(y, "Start", c.start, v -> { int len = c.end - c.start; c.start = v; if (c.end < c.start + 100) c.end = c.start + Math.max(100, len); });
        y += step;
        timeRow(y, "End", c.end, v -> c.end = Math.max(c.start + 100, v));
        y += step;
        int half = (pw - 4) / 2;
        btn("Length -1s", x0, y, half / 2 - 1, () -> { c.end = Math.max(c.start + 100, c.end - 1000); changed(); this.rebuildWidgets(); });
        btn("Length +1s", x0 + half / 2 + 1, y, half - half / 2 - 1, () -> { c.end += 1000; changed(); this.rebuildWidgets(); });
        btn("Jump to start", x0 + half + 4, y, pw - half - 4, () -> ReplayPlayer.seekTo(c.start + 50));
        y += step;
        note = "Playhead " + Clips.fmt(ReplayPlayer.timeMs()) + "  -  the text shows while the playhead is between Start and End.";
    }

    // ---------------------------------------------------------------- tab: look
    private void lookTab(Clips.Clip c, int y) {
        String[] fn = new String[Clips.FONTS.length];
        ClipOverlay.resetInstalled();
        for (int i = 0; i < fn.length; i++) fn[i] = Clips.FONTS[i][0] + (ClipOverlay.fontInstalled(this.minecraft, i) ? "" : " (not added)");
        cycle(y, "Font", fn, c.font, v -> c.font = v); y += step;
        int ci = 0; for (int i = 0; i < Clips.COLORS.length; i++) if (Clips.COLORS[i] == (c.color & 0xFFFFFF)) ci = i;
        cycle(y, "Colour", Clips.COLOR_NAMES, ci, v -> c.color = Clips.COLORS[v]); y += step;
        slider(y, "Size", c.size, 0.5, 12, 1, v -> c.size = (float) v); y += step;
        slider(y, "Position left-right", c.px, 0, 1, 2, v -> c.px = (float) v); y += step;
        slider(y, "Position up-down", c.py, 0, 1, 2, v -> c.py = (float) v); y += step;
        int cols = 4, fw = (pw - (cols - 1) * 2) / cols;
        for (int i = 0; i < Clips.FLAG_NAMES.length; i++) {
            final int bit = 1 << i;
            int cx = x0 + (i % cols) * (fw + 2), cy = y + (i / cols) * step;
            btn(Clips.FLAG_NAMES[i] + ((c.flags & bit) != 0 ? " *" : ""), cx, cy, fw, () -> { c.flags ^= bit; changed(); this.rebuildWidgets(); });
        }
        note = ClipOverlay.fontInstalled(this.minecraft, c.font) ? "" : "Add the font file (" + Clips.FONTS[c.font][1].substring(7) + ".ttf) to .minecraft/resourcepacks/LMC-Fonts/assets/guirec/font/ and turn that pack on. See FONTS-HOWTO.txt";
    }

    // ---------------------------------------------------------------- tab: animation
    private void animTab(Clips.Clip c, int y) {
        cycle(y, "Appear", Clips.ANIMS, c.in, v -> c.in = v); y += step;
        cycle(y, "Disappear", Clips.ANIMS, c.out, v -> c.out = v); y += step;
        cycle(y, "While shown", Clips.LOOPS, c.loop, v -> c.loop = v); y += step;
        btn("Preview: jump to the start and play", x0, y, pw, () -> {
            ReplayPlayer.seekTo(Math.max(0, c.start - 200));
            ReplayPlayer.setPaused(false); ReplayEditor.wantEditor = false;
            this.minecraft.gui.setScreen(parent);
        });
        note = "Appear / Disappear take up to 0.6 s at the start / end of the clip. Combine any of them.";
    }

    // ---------------------------------------------------------------- tab: sound
    private void soundTab(Clips.Clip c, int y) {
        String[] sn = new String[Clips.SOUNDS.length];
        int si = -1;
        for (int i = 0; i < sn.length; i++) { sn[i] = Clips.SOUNDS[i][0]; if (Clips.SOUNDS[i][1].equals(c.sound)) si = i; }
        if (si < 0) {
            btn("Custom sound: " + c.sound + "  (tap = list)", x0, y, pw, () -> { c.sound = Clips.SOUNDS[0][1]; changed(); this.rebuildWidgets(); });
        } else cycle(y, "Sound", sn, si, v -> c.sound = Clips.SOUNDS[v][1]);
        y += step;
        EditBox box = new EditBox(this.font, x0, y, pw, bh, Component.literal("Sound id"));
        box.setMaxLength(100);
        box.setHint(Component.literal("or type any sound id, e.g. entity.cat.purr"));
        box.setValue(si < 0 ? c.sound : "");
        box.setResponder(v -> { if (!v.trim().isEmpty()) { c.sound = v.trim(); changed(); } });
        addRenderableWidget(box);
        y += step;
        timeRow(y, "Start", c.start, v -> c.start = v); y += step;
        slider(y, "Volume", c.vol, 0, 2, 2, v -> c.vol = (float) v); y += step;
        slider(y, "Pitch", c.pitch, 0.5, 2, 2, v -> c.pitch = (float) v); y += step;
        int half = (pw - 4) / 2;
        btn("Test sound", x0, y, half, () -> ClipOverlay.playSound(this.minecraft, c));
        btn("Jump a bit before", x0 + half + 4, y, pw - half - 4, () -> ReplayPlayer.seekTo(Math.max(0, c.start - 1500)));
        note = "The sound plays once, when the replay reaches Start (also in the exported video).";
    }

    // ---------------------------------------------------------------- screen
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {
        // no dark overlay: the text clip must stay visible on the replay picture while you change it
        g.fill(0, 0, this.width, 6 + step, 0x90000000);
        g.fill(0, this.height - bh - 8, this.width, this.height, 0x90000000);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        if (!note.isEmpty()) {
            var t = Component.literal(note).getVisualOrderText();
            g.text(this.font, t, this.width / 2 - this.font.width(t) / 2, this.height - bh - 18, 0xFFFFDD66);
        }
    }

    @Override
    public void onClose() {
        ClipOverlay.guide = null;
        this.minecraft.gui.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
