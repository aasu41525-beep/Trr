package com.guirec.mixin;

import com.guirec.FarChunks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Fast far record: while far-recording, always tell the server we can load the maximum chunks per tick,
 * so every chunk lands in the .guirec file in the first seconds (replay / export then load at once).
 * Target is given as a string (no import), so a moved / renamed class can never break the build:
 * if it is not found the mixin is simply skipped.
 */
@Mixin(targets = "net.minecraft.client.multiplayer.ChunkBatchSizeCalculator")
public class ChunkRateMixin {
    @Inject(method = "getDesiredChunksPerTick", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$fast(CallbackInfoReturnable<Float> cir) {
        if (FarChunks.wantFar()) cir.setReturnValue(64.0f);
    }
}
