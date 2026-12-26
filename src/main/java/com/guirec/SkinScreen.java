package com.guirec;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * v1.1.0 Skins & capes: every skin is a CARD with a real 3D player model standing on a little stage (it follows your mouse).
 * Click a card = wear that skin. The right panel shows the worn skin big (drag it to turn it) + model / cape / add-skin controls.
 * The list scrolls with the mouse wheel or by dragging (phone).
 */
public class SkinScreen extends Screen {
    private final Screen parent;
    private String msg = "";
    private long msgAt;

    // 3D models (made once, shared by every card)
    private Model.Simple wide, slim;
    private Supplier<PlayerSkin> account;

    // layout
    private int listX, listY, listW, listH, cols, cw, ch, gap = 6, sideX, sideW, heroH, contentH;
    private List<String> items = new ArrayList<>();
    private float scroll, scrollTarget;
    private boolean revealed;

    // input state
    private double pressX, pressY;
    private boolean pressInList, dragging, heroDrag;
    private float heroYaw = 24;

    private final Ui.Anim anim = new Ui.Anim();
    private final Map<String, Float> yaws = new HashMap<>();

    public SkinScreen(Screen parent) {
        super(Component.literal("Skins & capes"));
        this.parent = parent;
    }

    private static final String ADD = "\u0000add";

    private static String modelName() { return CustomSkins.model == 1 ? "Classic" : CustomSkins.model == 2 ? "Slim" : "Auto"; }

    private void say(String s) { msg = s; msgAt = System.currentTimeMillis(); }

    // ------------------------------------------------------------------ layout / widgets
    @Override
    protected void init() {
        if (account == null) {
            try { account = this.minecraft.getSkinManager().createLookup(this.minecraft.getGameProfile(), false); } catch (Throwable ignored) {}
        }
        items = new ArrayList<>();
        items.add("");                                   // "" = account skin
        items.addAll(CustomSkins.list());
        items.add(ADD);

        final int pad = 8, top = 34;
        sideW = this.width >= 330 ? 136 : 0;
        listX = pad; listY = top + 2;
        listW = this.width - pad * 2 - (sideW > 0 ? sideW + pad : 0);
        int bottomBar = sideW > 0 ? 0 : 30;
        listH = this.height - listY - pad - bottomBar;
        cols = Math.max(1, (listW - 8 - gap) / (64 + gap));
        cw = (listW - 8 - gap * (cols + 1)) / cols;
        ch = Math.max(88, Math.min(128, Math.round(cw * 1.7f)));
        ch = Math.min(ch, Math.max(70, listH - gap * 2));
        int rows = (items.size() + cols - 1) / cols;
        contentH = rows * (ch + gap) + gap;
        clampScroll();

        // header buttons
        addRenderableWidget(UiButton.builder(Component.literal(""), b -> onClose()).icon(Ui.Icon.BACK).bounds(6, 4, 22, 22).build());
        addRenderableWidget(UiButton.builder(Component.literal(""), b -> { CustomSkins.forgetCache(); say("Folder read again."); rebuildWidgets(); })
                .icon(Ui.Icon.REFRESH).bounds(this.width - 28, 4, 22, 22).build());

        if (sideW > 0) {
            sideX = this.width - sideW - pad;
            int doneY = this.height - pad - 20, addY = doneY - 22, capeY = addY - 22, segY = capeY - 22;
            heroH = segY - 14 - listY;
            if (heroH < 70) heroH = 0;
            int sw = (sideW - 8) / 3;
            for (int i = 0; i < 3; i++) {
                final int m = i;
                addRenderableWidget(UiButton.builder(Component.literal(i == 0 ? "Auto" : i == 1 ? "Classic" : "Slim"), b -> { CustomSkins.model = m; CustomSkins.save(); rebuildWidgets(); })
                        .kind(CustomSkins.model == i ? UiButton.Kind.ON : UiButton.Kind.NORMAL).bounds(sideX + 4 + i * sw, segY, sw - 2, 18).build());
            }
            addRenderableWidget(UiButton.builder(Component.literal("Cape: " + (CustomSkins.cape ? "ON" : "OFF")), b -> { CustomSkins.toggleCape(); rebuildWidgets(); })
                    .icon(Ui.Icon.CAPE).kind(CustomSkins.cape ? UiButton.Kind.ON : UiButton.Kind.NORMAL).bounds(sideX + 4, capeY, sideW - 8, 18).build());
            addRenderableWidget(UiButton.builder(Component.literal("Add skin"), b -> openFolder()).icon(Ui.Icon.PLUS).bounds(sideX + 4, addY, sideW - 8, 18).build());
            addRenderableWidget(UiButton.builder(Component.literal("Done"), b -> onClose()).icon(Ui.Icon.CHECK).kind(UiButton.Kind.PRIMARY).bounds(sideX + 4, doneY, sideW - 8, 20).build());
        } else {
            heroH = 0;
            int y = this.height - 26, x = pad, avail = this.width - pad * 2, g2 = 4;
            int wModel = avail * 30 / 100, wCape = avail * 26 / 100, wAdd = 24, wDone = avail - wModel - wCape - wAdd - g2 * 3;
            addRenderableWidget(UiButton.builder(Component.literal("Model: " + modelName()), b -> { CustomSkins.cycleModel(); rebuildWidgets(); })
                    .icon(Ui.Icon.PERSON).bounds(x, y, wModel, 20).build());
            addRenderableWidget(UiButton.builder(Component.literal("Cape: " + (CustomSkins.cape ? "ON" : "OFF")), b -> { CustomSkins.toggleCape(); rebuildWidgets(); })
                    .icon(Ui.Icon.CAPE).kind(CustomSkins.cape ? UiButton.Kind.ON : UiButton.Kind.NORMAL).bounds(x + wModel + g2, y, wCape, 20).build());
            addRenderableWidget(UiButton.builder(Component.literal(""), b -> openFolder()).icon(Ui.Icon.PLUS).bounds(x + wModel + wCape + g2 * 2, y, wAdd, 20).build());
            addRenderableWidget(UiButton.builder(Component.literal("Done"), b -> onClose()).icon(Ui.Icon.CHECK).kind(UiButton.Kind.PRIMARY)
                    .bounds(x + wModel + wCape + wAdd + g2 * 3, y, wDone, 20).build());
        }
        if (!revealed) {                                  // first open: scroll so the worn skin is in view
            revealed = true;
            int idx = Math.max(0, items.indexOf(CustomSkins.selected));
            int row = idx / cols;
            scrollTarget = Math.max(0, row * (ch + gap) - (listH - ch) / 2f);
            clampScroll();
            scroll = scrollTarget;
        }
    }

