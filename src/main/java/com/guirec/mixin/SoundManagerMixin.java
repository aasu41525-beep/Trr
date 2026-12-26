package com.guirec.mixin;

import com.guirec.ReplayPlayer;
import com.guirec.ReplayRecorder;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * EVERY sound the game plays (server packets, your own footsteps, block breaking, UI clicks, other mods) goes through here.
 * Recording: save it. Replay: play the recorded ones; the game's own copy of the same sound is silenced, but a sound the
 * recording does not have still plays (nothing is lost, nothing plays twice).
 */
@Mixin(SoundManager.class)
public class SoundManagerMixin {
    @Inject(method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)Lnet/minecraft/client/sounds/SoundEngine$PlayResult;",
            at = @At("HEAD"), cancellable = true)
    private void guirec$play(SoundInstance s, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
        if (ReplayPlayer.quiet) { cir.setReturnValue(SoundEngine.PlayResult.NOT_STARTED); return; }
        if (ReplayPlayer.isPlaying()) {
            if (!ReplayPlayer.injectingSound && ReplayPlayer.blockGameSound(s)) { cir.setReturnValue(SoundEngine.PlayResult.NOT_STARTED); return; }
            if (com.guirec.ReplayExport.captureSound(s, 0)) cir.setReturnValue(SoundEngine.PlayResult.NOT_STARTED);   // video export: noted for the audio track
            return;
        }
        ReplayRecorder.sound(s);
    }

    @Inject(method = "playDelayed(Lnet/minecraft/client/resources/sounds/SoundInstance;I)V", at = @At("HEAD"), cancellable = true)
    private void guirec$playDelayed(SoundInstance s, int delay, CallbackInfo ci) {
        if (ReplayPlayer.quiet) { ci.cancel(); return; }
        if (ReplayPlayer.isPlaying()) {
            if (!ReplayPlayer.injectingSound && ReplayPlayer.blockGameSound(s)) { ci.cancel(); return; }
            if (com.guirec.ReplayExport.captureSound(s, delay)) ci.cancel();
            return;
        }
        ReplayRecorder.sound(s);
    }
}
