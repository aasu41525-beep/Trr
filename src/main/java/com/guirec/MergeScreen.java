package com.guirec;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** v1.0.55: pick 2 or more replays (the order you click = the order in the new file) and join them into ONE replay in the Edited list. */
public class MergeScreen extends UiScreen {
    private final Screen parent;
    private final List<Path> picked = new ArrayList<>();
    private int page;
    private static volatile String msg = "";
    private static volatile boolean busy;
    private static final int PER = 5;

    public MergeScreen(Screen parent) {
        super(Component.literal("Merge replays"));
        this.parent = parent;
    }

    private List<Path> all() {
        List<Path> out = new ArrayList<>();
        try {
            Path base = this.minecraft.gameDirectory.toPath().resolve("guirec");
            for (String d : new String[]{"replays", "edited"}) {
                Path dir = base.resolve(d);
                if (Files.isDirectory(dir)) try (var s = Files.list(dir)) { s.filter(p -> p.toString().endsWith(".guirec")).forEach(out::add); }
            }
        } catch (Exception ignored) {}
        out.sort(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed());
        return out;
    }

    private static String nice(Path p) {
        String n = p.getFileName().toString().replace("replay_", "").replace(".guirec", "");
        try {
            int us = n.indexOf('_');
            long ms = Long.parseLong(us < 0 ? n : n.substring(0, us));
            String date = new java.text.SimpleDateFormat("MM-dd HH:mm").format(new java.util.Date(ms));
            return us < 0 ? date : date + " " + n.substring(us + 1);
        } catch (Exception e) { return n; }
    }

    @Override
    protected void init() {
        int cx = this.width / 2 - 120, y = 34;
        List<Path> all = all();
        int pages = Math.max(1, (all.size() + PER - 1) / PER);
        page = Math.max(0, Math.min(page, pages - 1));
        for (Path p : all.subList(page * PER, Math.min(all.size(), (page + 1) * PER))) {
            int idx = picked.indexOf(p);
            String label = (idx >= 0 ? "[" + (idx + 1) + "] " : "[ ] ") + nice(p);
            addRenderableWidget(UiButton.builder(Component.literal(label), b -> {
                if (picked.contains(p)) picked.remove(p); else picked.add(p);
                this.rebuildWidgets();
            }).bounds(cx, y, 240, 20).build());
            y += 22;
        }
        if (pages > 1) {
            addRenderableWidget(UiButton.builder(Component.literal("< Prev"), b -> { page--; this.rebuildWidgets(); }).bounds(cx, y, 76, 20).build()).active = page > 0;
            addRenderableWidget(UiButton.builder(Component.literal("Next >"), b -> { page++; this.rebuildWidgets(); }).bounds(cx + 164, y, 76, 20).build()).active = page < pages - 1;
        }
        y += 26;
        addRenderableWidget(UiButton.builder(Component.literal(busy ? "Merging..." : "Merge " + picked.size() + " replays"), b -> merge())
                .bounds(cx, y, 240, 20).build()).active = picked.size() >= 2 && !busy;
        addRenderableWidget(UiButton.builder(Component.literal("Back"), b -> onClose()).bounds(cx, this.height - 28, 240, 20).build());
    }

    private void merge() {
        if (busy || picked.size() < 2) return;
        busy = true; msg = "Merging...";
        final List<Path> src = new ArrayList<>(picked);
        final Path dir = this.minecraft.gameDirectory.toPath().resolve("guirec").resolve("edited");
        Thread t = new Thread(() -> {
            try {
                Path out = ReplayEdit.merge(src, dir);
                msg = "Done: " + out.getFileName() + "  (Replays menu > List: EDITED)";
            } catch (Throwable e) {
                e.printStackTrace();
                msg = "Merge failed: " + e.getMessage();
            } finally { busy = false; }
        }, "guirec-merge");
        t.setDaemon(true);
        t.start();
        picked.clear();
        this.rebuildWidgets();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        Ui.header(g, this.width, "MERGE REPLAYS", "Click replays in the order you want them (needs 2 or more).", 10);
        super.extractRenderState(g, mouseX, mouseY, delta);
        if (!msg.isEmpty()) {
            var m = Component.literal(msg).getVisualOrderText();
            g.text(this.font, m, this.width / 2 - this.font.width(m) / 2, this.height - 42, 0xFFFFD25A);
        }
    }

    @Override
    public void onClose() { this.minecraft.gui.setScreen(parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