    private void openFolder() {
        try {
            java.nio.file.Files.createDirectories(CustomSkins.dir());
            com.mojang.blaze3d.Blaze3D.openPath(CustomSkins.dir());
            say("Folder opened. Put 64x64 .png skins in it, then press refresh.");
        } catch (Throwable t) { say("Could not open the folder: " + t.getClass().getSimpleName() + "  (guirec/skins)"); }
    }

    private float maxScroll() { return Math.max(0, contentH - listH); }
    private void clampScroll() { scrollTarget = Math.max(0, Math.min(maxScroll(), scrollTarget)); }

    // ------------------------------------------------------------------ models
    private void ensureModels() {
        if (wide != null) return;
        EntityModelSet ems = this.minecraft.getEntityModels();
        wide = new Model.Simple(ems.bakeLayer(ModelLayers.PLAYER), RenderTypes::entityTranslucent);
        slim = new Model.Simple(ems.bakeLayer(ModelLayers.PLAYER_SLIM), RenderTypes::entityTranslucent);
    }

    private PlayerSkin accountSkin() {
        try { if (account != null) return account.get(); } catch (Throwable ignored) {}
        return net.minecraft.client.resources.DefaultPlayerSkin.getDefaultSkin();
    }

    /** the 3D player on a stage inside the rectangle (x, y, w, h) */
    private void drawModel(GuiGraphicsExtractor g, String file, int x, int y, int w, int h, float yaw) {
        ensureModels();
        Identifier tex; boolean isSlim;
        if (file.isEmpty()) {
            PlayerSkin s = accountSkin();
            tex = s.body().texturePath();
            isSlim = s.model() == PlayerModelType.SLIM;
        } else {
            tex = CustomSkins.previewTexture(file);
            isSlim = CustomSkins.previewSlim(file);
        }
        if (tex == null) {
            Ui.big(g, "!", x + w / 2 - 3, y + h / 2 - 22, Ui.RED, 3f);
            String e = Ui.fit(CustomSkins.errorOf(file), w - 6);
            Ui.center(g, e.isEmpty() ? "can't load" : e, x + w / 2, y + h / 2 + 6, Ui.RED);
            return;
        }
        float scale = 0.97f * h / 2.125f;
        g.skin(isSlim ? slim : wide, tex, scale, -4f, yaw, -1.0625f, x, y, x + w, y + h);
    }

