package com.guirec;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Shown when you press "Save and Quit" / "Disconnect" while a recording is running.
 *  - "Okay"           = you stay in the world (go and walk around, as the message says).
 *  - "I already did"  = the world is left now (the pause-menu button that was pressed is run).
 */
public class LeaveWarnScreen extends UiScreen {
    private static final String TEXT = "Bro, go back to the places you visited while recording and walk around the world there for about a minute, then leave. "
            + "After that, go into the editor and delete that extra walking clip. "
            + "This will ensure all the remaining chunks around your recorded area load and save properly.";

    private final Runnable leave;

    public LeaveWarnScreen(Runnable leave) {
        super(Component.literal("Before you leave"));
        this.leave = leave;
    }

    @Override
    protected void init() {
        int w = Math.min(120, (this.width - 24) / 2), y = this.height / 2 + 40;
        addRenderableWidget(UiButton.builder(Component.literal("Okay"), b -> this.minecraft.gui.setScreen(null))
                .icon(Ui.Icon.CHECK).kind(UiButton.Kind.PRIMARY).bounds(this.width / 2 - w - 4, y, w, 20).build());
        addRenderableWidget(UiButton.builder(Component.literal("I already did"), b -> { this.minecraft.gui.setScreen(null); leave.run(); })
                .icon(Ui.Icon.BACK).kind(UiButton.Kind.DANGER).bounds(this.width / 2 + 4, y, w, 20).build());
    }

    private List<String> wrap(String s, int maxW) {
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : s.split(" ")) {
            String t = cur.length() == 0 ? word : cur + " " + word;
            if (Ui.tw(t) > maxW && cur.length() > 0) { lines.add(cur.toString()); cur = new StringBuilder(word); }
            else { cur = new StringBuilder(t); }
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int pw = Math.min(this.width - 16, 300);
        List<String> lines = wrap(TEXT, pw - 24);
        int ph = 44 + lines.size() * 11 + 34, px = (this.width - pw) / 2, py = this.height / 2 + 40 + 20 + 10 - ph;
        py = Math.max(8, py);
        Ui.panel(g, px, py, pw, ph, 6);
        Ui.center(g, "WAIT - BEFORE YOU LEAVE", this.width / 2, py + 10, Ui.GOLD);
        int y = py + 28;
        for (String l : lines) { Ui.text(g, l, px + 12, y, Ui.TEXT); y += 11; }
        super.extractRenderState(g, mx, my, delta);
    }

    @Override
    public void onClose() { this.minecraft.gui.setScreen(null); }

    @Override
    public boolean isPauseScreen() { return false; }
}
