package com.guirec;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/** v1.1.0: all recorder / replay settings as a grid of tiles (they used to be squeezed around the replay list). */
public class RecSettingsScreen extends UiScreen {
    private final Screen parent;

    public RecSettingsScreen(Screen parent) {
        super(Component.literal("Recorder settings"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        final int pad = 8, gap = 5, top = 38;
        int cols = this.width >= 520 ? 3 : 2;
        int colW = (this.width - pad * 2 - gap * (cols - 1)) / cols;
        List<net.minecraft.client.gui.components.AbstractWidget> tiles = new ArrayList<>();

        tiles.add(UiButton.builder(Component.literal("Auto-record: " + (ReplayRecorder.autoRecord ? "ON" : "OFF")), b -> {
            ReplayRecorder.autoRecord = !ReplayRecorder.autoRecord;
            if (ReplayRecorder.autoRecord) ReplayRecorder.armed = false;
            FarChunks.save();
            this.rebuildWidgets();
        }).icon(Ui.Icon.REC).kind(ReplayRecorder.autoRecord ? UiButton.Kind.ON : UiButton.Kind.NORMAL).bounds(0, 0, colW, 20).build());
        if (!ReplayRecorder.autoRecord) {
            tiles.add(UiButton.builder(startLabel(), b -> {
                if (ReplayRecorder.isActive()) ReplayRecorder.stop();
                else ReplayRecorder.armed = !ReplayRecorder.armed;
                FarChunks.resend();
                this.rebuildWidgets();
            }).icon(ReplayRecorder.isActive() ? Ui.Icon.STOP : Ui.Icon.REC).kind(ReplayRecorder.isActive() ? UiButton.Kind.DANGER : UiButton.Kind.NORMAL).bounds(0, 0, colW, 20).build());
        }
        tiles.add(UiButton.builder(Component.literal("Far record: " + (FarChunks.isEnabled() ? "ON" : "OFF")), b -> {
            FarChunks.setEnabled(!FarChunks.isEnabled());
            this.rebuildWidgets();
        }).icon(Ui.Icon.MOUNTAIN).kind(FarChunks.isEnabled() ? UiButton.Kind.ON : UiButton.Kind.NORMAL).bounds(0, 0, colW, 20).build());
        tiles.add(new ChunkSlider(0, 0, colW, "Sent", FarChunks.view(), FarChunks::setView));
        tiles.add(new ChunkSlider(0, 0, colW, "Loaded", FarChunks.near(), FarChunks::setNear));
        tiles.add(new ExportScreen.EntitySlider(0, 0, colW));
        tiles.add(new CursorSlider(0, 0, colW));
        tiles.add(new VolumeSlider(0, 0, colW, false));
        tiles.add(new VolumeSlider(0, 0, colW, true));
        tiles.add(UiButton.builder(Component.literal("Replay mouse: " + (FarChunks.replayCursor ? "ON" : "OFF")), b -> {
            FarChunks.replayCursor = !FarChunks.replayCursor;
            FarChunks.save();
            this.rebuildWidgets();
        }).icon(Ui.Icon.CURSOR).kind(FarChunks.replayCursor ? UiButton.Kind.ON : UiButton.Kind.NORMAL).bounds(0, 0, colW, 20).build());
        tiles.add(UiButton.builder(Component.literal("Scoreboard: " + (FarChunks.replayScoreboard ? "ON" : "OFF")), b -> {
            FarChunks.replayScoreboard = !FarChunks.replayScoreboard;
            FarChunks.save();
            this.rebuildWidgets();
        }).kind(FarChunks.replayScoreboard ? UiButton.Kind.ON : UiButton.Kind.NORMAL).bounds(0, 0, colW, 20).build());
        tiles.add(UiButton.builder(cursorLabel(), b -> { CursorStyle.cycle(); b.setMessage(cursorLabel()); }).icon(Ui.Icon.CURSOR).bounds(0, 0, colW, 20).build());
        tiles.add(UiButton.builder(Component.literal("Edit cursor (pixels)"), b -> this.minecraft.gui.setScreen(new CursorEditorScreen(this))).icon(Ui.Icon.PENCIL).bounds(0, 0, colW, 20).build());
        tiles.add(UiButton.builder(Component.literal("Cursor PNGs (up to 1024)"), b -> this.minecraft.gui.setScreen(new CursorPngScreen(this))).icon(Ui.Icon.FOLDER).bounds(0, 0, colW, 20).build());
        tiles.add(UiButton.builder(Component.literal("Merge replays..."), b -> this.minecraft.gui.setScreen(new MergeScreen(this))).icon(Ui.Icon.MERGE).bounds(0, 0, colW, 20).build());
        tiles.add(UiButton.builder(Component.literal("Skins & capes"), b -> this.minecraft.gui.setScreen(new SkinScreen(this))).icon(Ui.Icon.PERSON).bounds(0, 0, colW, 20).build());

        int rows = (tiles.size() + cols - 1) / cols;
        int rowH = Math.max(21, Math.min(28, (this.height - top - 56) / rows));
        for (int i = 0; i < tiles.size(); i++) {
            var w = tiles.get(i);
            w.setX(pad + (i % cols) * (colW + gap));
            w.setY(top + (i / cols) * rowH);
            addRenderableWidget(w);
        }
        addRenderableWidget(UiButton.builder(Component.literal(""), b -> onClose()).icon(Ui.Icon.BACK).bounds(6, 4, 22, 22).build());
        addRenderableWidget(UiButton.builder(Component.literal("Done"), b -> onClose()).icon(Ui.Icon.CHECK).kind(UiButton.Kind.PRIMARY)
                .bounds(this.width / 2 - 70, this.height - 28, 140, 20).build());
    }

    private Component startLabel() {
        if (ReplayRecorder.isActive()) return Component.literal("Stop rec (recording now)");
        if (ReplayRecorder.armed) return Component.literal("Armed: next world join");
        return Component.literal("Start rec (next world join)");
    }

    private static Component cursorLabel() { return Component.literal("Cursor: " + CursorStyle.label(CursorStyle.selected)); }

    /** 4..32 px: height of the replay's mouse arrow (default 8). */
    private static final class CursorSlider extends UiSlider {
        CursorSlider(int x, int y, int w) {
            super(x, y, w, 20, Component.empty(), (Math.max(4, Math.min(32, FarChunks.cursorSize)) - 4) / 28.0);
            updateMessage();
        }
        private int val() { return 4 + (int) Math.round(this.value * 28); }
        @Override protected void updateMessage() { setMessage(Component.literal("Cursor size: " + val())); }
        @Override protected void applyValue() { FarChunks.setCursorSize(val()); }
    }

    /** 1..64 chunk slider (like the FOV slider). */
    private static final class ChunkSlider extends UiSlider {
        private final String label;
        private final IntConsumer set;
        ChunkSlider(int x, int y, int w, String label, int cur, IntConsumer set) {
            super(x, y, w, 20, Component.empty(), (Math.max(1, Math.min(64, cur)) - 1) / 63.0);
            this.label = label; this.set = set;
            updateMessage();
        }
        private int val() { return 1 + (int) Math.round(this.value * 63); }
        @Override protected void updateMessage() { if (label != null) setMessage(Component.literal(label + ": " + val() + " chunks")); }
        @Override protected void applyValue() { set.accept(val()); }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        header(g, "Sent = chunks saved while recording.  Loaded = chunks kept live / in the replay.", 34);
        if (ReplayRecorder.isActive())
            Ui.center(g, String.format("RECORDING  %d packets, %d frames, %.2f MB   |   server sent %d chunks, farthest %d (Sent = %d)",
                    ReplayRecorder.packets, ReplayRecorder.states, ReplayRecorder.fileSize() / 1048576.0, FarChunks.recChunks, FarChunks.recFarthest, FarChunks.view()),
                    this.width / 2, this.height - 42, Ui.RED);
        super.extractRenderState(g, mx, my, delta);
    }

    @Override
    public void onClose() { FarChunks.save(); this.minecraft.gui.setScreen(parent); }
}
