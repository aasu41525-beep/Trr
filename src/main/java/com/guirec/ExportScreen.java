package com.guirec;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;

/** Opens when "Export" is clicked: quality (output height) + FPS slider (1..120, like the FOV slider) + far-entities slider, then Start. */
public class ExportScreen extends UiScreen {
    private static final int[] HEIGHTS = {720, 1080, 1440, 2160, 4320, 0};
    private static final String[] NAMES = {"720p (1K)", "1080p (Full HD)", "1440p (2K)", "2160p (4K)", "4320p (8K - very heavy)", "Original (game window size)"};
    private final Screen parent;
    private final Path replay;
    private int top;

    public ExportScreen(Screen parent, Path replay) {
        super(Component.literal("Export video"));
        this.parent = parent;
        this.replay = replay;
    }

    private static int idx() {
        for (int i = 0; i < HEIGHTS.length; i++) if (HEIGHTS[i] == ReplayExport.height) return i;
        return 1;
    }

    private static Component trLabel() { return Component.literal("Sharp render: " + (ReplayExport.trueRes ? "ON" : "OFF")); }

    private static Component ratioLabel() { return Component.literal("Ratio: " + (ReplayExport.ratio169 ? "16:9 (PC)" : "Screen")); }

    private static Component camLabel() { return Component.literal("Camera: " + (ReplayPlayer.exactCam ? "EXACT (as recorded)" : "SMOOTH")); }

    private Component qualityLabel() { return Component.literal("Quality: " + NAMES[idx()]); }

    @Override
    protected void init() {
        if (!ReplayPlayer.isPlaying()) ReplayPlayer.status = "";
        int rh = this.height < 270 ? 20 : 22;
        int cx = this.width / 2 - 120, y;
        top = Math.max(32, (this.height - (10 * rh + 6)) / 2 + 10);
        y = top;
        if (FarChunks.isEnabled()) ReplayExport.renderDist = Math.max(2, Math.min(64, FarChunks.near()));   // same value as the "Loaded" slider
        else if (ReplayExport.renderDist <= 0) ReplayExport.renderDist = Math.max(2, Math.min(64, this.minecraft.options.renderDistance().get()));
        addRenderableWidget(UiButton.builder(qualityLabel(), b -> {
            ReplayExport.height = HEIGHTS[(idx() + 1) % HEIGHTS.length];
            b.setMessage(qualityLabel());
        }).bounds(cx, y, 240, 20).build());
        y += rh;
        addRenderableWidget(new FpsSlider(cx, y, 240));
        y += rh;
        addRenderableWidget(new BlurSlider(cx, y, 240));
        y += rh;
        addRenderableWidget(new RenderSlider(cx, y, 240));
        y += rh;
        addRenderableWidget(new EntitySlider(cx, y, 240));
        y += rh;
        addRenderableWidget(new VolumeSlider(cx, y, 118, false));
        addRenderableWidget(new VolumeSlider(cx + 122, y, 118, true));
        y += rh;
        addRenderableWidget(UiButton.builder(trLabel(), b -> { ReplayExport.trueRes = !ReplayExport.trueRes; b.setMessage(trLabel()); }).bounds(cx, y, 118, 20).build());
        addRenderableWidget(UiButton.builder(ratioLabel(), b -> { ReplayExport.ratio169 = !ReplayExport.ratio169; FarChunks.save(); b.setMessage(ratioLabel()); }).bounds(cx + 122, y, 118, 20).build());
        y += rh;
        addRenderableWidget(UiButton.builder(camLabel(), b -> { ReplayPlayer.setExactCam(!ReplayPlayer.exactCam); b.setMessage(camLabel()); }).bounds(cx, y, 240, 20).build());
        y += rh;
        addRenderableWidget(UiButton.builder(Component.literal("Mods on / off (fps-boost mods)..."), b -> this.minecraft.gui.setScreen(new ModsScreen(this)))
                .bounds(cx, y, 240, 20).build());
        y += rh + 6;
        addRenderableWidget(UiButton.builder(Component.literal("Start export"), b -> {
            ReplayPlayer.cleanupStale(this.minecraft);
            ReplayExport.start(this.minecraft, replay);
            if (ReplayPlayer.isPlaying()) this.minecraft.gui.setScreen(null);   // v1.0.28: on a failure stay here, the reason is shown on top
        }).bounds(cx, y, 118, 20).build());
        addRenderableWidget(UiButton.builder(Component.literal("Back"), b -> onClose()).bounds(cx + 122, y, 118, 20).build());
    }

