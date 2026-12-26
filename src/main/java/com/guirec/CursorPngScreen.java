package com.guirec;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Cursor PNGs: every .png in .minecraft/guirec/cursor_pngs (up to 1024x1024) is a card. Click a card = that picture is your cursor.
 * The edit panel (right side, or at the bottom on a narrow screen) changes the picture that is selected:
 *  - click / drag inside the big picture = move the click point (hot spot, the tip that points at what you click)
 *  - Size - / + = bigger / smaller than the other cursors (x0.25 .. x4), Reset = back to the top-left corner and x1
 * "Folder" opens the folder so you can add / replace pictures, "Refresh" reads it again.
 */
public class CursorPngScreen extends UiScreen {
    private final Screen parent;
    private String msg = "";
    private long msgAt;

    private List<String> items = new ArrayList<>();
    private String sel = "";

    // layout
    private int listX, listY, listW, listH, cols, cw, ch, gap = 6, contentH;
    private int panX, panY, panW, panH;                 // edit panel
    private int prX, prY, prS;                          // big picture box (square)
    private int ctlX, ctlY, ctlW;                       // controls column
    private float scroll, scrollTarget;
    private boolean revealed;

    // input
    private double pressX, pressY;
    private boolean pressInList, dragging, hotDrag;

    private final Ui.Anim anim = new Ui.Anim();
    private static final String ADD = "\u0000add";

    public CursorPngScreen(Screen parent) {
        super(Component.literal("Cursor PNGs"));
        this.parent = parent;
    }

    private void say(String s) { msg = s; msgAt = System.currentTimeMillis(); }

    // ------------------------------------------------------------------ layout / widgets
    @Override
    protected void init() {
        items = new ArrayList<>(CursorPngs.list());
        items.add(ADD);
        if (sel.isEmpty() || !items.contains(sel)) {
            sel = "";
            String cur = CursorStyle.selected;
            if (cur != null && cur.startsWith(CursorPngs.PREFIX) && items.contains(cur.substring(CursorPngs.PREFIX.length()))) sel = cur.substring(CursorPngs.PREFIX.length());
            else if (items.size() > 1) sel = items.get(0);
        }

        final int pad = 8, top = 34;
        boolean wide = this.width >= 330;
        listX = pad; listY = top + 2;
        if (wide) {
            panW = 146; panH = this.height - 8 - listY; panX = this.width - pad - panW; panY = listY;
            listW = panX - pad - listX; listH = panH;
            prS = Math.max(40, Math.min(panW - 12, panH - 130));
            prX = panX + (panW - prS) / 2; prY = panY + 20;
            ctlX = panX + 6; ctlW = panW - 12; ctlY = prY + prS + 18;
        } else {
            panH = Math.min(124, Math.max(96, this.height / 2 - 20)); panW = this.width - pad * 2; panX = pad; panY = this.height - 8 - panH;
            listW = panW; listH = panY - 6 - listY;
            prS = panH - 12; prX = panX + 6; prY = panY + 6;
            ctlX = prX + prS + 8; ctlW = panX + panW - 6 - ctlX; ctlY = panY + 16;
        }
        cols = Math.max(1, (listW - 8 - gap) / (64 + gap));
        cw = (listW - 8 - gap * (cols + 1)) / cols;
        ch = cw + 22;
        int rows = (items.size() + cols - 1) / cols;
        contentH = rows * (ch + gap) + gap;
        clampScroll();

        // header buttons
        addRenderableWidget(UiButton.builder(Component.literal(""), b -> onClose()).icon(Ui.Icon.BACK).bounds(6, 4, 22, 22).build());
        addRenderableWidget(UiButton.builder(Component.literal(""), b -> openFolder()).icon(Ui.Icon.FOLDER).bounds(this.width - 54, 4, 22, 22).build());
        addRenderableWidget(UiButton.builder(Component.literal(""), b -> { CursorPngs.forgetCache(); say("Folder read again."); rebuildWidgets(); })
                .icon(Ui.Icon.REFRESH).bounds(this.width - 28, 4, 22, 22).build());

        // edit controls (size - / +, reset + default arrow, done)
        int half = (ctlW - 4) / 2;
        int sizeY = ctlY + 10;
        addRenderableWidget(UiButton.builder(Component.literal("Size -"), b -> changeSize(-1)).bounds(ctlX, sizeY, half, 18).build());
        addRenderableWidget(UiButton.builder(Component.literal("Size +"), b -> changeSize(1)).bounds(ctlX + half + 4, sizeY, half, 18).build());
        addRenderableWidget(UiButton.builder(Component.literal("Reset"), b -> {
            if (!sel.isEmpty()) { CursorPngs.resetEdit(sel); say("Click point and size reset."); }
        }).icon(Ui.Icon.REFRESH).bounds(ctlX, sizeY + 21, half, 18).build());
        addRenderableWidget(UiButton.builder(Component.literal("Arrow"), b -> { CursorStyle.select(CursorStyle.ARROW); say("Back to the normal arrow."); })
                .icon(Ui.Icon.CURSOR).bounds(ctlX + half + 4, sizeY + 21, half, 18).build());
        addRenderableWidget(UiButton.builder(Component.literal("Done"), b -> onClose()).icon(Ui.Icon.CHECK).kind(UiButton.Kind.PRIMARY)
                .bounds(ctlX, sizeY + 42, ctlW, 20).build());

        if (!revealed) {                                  // first open: scroll so the selected card is in view
            revealed = true;
            int idx = Math.max(0, items.indexOf(sel));
            scrollTarget = Math.max(0, (idx / cols) * (ch + gap) - (listH - ch) / 2f);
            clampScroll();
            scroll = scrollTarget;
        }
    }

