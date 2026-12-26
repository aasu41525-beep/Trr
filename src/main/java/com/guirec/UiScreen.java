package com.guirec;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Base of the mod's menus: animated night-city backdrop instead of the vanilla dirt / blur, optional themed header bar. */
public abstract class UiScreen extends Screen {
    protected UiScreen(Component title) { super(title); }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) { Ui.backdrop(g, this.width, this.height); }

    @Override
    public boolean isPauseScreen() { return false; }

    /** header bar (title + sub-line); call it BEFORE super.extractRenderState so the widgets stay on top */
    protected void header(GuiGraphicsExtractor g, String sub, int leftPad) { Ui.header(g, this.width, this.title.getString().toUpperCase(java.util.Locale.ROOT), sub, leftPad); }
}