    /** 2..64 chunks: render distance used only while exporting (your own setting is put back afterwards). */
    private static final class RenderSlider extends UiSlider {
        RenderSlider(int x, int y, int w) {
            super(x, y, w, 20, Component.empty(), (Math.max(2, Math.min(64, ReplayExport.renderDist)) - 2) / 62.0);
            updateMessage();
        }
        private int val() { return 2 + (int) Math.round(this.value * 62); }
        @Override protected void updateMessage() { setMessage(Component.literal("Render distance: " + val() + " chunks")); }
        @Override protected void applyValue() { ReplayExport.renderDist = val(); if (FarChunks.isEnabled()) { FarChunks.setNear(val()); FarChunks.save(); } }
    }

    /** Far entities: 1.0 (off) .. 5.0 = how much farther than normal mobs / players are drawn (higher = heavier for the device). */
    public static final class EntitySlider extends UiSlider {
        public EntitySlider(int x, int y, int w) {
            super(x, y, w, 20, Component.empty(), (Math.max(1.0, Math.min(5.0, ReplayPlayer.farEntityScale)) - 1.0) / 4.0);
            updateMessage();
        }
        private double val() { return 1.0 + Math.round(this.value * 40) / 10.0; }
        @Override protected void updateMessage() {
            double v = val();
            setMessage(Component.literal("Far entities: " + (v <= 1.0 ? "OFF (x1.0)" : "x" + String.format(java.util.Locale.ROOT, "%.1f", v))));
        }
        @Override protected void applyValue() { ReplayPlayer.setFarEntityScale(val()); FarChunks.save(); }
    }

    /** Motion blur: 1 (off) .. 8 sub-frames rendered for every video frame and averaged (8 = 8x slower export). */
    private static final class BlurSlider extends UiSlider {
        BlurSlider(int x, int y, int w) {
            super(x, y, w, 20, Component.empty(), (Math.max(1, Math.min(8, ReplayExport.blur)) - 1) / 7.0);
            updateMessage();
        }
        private int val() { return 1 + (int) Math.round(this.value * 7); }
        @Override protected void updateMessage() { int v = val(); setMessage(Component.literal(v <= 1 ? "Motion blur: OFF" : "Motion blur: " + v + " sub-frames (" + v + "x slower)")); }
        @Override protected void applyValue() { ReplayExport.blur = val(); FarChunks.save(); }
    }

    /** 1..120 fps slider. */
    private static final class FpsSlider extends UiSlider {
        FpsSlider(int x, int y, int w) {
            super(x, y, w, 20, Component.empty(), (Math.max(1, Math.min(120, ReplayExport.fps)) - 1) / 119.0);
            updateMessage();
        }
        private int val() { return 1 + (int) Math.round(this.value * 119); }
        @Override protected void updateMessage() { setMessage(Component.literal("FPS: " + val())); }
        @Override protected void applyValue() { ReplayExport.fps = val(); }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        Ui.header(g, this.width, "EXPORT VIDEO", !ReplayPlayer.status.isEmpty() ? ReplayPlayer.status : "Higher fps / quality / distance / far entities / motion blur = slower export.", 10);
        super.extractRenderState(g, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() { this.minecraft.gui.setScreen(parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
