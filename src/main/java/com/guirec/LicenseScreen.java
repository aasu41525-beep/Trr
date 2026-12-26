package com.guirec;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Opened with the F6 key (see GuiRecMod). Buyer pastes their key here once. */
public class LicenseScreen extends Screen {
    private final Screen parent;
    private EditBox box;

    public LicenseScreen(Screen parent) { super(Component.literal("License")); this.parent = parent; }

    @Override
    protected void init() {
        box = new EditBox(this.font, this.width / 2 - 100, this.height / 2 - 30, 200, 20, Component.literal("key"));
        box.setValue(License.savedKey(this.minecraft));
        box.setMaxLength(32);
        addRenderableWidget(box);
        addRenderableWidget(UiButton.builder(Component.literal("Activate"), b -> License.activate(this.minecraft, box.getValue()))
                .bounds(this.width / 2 - 100, this.height / 2, 200, 20).build());
        addRenderableWidget(UiButton.builder(Component.literal("Close"), b -> this.minecraft.gui.setScreen(parent))
                .bounds(this.width / 2 - 100, this.height / 2 + 26, 200, 20).build());
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) { Ui.backdrop(g, this.width, this.height); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        Ui.center(g, "Enter your license key", this.width / 2, this.height / 2 - 50, 0xFFFFFFFF);
        String s = License.activated ? "Activated" : License.status;
        Ui.center(g, s, this.width / 2, this.height / 2 + 54, License.activated ? 0xFF55FF55 : 0xFFFFFF55);
    }

    @Override public boolean isPauseScreen() { return false; }
}
