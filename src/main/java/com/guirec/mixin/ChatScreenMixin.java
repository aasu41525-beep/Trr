package com.guirec.mixin;

import com.guirec.ChatAccess;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChatScreen.class)
public class ChatScreenMixin implements ChatAccess {
    @Shadow protected EditBox input;

    // in a replay the chat box starts empty: an old unsent text (draft) must not sit under the recorded typing
    @Inject(method = "init", at = @At("TAIL"), require = 0)
    private void guirec$noDraft(CallbackInfo ci) {
        if (com.guirec.ReplayPlayer.isPlaying() && input != null) input.setValue(input.getValue().startsWith("/") ? "/" : "");
    }

    @Override
    public String guirec$getText() { return input == null ? "" : input.getValue(); }

    @Override
    public void guirec$setText(String s) { if (input != null && !input.getValue().equals(s)) input.setValue(s); }
}