    /** stage: soft light pillar + a glowing floor disc under the character */
    private void stage(GuiGraphicsExtractor g, int x, int y, int w, int h, int accent, float lit) {
        int fy = y + h - 5;
        g.fillGradient(x + w / 5, y + 3, x + w * 4 / 5, fy, 0x00000000, Ui.alpha(accent, 0.10f + 0.16f * lit));
        Ui.rrect(g, x + w / 6, fy, w * 4 / 6, 5, 2, Ui.alpha(accent, 0.18f + 0.25f * lit));
        Ui.rrect(g, x + w / 4, fy + 1, w / 2, 2, 1, Ui.alpha(Ui.WHITE, 0.25f + 0.35f * lit));
    }

    // ------------------------------------------------------------------ render
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) { Ui.backdrop(g, this.width, this.height); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.2f) scroll = scrollTarget;
        float t = Ui.time();

        boolean fresh = System.currentTimeMillis() - msgAt < 4500 && !msg.isEmpty();
        String sub = !CustomSkins.error.isEmpty() ? CustomSkins.error : fresh ? msg : "Click a card to wear it. Only on your screen and in replays.";
        Ui.header(g, this.width, "SKINS & CAPES", sub, 34);

        // ---- card list
        Ui.panel(g, listX, listY, listW, listH, 5);
        g.enableScissor(listX + 1, listY + 1, listX + listW - 1, listY + listH - 1);
        boolean overList = Ui.in(mx, my, listX, listY, listW, listH) && !dragging;
        int rowH = ch + gap;
        for (int i = 0; i < items.size(); i++) {
            int col = i % cols, row = i / cols;
            int cx = listX + 4 + gap + col * (cw + gap);
            int cy = listY + gap + row * rowH - Math.round(scroll);
            if (cy + ch + 4 < listY || cy - 4 > listY + listH) continue;
            String f = items.get(i);
            boolean hov = overList && Ui.in(mx, my, cx, cy, cw, ch);
            float hv = anim.to(f, hov);
            int lift = -Math.round(hv * 2);
            if (f.equals(ADD)) { drawAddCard(g, cx, cy + lift, hv); continue; }
            boolean sel = f.equals(CustomSkins.selected);
            int accent = sel ? Ui.PINK : Ui.CYAN;
            Ui.card(g, cx, cy + lift, cw, ch, hv, sel, accent);
            int mh = ch - 30;
            stage(g, cx, cy + lift + 4, cw, mh, accent, sel ? 1f : hv);
            // the character: sways on its own, turns to look at your mouse when you hover it
            float target = hov ? 24 + Math.max(-70, Math.min(70, (mx - (cx + cw / 2f)) * 1.3f)) : 24 + 16 * (float) Math.sin(t * 0.8f + i * 0.9f);
            float yaw = yaws.getOrDefault(f, 24f);
            yaw += (target - yaw) * 0.18f;
            yaws.put(f, yaw);
            drawModel(g, f, cx + 3, cy + lift + 6, cw - 6, mh - 4, yaw);

            // label
            String name = f.isEmpty() ? "Account skin" : (f.toLowerCase(java.util.Locale.ROOT).endsWith(".png") ? f.substring(0, f.length() - 4) : f);
            int ly = cy + lift + ch - 22;
            Ui.center(g, Ui.fit(name, cw - 8), cx + cw / 2, ly, sel ? Ui.WHITE : Ui.TEXT);
            String tag = f.isEmpty() ? (accountSkin().model() == PlayerModelType.SLIM ? "your real skin  •  slim" : "your real skin") : (CustomSkins.previewSlim(f) ? "slim arms" : "classic");
            Ui.center(g, Ui.fit(tag, cw - 6), cx + cw / 2, ly + 10, sel ? Ui.mix(Ui.PINK, Ui.WHITE, 0.45f) : Ui.DIM);
            if (f.isEmpty()) Ui.icon(g, Ui.Icon.STAR, cx + 4, cy + lift + 4, 9, Ui.GOLD);
            if (sel) {
                Ui.rrect(g, cx + cw - 15, cy + lift + 4, 11, 11, 5, Ui.GREEN);
                Ui.icon(g, Ui.Icon.CHECK, cx + cw - 14, cy + lift + 5, 9, 0xFF06140D);
            }
        }
        g.disableScissor();
        Ui.scrollbar(g, listX + listW - 5, listY + 3, listH - 6, scroll, maxScroll(), listH, contentH);
        // fade the list edges so cards slide under the frame nicely
        if (scroll > 1) g.fillGradient(listX + 1, listY + 1, listX + listW - 1, listY + 9, 0xCC130C22, 0x00130C22);
        if (scroll < maxScroll() - 1) g.fillGradient(listX + 1, listY + listH - 9, listX + listW - 1, listY + listH - 1, 0x00130C22, 0xCC130C22);

        // ---- hero preview of the worn skin
        if (sideW > 0) {
            Ui.panel(g, sideX, listY, sideW, this.height - 8 - listY, 5);
            if (heroH > 0) {
                String w = CustomSkins.selected;
                Ui.text(g, "WEARING", sideX + 8, listY + 6, Ui.MUTED);
                String hn = w.isEmpty() ? "Account skin" : Ui.fit(w.replaceAll("(?i)\\.png$", ""), sideW - 16);
                Ui.right(g, Ui.fit(hn, sideW - 62), sideX + sideW - 8, listY + 6, Ui.WHITE);
                int hx = sideX + 6, hy = listY + 18, hw = sideW - 12, hh = heroH - 30;
                stage(g, hx, hy, hw, hh, Ui.PINK, 1f);
                float sway = heroDrag ? 0f : 14f * (float) Math.sin(t * 0.7f);
                drawModel(g, w, hx, hy + 2, hw, hh - 4, heroYaw + sway);
                Ui.center(g, heroDrag ? "..." : "drag to turn", sideX + sideW / 2, listY + heroH - 9, Ui.DIM);
            }
            int segY = this.height - 8 - 20 - 22 * 3;
            Ui.text(g, "ARMS", sideX + 8, segY - 9, Ui.MUTED);
        }
        super.extractRenderState(g, mx, my, delta);
    }

    private void drawAddCard(GuiGraphicsExtractor g, int x, int y, float hv) {
        Ui.rrect(g, x, y, cw, ch, 5, Ui.alpha(Ui.CARD, 0.55f));
        // dashed border
        int c = Ui.mix(Ui.STROKE_HI, Ui.PINK, hv);
        for (int i = 0; i < cw; i += 6) { g.fill(x + i, y, Math.min(x + cw, x + i + 3), y + 1, c); g.fill(x + i, y + ch - 1, Math.min(x + cw, x + i + 3), y + ch, c); }
        for (int i = 0; i < ch; i += 6) { g.fill(x, y + i, x + 1, Math.min(y + ch, y + i + 3), c); g.fill(x + cw - 1, y + i, x + cw, Math.min(y + ch, y + i + 3), c); }
        int s = 20;
        Ui.icon(g, Ui.Icon.PLUS, x + cw / 2 - s / 2, y + ch / 2 - 16, s, Ui.mix(Ui.MUTED, Ui.PINK, hv));
        Ui.center(g, "Add skin", x + cw / 2, y + ch / 2 + 8, Ui.mix(Ui.TEXT, Ui.WHITE, hv));
        Ui.center(g, "64x64 .png", x + cw / 2, y + ch / 2 + 19, Ui.DIM);
    }

    // ------------------------------------------------------------------ input
    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean dbl) {
        if (super.mouseClicked(e, dbl)) return true;
        int mx = (int) e.x(), my = (int) e.y();
        if (Ui.in(mx, my, listX, listY, listW, listH)) { pressX = e.x(); pressY = e.y(); pressInList = true; dragging = false; return true; }
        if (sideW > 0 && heroH > 0 && Ui.in(mx, my, sideX + 6, listY + 18, sideW - 12, heroH - 30)) { heroDrag = true; return true; }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (heroDrag) { heroYaw += (float) dx * 2.2f; return true; }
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
        pressInList = false; dragging = false; heroDrag = false;
        if (wasList && !wasDrag) {
            int mx = (int) e.x(), my = (int) e.y();
            int rowH = ch + gap;
            for (int i = 0; i < items.size(); i++) {
                int cx = listX + 4 + gap + (i % cols) * (cw + gap);
                int cy = listY + gap + (i / cols) * rowH - Math.round(scroll);
                if (Ui.in(mx, my, cx, cy, cw, ch) && Ui.in(mx, my, listX, listY, listW, listH)) {
                    AbstractWidget.playButtonClickSound(this.minecraft.getSoundManager());
                    String f = items.get(i);
                    if (f.equals(ADD)) openFolder();
                    else { CustomSkins.select(f); say(f.isEmpty() ? "Wearing your account skin." : "Wearing " + f); }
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
