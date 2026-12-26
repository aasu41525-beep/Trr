package com.guirec;

import net.minecraft.network.chat.Component;

/** v1.1.3: "Game sound" / "Music" volume (0..100%) of replays and exported videos. */
public final class VolumeSlider extends UiSlider {
    private final boolean music;

    public VolumeSlider(int x, int y, int w, boolean music) {
        super(x, y, w, 20, Component.empty(), (music ? FarChunks.musicVolume : FarChunks.gameVolume) / 100.0);
        this.music = music;
        updateMessage();
    }

    private int val() { return (int) Math.round(this.value * 100); }
    @Override protected void updateMessage() { setMessage(Component.literal((music ? "Music: " : "Game sound: ") + val() + "%")); }
    @Override protected void applyValue() {
        if (music) FarChunks.musicVolume = val(); else FarChunks.gameVolume = val();
        FarChunks.save();
    }
}
