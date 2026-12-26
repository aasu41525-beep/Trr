package com.guirec;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.multiplayer.ServerData;

public class GuiRecMod implements ClientModInitializer {
    private static int cameFrom;   // the world you are / were in: 0 = none, 1 = singleplayer, 2 = a multiplayer server

    /** v1.1.1: leaving a world puts you back in its list (world list / server list), not on the title screen. */
    private static void backToList(Minecraft mc) {
        if (ReplayPlayer.isPlaying()) { cameFrom = 0; return; }   // a replay picks its own screens
        if (mc.level != null) {
            ServerData server = mc.getCurrentServer();
            cameFrom = mc.isLocalServer() ? 1 : server != null && !server.isRealm() ? 2 : 0;
            return;
        }
        if (cameFrom == 0) return;
        if (mc.gui.screen() instanceof TitleScreen title) {
            int from = cameFrom;
            cameFrom = 0;
            mc.gui.setScreen(from == 1 ? new SelectWorldScreen(title) : new JoinMultiplayerScreen(title));
        } else if (mc.gui.screen() instanceof SelectWorldScreen || mc.gui.screen() instanceof JoinMultiplayerScreen) cameFrom = 0;
    }

    @Override
    public void onInitializeClient() {
        FarChunks.init();
        FontFolder.init();   // v1.0.49: .minecraft/resourcepacks/LMC-Fonts (drop your own font files in there)
        CursorPngs.init();    // makes .minecraft/guirec/cursor_pngs (put your own cursor .png files in it)
        CursorStyle.load();   // v1.0.27: saved cursor choice / your pixel cursor
        CustomSkins.init();   // makes .minecraft/guirec/skins and reads the saved skin / cape choice
        KeyMapping menu = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.guirec.menu", InputConstants.Type.KEYBOARD, InputConstants.KEY_F8, KeyMapping.Category.MISC));
        KeyMapping leave = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.guirec.leave", InputConstants.Type.KEYBOARD, InputConstants.KEY_F7, KeyMapping.Category.MISC));
        KeyMapping license = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.guirec.license", InputConstants.Type.KEYBOARD, InputConstants.KEY_F6, KeyMapping.Category.MISC));
        final boolean[] licenseChecked = {false};
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!licenseChecked[0]) { licenseChecked[0] = true; License.silentCheck(mc); }
            ReplayPlayer.onTick(mc);
            ReplayExport.onTick(mc);
            backToList(mc);
            while (menu.consumeClick()) {
                boolean byUser = ReplayPlayer.takeUserF8();   // v1.0.47: only YOUR F8 toggles the editor; the recorded F8 shows the recorded menu
                if (ReplayPlayer.isPlaying() && ReplayEditor.active && byUser) { if (!(mc.gui.screen() instanceof ReplayEditorScreen) && !(mc.gui.screen() instanceof ClipScreen)) mc.gui.setScreen(new ReplayEditorScreen(mc.gui.screen())); }
                else {
                    // v1.0.32: opened by your own F8 during a replay = your real mouse (replay paused); opened by the recorded F8 = replay-driven
                    if (ReplayPlayer.isPlaying()) ReplayPlayer.userUi = byUser;
                    mc.gui.setScreen(new RecorderScreen(mc.gui.screen()));
                }
            }
            if (ReplayPlayer.leaveRequested) { ReplayPlayer.leaveRequested = false; if (ReplayPlayer.isPlaying()) ReplayPlayer.stop(mc); }   // v1.0.47: F7 also with a screen open
            while (leave.consumeClick()) ReplayPlayer.stop(mc);
            while (license.consumeClick()) mc.gui.setScreen(new LicenseScreen(mc.gui.screen()));
        });
    }
}
