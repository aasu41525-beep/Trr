package com.guirec.mixin;

import com.guirec.ReplayPlayer;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * v1.0.52: a server that sends the player on to another server (verification / lobby servers do) records a "transfer" packet. Played back, that packet
 * made the game open a REAL connection to the real server: the replay ended, your own crosshair came up and you could play for real.
 * While a replay plays the transfer / kick packets of the recording are only recorded history: they are ignored here.
 */
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class TransferGuardMixin {
    @Inject(method = "handleTransfer", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$noTransfer(CallbackInfo ci) {
        if (ReplayPlayer.ignoreRecordedLeave("transfer")) ci.cancel();
    }

    @Inject(method = "handleDisconnect", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$noKick(CallbackInfo ci) {
        if (ReplayPlayer.ignoreRecordedLeave("disconnect")) ci.cancel();
    }
}
