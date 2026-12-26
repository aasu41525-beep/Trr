package com.guirec;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * v1.1.0 replays menu: every recording is a CARD (clip thumbnail, date, size, age, Play / Edit / Export), a live recording strip on top,
 * RECORDINGS / EDITED tabs. All the old settings (sliders, cursor, far record...) moved to the Settings screen (gear button).
 */
public class RecorderScreen extends UiScreen {
    private final Screen parent;
    private static boolean showEdited;          // v1.0.47: the list shows the edited versions (guirec/edited) instead of the recordings

    private record Meta(Path file, String date, String tag, long size, long mtime, int seed) {}

    private List<Meta> metas = new ArrayList<>();
    private int nRec, nEdit;

    // layout
    private int listX, listY, listW, listH, cols, cw, gap = 6, contentH;
    private static final int CH = 60;
    private float scroll, scrollTarget;
    private double pressX, pressY;
    private boolean pressInList, dragging;
    private final Ui.Anim anim = new Ui.Anim();

    private static final int[] THUMB = {Ui.PINK, Ui.ORANGE, Ui.CYAN, 0xFF9B6BFF, Ui.GREEN, 0xFFFF6B9D};

    public RecorderScreen(Screen parent) {
        super(Component.literal("Replays"));
        this.parent = parent;
    }

    private boolean inWorld() { return this.minecraft.level != null; }
    private boolean listOff() { return inWorld() || ReplayRecorder.menuSessionRunning(); }

