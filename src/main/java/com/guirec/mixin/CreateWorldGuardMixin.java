package com.guirec.mixin;

import com.guirec.ReplayPlayer;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** v1.1.2: stop the recorded "Create New World" click before the game makes a world folder in your saves. */
@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldGuardMixin {
    @Inject(method = "onCreate", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$noRealWorld(CallbackInfo ci) {
        if (ReplayPlayer.blockRealJoin()) ci.cancel();
    }
}