    private void changeSize(int dir) {
        if (sel.isEmpty()) return;
        float s = CursorPngs.sizeOf(sel);
        float step = s < 1f ? 0.25f : s < 2f ? 0.25f : 0.5f;
        CursorPngs.setSize(sel, s + dir * step);
    }

    private void openFolder() {
        try {
            java.nio.file.Files.createDirectories(CursorPngs.dir());
            com.mojang.blaze3d.Blaze3D.openPath(CursorPngs.dir());
            say("Folder opened. Put .png cursors (up to 1024x1024) in it, then press refresh.");
        } catch (Throwable t) { say("Could not open the folder: " + t.getClass().getSimpleName() + "  (guirec/cursor_pngs)"); }
    }

    private float maxScroll() { return Math.max(0, contentH - listH); }
    private void clampScroll() { scrollTarget = Math.max(0, Math.min(maxScroll(), scrollTarget)); }

    // ------------------------------------------------------------------ drawing helpers
    /** checkerboard behind a transparent picture */
    private static void checker(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, 0xFF22222A);
        int c = 8;
        for (int j = 0; j * c < h; j++) for (int i = 0; i * c < w; i++) {
            if (((i + j) & 1) == 0) continue;
            g.fill(x + i * c, y + j * c, Math.min(x + w, x + (i + 1) * c), Math.min(y + h, y + (j + 1) * c), 0xFF2E2E38);
        }
    }

    /** the picture fitted into a square box; returns {x, y, w, h} of where it was drawn, or null if it cannot be loaded */
    private static int[] drawFit(GuiGraphicsExtractor g, String file, int bx, int by, int bs) {
        CursorPngs.Tex t = CursorPngs.texture(file);
        if (t == null) return null;
        float k = (float) bs / Math.max(t.w(), t.h());
        int dw = Math.max(1, Math.round(t.w() * k)), dh = Math.max(1, Math.round(t.h() * k));
        int ix = bx + (bs - dw) / 2, iy = by + (bs - dh) / 2;
        g.blit(RenderPipelines.GUI_TEXTURED, t.id(), ix, iy, 0f, 0f, dw, dh, t.w(), t.h(), t.w(), t.h(), 0xFFFFFFFF);
        return new int[] { ix, iy, dw, dh };
    }

    private static String nice(String f) { return f.replaceAll("(?i)\\.png$", ""); }

    // ------------------------------------------------------------------ render
    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.2f) scroll = scrollTarget;

        boolean fresh = System.currentTimeMillis() - msgAt < 4500 && !msg.isEmpty();
        String err = sel.isEmpty() ? "" : CursorPngs.errorOf(sel);
        String sub = !err.isEmpty() ? sel + ": " + err : fresh ? msg : "Click a picture to use it as your cursor. Up to 1024x1024 .png.";
        Ui.header(g, this.width, "CURSOR PNGS", sub, 34);

        // ---- card list
        Ui.panel(g, listX, listY, listW, listH, 5);
        g.enableScissor(listX + 1, listY + 1, listX + listW - 1, listY + listH - 1);
        boolean overList = Ui.in(mx, my, listX, listY, listW, listH) && !dragging;
        int rowH = ch + gap;
        for (int i = 0; i < items.size(); i++) {
            int cx = listX + 4 + gap + (i % cols) * (cw + gap);
            int cy = listY + gap + (i / cols) * rowH - Math.round(scroll);
            if (cy + ch + 4 < listY || cy - 4 > listY + listH) continue;          // only the visible cards are loaded
            String f = items.get(i);
            boolean hov = overList && Ui.in(mx, my, cx, cy, cw, ch);
            float hv = anim.to(f, hov);
            int ly = cy - Math.round(hv * 2);
            if (f.equals(ADD)) { drawAddCard(g, cx, ly, hv); continue; }
            boolean used = CursorPngs.isSelected(f);
            boolean editing = f.equals(sel);
            Ui.card(g, cx, ly, cw, ch, hv, used, used ? Ui.PINK : Ui.CYAN);
            int ts = cw - 8;
            checker(g, cx + 4, ly + 4, ts, ts);
            if (drawFit(g, f, cx + 4, ly + 4, ts) == null) {
                Ui.center(g, "!", cx + cw / 2, ly + 4 + ts / 2 - 8, Ui.RED);
                String e = CursorPngs.errorOf(f);
                Ui.center(g, Ui.fit(e.isEmpty() ? "can't load" : e, cw - 6), cx + cw / 2, ly + 4 + ts / 2 + 3, Ui.RED);
            }
            if (editing && !used) Ui.rring(g, cx + 3, ly + 3, ts + 2, ts + 2, 2, Ui.alpha(Ui.CYAN, 0.9f));
            Ui.center(g, Ui.fit(nice(f), cw - 6), cx + cw / 2, ly + ch - 15, used ? Ui.WHITE : Ui.TEXT);
            if (used) {
                Ui.rrect(g, cx + cw - 15, ly + 5, 11, 11, 5, Ui.GREEN);
                Ui.icon(g, Ui.Icon.CHECK, cx + cw - 14, ly + 6, 9, 0xFF06140D);
            }
        }
        g.disableScissor();
        Ui.scrollbar(g, listX + listW - 5, listY + 3, listH - 6, scroll, maxScroll(), listH, contentH);
        if (items.size() == 1) Ui.center(g, "No pictures yet - press the folder button (top right) and add .png files", listX + listW / 2, listY + 8, Ui.MUTED);

        // ---- edit panel
        Ui.panel(g, panX, panY, panW, panH, 5);
        boolean wide = this.width >= 330;
        if (sel.isEmpty()) {
            Ui.center(g, "Add a .png to edit it", panX + panW / 2, panY + panH / 2 - 4, Ui.MUTED);
        } else {
            if (wide) {
                Ui.text(g, "EDIT", panX + 8, panY + 6, Ui.MUTED);
                Ui.right(g, Ui.fit(nice(sel), panW - 44), panX + panW - 8, panY + 6, Ui.WHITE);
            }
            checker(g, prX, prY, prS, prS);
            int[] r = drawFit(g, sel, prX, prY, prS);
            if (r != null) {
                // the red cross = the click point (hot spot)
                int hx = r[0] + Math.round(CursorPngs.hotX(sel) * (r[2] - 1)), hy = r[1] + Math.round(CursorPngs.hotY(sel) * (r[3] - 1));
                g.fill(hx - 5, hy, hx + 6, hy + 1, 0xFF000000); g.fill(hx, hy - 5, hx + 1, hy + 6, 0xFF000000);
                g.fill(hx - 4, hy, hx + 5, hy + 1, Ui.RED); g.fill(hx, hy - 4, hx + 1, hy + 5, Ui.RED);
                g.fill(hx, hy, hx + 1, hy + 1, 0xFFFFFFFF);
            } else {
                Ui.center(g, "!", prX + prS / 2, prY + prS / 2 - 8, Ui.RED);
            }
            Ui.rring(g, prX - 1, prY - 1, prS + 2, prS + 2, 2, hotDrag ? Ui.PINK : Ui.STROKE_HI);
            String size = "x" + trim(CursorPngs.sizeOf(sel));
            Ui.text(g, "Size " + size, ctlX, ctlY, Ui.TEXT);
            int shown = Math.round(16f * CursorPngs.sizeOf(sel) * FarChunks.cursorSize / 8f);
            Ui.right(g, "~" + shown + " px", ctlX + ctlW, ctlY, Ui.DIM);
            if (wide) Ui.center(g, hotDrag ? "..." : "click picture = click point", prX + prS / 2, prY + prS + 5, Ui.DIM);
            else Ui.text(g, hotDrag ? "..." : "Click the picture to set the click point", ctlX, panY + 4, Ui.DIM);
        }
        super.extractRenderState(g, mx, my, delta);
    }

    private static String trim(float v) {
        String s = String.format(java.util.Locale.ROOT, "%.2f", v);
        s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s;
    }

    private void drawAddCard(GuiGraphicsExtractor g, int x, int y, float hv) {
        Ui.rrect(g, x, y, cw, ch, 5, Ui.alpha(Ui.CARD, 0.55f));
        int c = Ui.mix(Ui.STROKE_HI, Ui.PINK, hv);
        for (int i = 0; i < cw; i += 6) { g.fill(x + i, y, Math.min(x + cw, x + i + 3), y + 1, c); g.fill(x + i, y + ch - 1, Math.min(x + cw, x + i + 3), y + ch, c); }
        for (int i = 0; i < ch; i += 6) { g.fill(x, y + i, x + 1, Math.min(y + ch, y + i + 3), c); g.fill(x + cw - 1, y + i, x + cw, Math.min(y + ch, y + i + 3), c); }
        Ui.icon(g, Ui.Icon.PLUS, x + cw / 2 - 10, y + ch / 2 - 16, 20, Ui.mix(Ui.MUTED, Ui.PINK, hv));
        Ui.center(g, "Add PNG", x + cw / 2, y + ch / 2 + 8, Ui.mix(Ui.TEXT, Ui.WHITE, hv));
        Ui.center(g, "max 1024x1024", x + cw / 2, y + ch / 2 + 19, Ui.DIM);
    }

    // ------------------------------------------------------------------ input
    /** the picture's rectangle inside the big box (same maths as drawFit), or null */
    private int[] previewRect() {
        if (sel.isEmpty()) return null;
        CursorPngs.Tex t = CursorPngs.texture(sel);
        if (t == null) return null;
        float k = (float) prS / Math.max(t.w(), t.h());
        int dw = Math.max(1, Math.round(t.w() * k)), dh = Math.max(1, Math.round(t.h() * k));
        return new int[] { prX + (prS - dw) / 2, prY + (prS - dh) / 2, dw, dh };
    }

    private void setHotFromMouse(double mx, double my) {
        int[] r = previewRect();
        if (r == null) return;
        float fx = r[2] <= 1 ? 0f : (float) ((mx - r[0]) / (r[2] - 1)), fy = r[3] <= 1 ? 0f : (float) ((my - r[1]) / (r[3] - 1));
        CursorPngs.setHot(sel, Math.max(0f, Math.min(1f, fx)), Math.max(0f, Math.min(1f, fy)));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean dbl) {
        if (super.mouseClicked(e, dbl)) return true;
        int mx = (int) e.x(), my = (int) e.y();
        if (!sel.isEmpty() && Ui.in(mx, my, prX, prY, prS, prS)) { hotDrag = true; setHotFromMouse(e.x(), e.y()); return true; }
        if (Ui.in(mx, my, listX, listY, listW, listH)) { pressX = e.x(); pressY = e.y(); pressInList = true; dragging = false; return true; }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (hotDrag) { setHotFromMouse(e.x(), e.y()); return true; }
        if (pressInList) {
            if (!dragging && Math.abs(e.y() - pressY) + Math.abs(e.x() - pressX) > 4) dragging = true;
            if (dragging) { scrollTarget -= (float) dy; clampScroll(); scroll = scrollTarget; }
            return true;
        }
        return super.mouseDragged(e, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        boolean wasHot = hotDrag, wasList = pressInList, wasDrag = dragging;
        hotDrag = false; pressInList = false; dragging = false;
        if (wasHot) { CursorPngs.commit(); return true; }
        if (wasList && !wasDrag) {
            int mx = (int) e.x(), my = (int) e.y();
            int rowH = ch + gap;
            for (int i = 0; i < items.size(); i++) {
                int cx = listX + 4 + gap + (i % cols) * (cw + gap);
                int cy = listY + gap + (i / cols) * rowH - Math.round(scroll);
                if (Ui.in(mx, my, cx, cy, cw, ch) && Ui.in(mx, my, listX, listY, listW, listH)) {
                    AbstractWidget.playButtonClickSound(this.minecraft.getSoundManager());
                    String f = items.get(i);
                    if (f.equals(ADD)) { openFolder(); return true; }
                    sel = f;
                    String er = CursorPngs.errorOf(f);
                    if (!er.isEmpty()) say(f + ": " + er);
                    else { CursorPngs.use(f); say("Cursor: " + nice(f)); }
                    return true;
                }
            }
            return true;
        }
        return super.mouseReleased(e);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (Ui.in((int) mx, (int) my, listX, listY, listW, listH)) {
            scrollTarget -= (float) sy * 28f; clampScroll();
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public void onClose() { this.minecraft.gui.setScreen(parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