    private List<Path> filesIn(String sub) {
        List<Path> out = new ArrayList<>();
        try {
            Path dir = this.minecraft.gameDirectory.toPath().resolve("guirec").resolve(sub);
            if (Files.isDirectory(dir)) try (var s = Files.list(dir)) {
                s.filter(p -> p.toString().endsWith(".guirec"))
                 .sorted(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed())
                 .forEach(out::add);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void loadList() {
        List<Path> rec = filesIn("replays"), ed = filesIn("edited");
        nRec = rec.size(); nEdit = ed.size();
        metas = new ArrayList<>();
        for (Path p : showEdited ? ed : rec) {
            String n = p.getFileName().toString().replace("replay_", "").replace(".guirec", "");
            String date = n, tag = "";
            try {
                int us = n.indexOf('_');
                long ms = Long.parseLong(us < 0 ? n : n.substring(0, us));
                date = new java.text.SimpleDateFormat("d MMM yyyy  HH:mm", java.util.Locale.ENGLISH).format(new java.util.Date(ms));
                if (us >= 0) tag = n.substring(us + 1);
            } catch (Exception ignored) {}
            long size = 0, mt = 0;
            try { size = Files.size(p); mt = Files.getLastModifiedTime(p).toMillis(); } catch (Exception ignored) {}
            metas.add(new Meta(p, date, tag, size, mt, p.getFileName().toString().hashCode()));
        }
    }

    // ------------------------------------------------------------------ widgets / layout
    @Override
    protected void init() {
        // v1.0.28: left the world and opened this menu = the recording is over: finish the file now (it is saved in the background)
        if (this.minecraft.level == null && ReplayRecorder.isActive() && !ReplayRecorder.menuSessionRunning() && !ReplayRecorder.fullSessionOn()) ReplayRecorder.stop();
        loadList();

        final int pad = 8;
        // header
        addRenderableWidget(UiButton.builder(Component.literal(""), b -> onClose()).icon(Ui.Icon.BACK).bounds(6, 4, 22, 22).build());
        addRenderableWidget(UiButton.builder(Component.literal(""), b -> this.minecraft.gui.setScreen(new RecSettingsScreen(this))).icon(Ui.Icon.GEAR).bounds(this.width - 28, 4, 22, 22).build());
        addRenderableWidget(UiButton.builder(Component.literal(""), b -> this.minecraft.gui.setScreen(new SkinScreen(this))).icon(Ui.Icon.PERSON).bounds(this.width - 54, 4, 22, 22).build());
        addRenderableWidget(UiButton.builder(Component.literal(""), b -> this.rebuildWidgets()).icon(Ui.Icon.REFRESH).bounds(this.width - 80, 4, 22, 22).build());

        // recording strip buttons
        int sy = 36, sh = 30;
        int bw = Math.min(110, Math.max(70, this.width / 5));
        if (ReplayRecorder.isActive()) {
            addRenderableWidget(UiButton.builder(Component.literal("Stop rec"), b -> { ReplayRecorder.stop(); FarChunks.resend(); this.rebuildWidgets(); })
                    .icon(Ui.Icon.STOP).kind(UiButton.Kind.DANGER).bounds(this.width - pad - bw - 4, sy + 5, bw, 20).build());
        } else if (!ReplayRecorder.autoRecord) {
            addRenderableWidget(UiButton.builder(Component.literal(ReplayRecorder.armed ? "Cancel" : "Start rec"), b -> {
                ReplayRecorder.armed = !ReplayRecorder.armed;
                FarChunks.resend();
                this.rebuildWidgets();
            }).icon(Ui.Icon.REC).kind(ReplayRecorder.armed ? UiButton.Kind.NORMAL : UiButton.Kind.PRIMARY).bounds(this.width - pad - bw - 4, sy + 5, bw, 20).build());
        }
        addRenderableWidget(UiButton.builder(Component.literal("Auto-record: " + (ReplayRecorder.autoRecord ? "ON" : "OFF")), b -> {
            ReplayRecorder.autoRecord = !ReplayRecorder.autoRecord;
            if (ReplayRecorder.autoRecord) ReplayRecorder.armed = false;
            FarChunks.save();
            this.rebuildWidgets();
        }).icon(Ui.Icon.REC).kind(ReplayRecorder.autoRecord ? UiButton.Kind.ON : UiButton.Kind.NORMAL)
                .bounds(this.width - pad - 4 - 112 - (ReplayRecorder.isActive() || !ReplayRecorder.autoRecord ? bw + 4 : 0), sy + 5, 112, 20).build());

        // tabs
        int ty = sy + sh + 6;
        addRenderableWidget(UiButton.builder(Component.literal("RECORDINGS  " + nRec), b -> { showEdited = false; scrollTarget = 0; rebuildWidgets(); })
                .icon(Ui.Icon.FILM).kind(!showEdited ? UiButton.Kind.ON : UiButton.Kind.GHOST).bounds(pad, ty, 118, 16).build());
        addRenderableWidget(UiButton.builder(Component.literal("EDITED  " + nEdit), b -> { showEdited = true; scrollTarget = 0; rebuildWidgets(); })
                .icon(Ui.Icon.PENCIL).kind(showEdited ? UiButton.Kind.ON : UiButton.Kind.GHOST).bounds(pad + 122, ty, 96, 16).build());

        // list area
        listX = pad; listY = ty + 22; listW = this.width - pad * 2; listH = this.height - listY - pad;
        cols = Math.max(1, (listW - 8) / (200 + gap));
        cw = (listW - 8 - gap * (cols + 1)) / cols;
        int rows = (metas.size() + cols - 1) / cols;
        contentH = rows * (CH + gap) + gap;
        clampScroll();
    }

    private float maxScroll() { return Math.max(0, contentH - listH); }
    private void clampScroll() { scrollTarget = Math.max(0, Math.min(maxScroll(), scrollTarget)); }

    private int cardX(int i) { return listX + 4 + gap + (i % cols) * (cw + gap); }
    private int cardY(int i) { return listY + gap + (i / cols) * (CH + gap) - Math.round(scroll); }

    // mini button geometry inside a card: 0 play, 1 edit, 2 export
    private int[] mini(int cx, int cy, int k) {
        int left = cx + 4 + 54 + 8, right = cx + cw - 5, n = 3, g2 = 3;
        int bw = (right - left - g2 * (n - 1)) / n;
        return new int[]{left + k * (bw + g2), cy + CH - 20, bw, 16};
    }

    // ------------------------------------------------------------------ render
    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.2f) scroll = scrollTarget;
        float t = Ui.time();

        String sub = !ReplayPlayer.status.isEmpty() ? ReplayPlayer.status
                : (!ReplayRecorder.isActive() && ReplayRecorder.savingNow()) ? ReplayRecorder.savingInfo()
                : "Your recordings. Play them, cut them in the editor, export MP4.";
        Ui.header(g, this.width, "REPLAYS", sub, 34);

        // ---- recording strip
        int sx = 8, sy = 36, sw = this.width - 16, sh = 30;
        boolean rec = ReplayRecorder.isActive();
        Ui.panel(g, sx, sy, sw, sh, 5);
        if (rec) Ui.glow(g, sx, sy, sw, sh, 5, Ui.RED, 0.35f + 0.25f * (float) Math.sin(t * 4));
        float pulse = 0.55f + 0.45f * (float) Math.sin(t * 5f);
        int dot = rec ? Ui.RED : ReplayRecorder.armed ? Ui.ORANGE : Ui.DIM;
        Ui.rrect(g, sx + 8, sy + 11, 8, 8, 4, rec ? Ui.alpha(dot, 0.5f + 0.5f * pulse) : dot);
        if (rec) Ui.rring(g, sx + 6, sy + 9, 12, 12, 6, Ui.alpha(Ui.RED, 0.6f * pulse));
        if (rec) {
            Ui.text(g, "RECORDING", sx + 24, sy + 5, Ui.RED);
            int aw = Ui.tw("RECORDING");
            Ui.textNoShadow(g, Ui.fit(String.format("%d packets  %d frames  %d sounds  %.2f MB", ReplayRecorder.packets, ReplayRecorder.states, ReplayRecorder.soundsRec, ReplayRecorder.fileSize() / 1048576.0), sw - 24 - 130 - aw - 14), sx + 30 + aw, sy + 5, Ui.TEXT);
            Ui.textNoShadow(g, Ui.fit(String.format("server sent %d chunks, farthest %d away (Sent = %d)", FarChunks.recChunks, FarChunks.recFarthest, FarChunks.view()), sw - 24 - 130), sx + 24, sy + 17, Ui.ORANGE);
        } else if (ReplayRecorder.armed) {
            Ui.text(g, "ARMED", sx + 24, sy + 5, Ui.ORANGE);
            Ui.textNoShadow(g, "records the next world join", sx + 24, sy + 17, Ui.MUTED);
        } else {
            Ui.text(g, "NOT RECORDING", sx + 24, sy + 5, Ui.MUTED);
            Ui.textNoShadow(g, Ui.fit(ReplayRecorder.autoRecord ? "Auto-record is ON: every world join is recorded." : "Auto-record is OFF: press Start rec, then join a world.", sw - 24 - 240), sx + 24, sy + 17, Ui.DIM);
        }

        // ---- list
        Ui.panel(g, listX, listY, listW, listH, 5);
        if (listOff()) {
            int cx = this.width / 2, cy = listY + listH / 2;
            Ui.icon(g, Ui.Icon.CLOCK, cx - 12, cy - 28, 24, Ui.alpha(Ui.MUTED, 0.8f));
            Ui.center(g, inWorld() ? "Go to the main menu to play a replay" : "Replays are off while recording (Stop rec first)", cx, cy + 2, Ui.TEXT);
        } else if (metas.isEmpty()) {
            int cx = this.width / 2, cy = listY + listH / 2;
            Ui.icon(g, Ui.Icon.FILM, cx - 14, cy - 30, 28, Ui.alpha(Ui.MUTED, 0.8f));
            Ui.center(g, showEdited ? "No edited replays yet" : "No recordings yet", cx, cy + 2, Ui.TEXT);
            Ui.center(g, showEdited ? "Open a replay with Edit, then Save." : "Join a world with Auto-record ON to make one.", cx, cy + 14, Ui.DIM);
        } else {
            g.enableScissor(listX + 1, listY + 1, listX + listW - 1, listY + listH - 1);
            boolean overList = Ui.in(mx, my, listX, listY, listW, listH) && !dragging;
            for (int i = 0; i < metas.size(); i++) {
                int cx = cardX(i), cy = cardY(i);
                if (cy + CH + 4 < listY || cy - 4 > listY + listH) continue;
                Meta m = metas.get(i);
                boolean hov = overList && Ui.in(mx, my, cx, cy, cw, CH);
                float hv = anim.to(m.file(), hov);
                int accent = THUMB[Math.floorMod(m.seed(), THUMB.length)];
                int y0 = cy - Math.round(hv * 1.5f);
                Ui.card(g, cx, y0, cw, CH, hv, false, accent);
                drawThumb(g, cx + 4, y0 + 4, 54, CH - 8, m.seed(), accent, hv, t);
                int tx = cx + 4 + 54 + 8;
                int maxW = cx + cw - 6 - tx;
                Ui.text(g, Ui.fit(m.date(), maxW), tx, y0 + 6, Ui.WHITE);
                String meta = String.format(java.util.Locale.ROOT, "%.1f MB  •  %s", m.size() / 1048576.0, Ui.ago(m.mtime()));
                Ui.textNoShadow(g, Ui.fit(meta, maxW), tx, y0 + 18, Ui.MUTED);
                int chipX = tx;
                if (showEdited) chipX += Ui.chip(g, "EDITED", chipX, y0 + 28, Ui.ORANGE) + 3;
                if (!m.tag().isEmpty() && chipX + Ui.tw(m.tag()) + 8 < cx + cw - 4) chipX += Ui.chip(g, m.tag().toUpperCase(java.util.Locale.ROOT), chipX, y0 + 28, Ui.CYAN) + 3;
                if (System.currentTimeMillis() - m.mtime() < 600_000 && chipX + 30 < cx + cw - 4) Ui.chip(g, "NEW", chipX, y0 + 28, Ui.GREEN);
                for (int k = 0; k < 3; k++) {
                    int[] r = mini(cx, y0, k);
                    boolean h2 = hov && Ui.in(mx, my, r[0], r[1], r[2], r[3]);
                    drawMini(g, r, k == 0 ? Ui.Icon.PLAY : k == 1 ? Ui.Icon.PENCIL : Ui.Icon.EXPORT, k == 0 ? "Play" : k == 1 ? "Edit" : "Export", k == 0, h2, anim.to(m.file() + "#" + k, h2));
                }
            }
            g.disableScissor();
            Ui.scrollbar(g, listX + listW - 5, listY + 3, listH - 6, scroll, maxScroll(), listH, contentH);
            if (scroll > 1) g.fillGradient(listX + 1, listY + 1, listX + listW - 1, listY + 9, 0xCC130C22, 0x00130C22);
            if (scroll < maxScroll() - 1) g.fillGradient(listX + 1, listY + listH - 9, listX + listW - 1, listY + listH - 1, 0x00130C22, 0xCC130C22);
        }
        super.extractRenderState(g, mx, my, delta);
    }

    /** clip thumbnail: coloured gradient + a fake sound wave (from the file name) + film icon */
    private void drawThumb(GuiGraphicsExtractor g, int x, int y, int w, int h, int seed, int accent, float hv, float t) {
        Ui.rrect(g, x, y, w, h, 4, 0xFF0B0716);
        g.fillGradient(x + 1, y + 1, x + w - 1, y + h - 1, Ui.alpha(accent, 0.55f + 0.2f * hv), Ui.alpha(Ui.mix(accent, 0xFF000000, 0.75f), 1f));
        int bars = 9, bw = (w - 8) / bars;
        int s = seed;
        for (int i = 0; i < bars; i++) {
            s = s * 1103515245 + 12345;
            int bh = 4 + ((s >>> 16) & 0x7fff) % Math.max(1, h / 3);
            if (hv > 0.02f) bh += (int) (Math.sin(t * 6 + i) * 2 * hv);
            g.fill(x + 4 + i * bw, y + h - 4 - bh, x + 4 + i * bw + Math.max(1, bw - 1), y + h - 4, Ui.alpha(Ui.WHITE, 0.30f));
        }
        Ui.icon(g, Ui.Icon.PLAY, x + w / 2 - 8, y + h / 2 - 12, 16, Ui.alpha(Ui.WHITE, 0.55f + 0.4f * hv));
        Ui.rring(g, x, y, w, h, 4, Ui.alpha(accent, 0.8f));
    }

    private void drawMini(GuiGraphicsExtractor g, int[] r, Ui.Icon ic, String label, boolean primary, boolean hov, float hv) {
        int x = r[0], y = r[1], w = r[2], h = r[3];
        if (primary) {
            if (hv > 0.02f) Ui.glow(g, x, y, w, h, 3, Ui.ORANGE, 0.8f * hv);
            Ui.rrect(g, x, y, w, h, 3, Ui.PINK);
            g.fillGradient(x + 1, y + 1, x + w - 1, y + h / 2, 0x55FFFFFF, 0x00FFFFFF);
            Ui.rring(g, x, y, w, h, 3, Ui.mix(Ui.ORANGE, Ui.WHITE, 0.4f * hv));
        } else {
            Ui.rrect(g, x, y, w, h, 3, Ui.mix(0xF01A1230, 0xF02F2060, hv));
            Ui.rring(g, x, y, w, h, 3, Ui.mix(Ui.STROKE, Ui.PINK, 0.3f + 0.7f * hv));
        }
        boolean wide = w >= Ui.tw(label) + 24;
        int cw2 = 10 + (wide ? 3 + Ui.tw(label) : 0);
        int x0 = x + (w - cw2) / 2;
        Ui.icon(g, ic, x0, y + (h - 10) / 2, 10, Ui.WHITE);
        if (wide) Ui.text(g, label, x0 + 13, y + (h - 8) / 2, Ui.WHITE);
    }

    // ------------------------------------------------------------------ input
    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean dbl) {
        if (super.mouseClicked(e, dbl)) return true;
        if (Ui.in((int) e.x(), (int) e.y(), listX, listY, listW, listH)) { pressX = e.x(); pressY = e.y(); pressInList = true; dragging = false; return true; }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (pressInList) {
            if (!dragging && Math.abs(e.y() - pressY) + Math.abs(e.x() - pressX) > 4) dragging = true;
            if (dragging) { scrollTarget -= (float) dy; clampScroll(); scroll = scrollTarget; }
            return true;
        }
        return super.mouseDragged(e, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        boolean wasList = pressInList, wasDrag = dragging;
        pressInList = false; dragging = false;
        if (!wasList) return super.mouseReleased(e);
        if (wasDrag || listOff()) return true;
        int mx = (int) e.x(), my = (int) e.y();
        if (!Ui.in(mx, my, listX, listY, listW, listH)) return true;
        for (int i = 0; i < metas.size(); i++) {
            int cx = cardX(i), cy = cardY(i);
            if (!Ui.in(mx, my, cx, cy, cw, CH)) continue;
            for (int k = 0; k < 3; k++) {
                int[] r = mini(cx, cy, k);
                if (!Ui.in(mx, my, r[0], r[1], r[2], r[3])) continue;
                AbstractWidget.playButtonClickSound(this.minecraft.getSoundManager());
                Path p = metas.get(i).file();
                if (k == 0) {
                    ReplayPlayer.cleanupStale(this.minecraft);
                    ReplayPlayer.play(this.minecraft, p);
                    if (ReplayPlayer.isPlaying()) this.minecraft.gui.setScreen(null);   // v1.0.28: on a failure stay here, the reason is shown on top
                } else if (k == 1) {
                    ReplayPlayer.cleanupStale(this.minecraft);
                    ReplayPlayer.play(this.minecraft, p, true);   // Edit: timeline, jump, delete a part, split, save as a new replay
                    if (ReplayPlayer.isPlaying()) this.minecraft.gui.setScreen(null);
                } else {
                    this.minecraft.gui.setScreen(new ExportScreen(this, p));   // plays it frame by frame and encodes .minecraft/guirec/exports/*.mp4
                }
                return true;
            }
            return true;
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (Ui.in((int) mx, (int) my, listX, listY, listW, listH)) { scrollTarget -= (float) sy * 28f; clampScroll(); return true; }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public void onClose() { FarChunks.save(); this.minecraft.gui.setScreen(parent); }
}
