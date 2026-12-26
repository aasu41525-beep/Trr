package com.guirec;

import net.minecraft.network.chat.Component;

/** v1.0.37: the "Start rec / Stop rec" button on the title screen, the world list and the server list. */
public final class RecButton {
    private RecButton() {}

    private static Component label() {
        return Component.literal(ReplayRecorder.isActive() ? "Stop rec" : "Start rec full");
    }

    public static UiButton make(int x, int y, int w) {
        // v1.0.54: in a replay the button looks like it did in the recording ("Stop rec" while it was recording); the recorded click on it only changes the label
        return UiButton.builder(ReplayPlayer.isPlaying() ? Component.literal("Stop rec") : label(), b -> {
            if (ReplayPlayer.isPlaying()) { b.setMessage(Component.literal("Start rec full")); return; }
            if (ReplayRecorder.isActive()) ReplayRecorder.stop();
            else ReplayRecorder.manualStart();
            b.setMessage(label());
        }).icon(Ui.Icon.REC).kind(UiButton.Kind.PRIMARY).bounds(x, y, w, 20).build();
    }
}
