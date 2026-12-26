package com.guirec.mixin;

import com.guirec.LeaveWarnScreen;
import com.guirec.ReplayPlayer;
import com.guirec.ReplayRecorder;
import com.guirec.SkinScreen;
import com.guirec.Ui;
import com.guirec.UiButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;

/**
 * Pause menu: "Skins" button (skin / cape menu).
 * While a recording runs, "Save and Quit" / "Disconnect" first shows the walk-around warning (LeaveWarnScreen):
 * "Okay" stays in the world, "I already did" leaves.
 */
@Mixin(PauseScreen.class)
public abstract class PauseScreenMixin extends Screen {
    protected PauseScreenMixin(Component title) { super(title); }

    @Inject(method = "init()V", at = @At("TAIL"))
    private void guirec$buttons(CallbackInfo ci) {
        this.addRenderableWidget(UiButton.builder(Component.literal("Skins"),
                b -> this.minecraft.gui.setScreen(new SkinScreen(this))).icon(Ui.Icon.PERSON).bounds(this.width - 90, 6, 84, 20).build());
        try {
            if (!ReplayRecorder.isActive() || ReplayPlayer.isPlaying()) return;
            for (Object o : new ArrayList<Object>(this.children())) {
                if (!(o instanceof Button orig) || !guirec$isLeave(orig)) continue;
                this.removeWidget(orig);
                Button repl = Button.builder(orig.getMessage(), b -> {
                    if (!ReplayRecorder.isActive()) { guirec$run(orig); return; }
                    this.minecraft.gui.setScreen(new LeaveWarnScreen(() -> guirec$run(orig)));
                }).bounds(orig.getX(), orig.getY(), orig.getWidth(), orig.getHeight()).build();
                this.addRenderableWidget(repl);
            }
        } catch (Throwable ignored) {}   // the pause menu must always open, whatever changes in the game
    }

    private static boolean guirec$isLeave(AbstractWidget w) {
        try {
            Component m = w.getMessage();
            if (m.getContents() instanceof TranslatableContents tc) {
                String k = tc.getKey();
                if (k.equals("menu.returnToMenu") || k.equals("menu.disconnect")) return true;
            }
            String s = m.getString().toLowerCase(java.util.Locale.ROOT);
            return s.contains("save and quit") || s.equals("disconnect");
        } catch (Throwable t) { return false; }
    }

    /** presses the original vanilla button */
    private static void guirec$run(Button orig) {
        orig.onClick(new MouseButtonEvent(0, 0, new MouseButtonInfo(0, 0)), false);
    }
}
