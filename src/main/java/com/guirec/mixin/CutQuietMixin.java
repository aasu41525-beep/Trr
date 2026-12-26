package com.guirec.mixin;

import com.guirec.ReplayPlayer;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Packets from a deleted part are applied all at once: skip their one-time effects (totem pop, particles, hits, titles). */
@Mixin(ClientPacketListener.class)
public class CutQuietMixin {
    @Inject(method = "handleParticleEvent", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$handleParticleEvent(ClientboundLevelParticlesPacket p, CallbackInfo ci) { if (ReplayPlayer.quiet) ci.cancel(); }

    @Inject(method = "handleSoundEvent", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$handleSoundEvent(ClientboundSoundPacket p, CallbackInfo ci) { if (ReplayPlayer.quiet) ci.cancel(); }

    @Inject(method = "handleSoundEntityEvent", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$handleSoundEntityEvent(ClientboundSoundEntityPacket p, CallbackInfo ci) { if (ReplayPlayer.quiet) ci.cancel(); }

    @Inject(method = "handleExplosion", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$handleExplosion(ClientboundExplodePacket p, CallbackInfo ci) { if (ReplayPlayer.quiet) ci.cancel(); }

    @Inject(method = "handleLevelEvent", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$handleLevelEvent(ClientboundLevelEventPacket p, CallbackInfo ci) { if (ReplayPlayer.quiet) ci.cancel(); }

    @Inject(method = "handleDamageEvent", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$handleDamageEvent(ClientboundDamageEventPacket p, CallbackInfo ci) { if (ReplayPlayer.quiet) ci.cancel(); }

    @Inject(method = "handleHurtAnimation", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$handleHurtAnimation(ClientboundHurtAnimationPacket p, CallbackInfo ci) { if (ReplayPlayer.quiet) ci.cancel(); }

    @Inject(method = "handleAnimate", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$handleAnimate(ClientboundAnimatePacket p, CallbackInfo ci) { if (ReplayPlayer.quiet) ci.cancel(); }

    @Inject(method = "setTitleText", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$setTitleText(ClientboundSetTitleTextPacket p, CallbackInfo ci) { if (ReplayPlayer.quiet) ci.cancel(); }

    @Inject(method = "setSubtitleText", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$setSubtitleText(ClientboundSetSubtitleTextPacket p, CallbackInfo ci) { if (ReplayPlayer.quiet) ci.cancel(); }

    @Inject(method = "setActionBarText", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$setActionBarText(ClientboundSetActionBarTextPacket p, CallbackInfo ci) { if (ReplayPlayer.quiet) ci.cancel(); }

    // only the visual ones: shield block (29, 30), totem (35), armor / item break (47-52). Death etc. must still happen.
    @Inject(method = "handleEntityEvent", at = @At("HEAD"), cancellable = true, require = 0)
    private void guirec$entityEvent(ClientboundEntityEventPacket p, CallbackInfo ci) {
        int id = p.getEventId();
        if (ReplayPlayer.quiet && (id == 29 || id == 30 || id == 35 || (id >= 47 && id <= 52))) ci.cancel();
    }
}
