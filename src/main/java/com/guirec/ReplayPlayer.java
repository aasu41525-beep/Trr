package com.guirec;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.ByteToMessageDecoder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.CommonListenerCookie;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.Connection;
import net.minecraft.network.HandlerNames;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.server.ServerLinks;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.ItemStack;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.InflaterInputStream;

/**
 * Plays a .guirec file inside the game (preview only).
 * Everything runs on the game's own tick timeline (1 tick = 50 ms): packets are fed once per tick and the
 * recorded camera is sampled at (tick + partialTick), exactly like the game renders, so motion stays smooth.
 */
public final class ReplayPlayer {
    private record Pkt(int ms, byte[] data, boolean play, boolean cut) {}
    /** True only while a packet of a deleted part is being applied: the world updates, but no effects / sounds. */
    public static boolean quiet;
    private static boolean isQuiet(Pkt p) { return p.cut() || java.util.Arrays.binarySearch(cutMs, p.ms()) >= 0; }   // 2nd test: files edited before this fix
    private static void apply(ChannelHandlerContext ctx, Pkt p, boolean mute) throws Exception {
        quiet = mute;
        try { ((ByteToMessageDecoder) ctx.handler()).channelRead(ctx, Unpooled.wrappedBuffer(p.data())); }
        finally { quiet = false; }
    }
    private record St(int ms, double x, double y, double z, float yaw, float pitch, int slot, int sid,
                      float mx, float my, int w, int h, int flags, String extra,
                      int pose, int f2, int useTicks, long brk, int stage) {}
    private record Inv(int ms, int cid, int[] slots, byte[][] data) {}
    private record Out(int ms, int kind, String id, int src, float vol, float pitch, double x, double y, double z, int att, boolean rel, long pos, int stage) {}
    private record In(int ms, int kind, int i1, int i2, int i3, int i4, double d1, double d2) {}
    private record Mn(int ms, int sid) {}

    private static volatile boolean playing = false;
    private static List<Pkt> pkts;
    private static List<St> states;
    private static List<Inv> invs, cinvs;
    private static List<In> inputs;
    private static List<Out> outs;
    private static int oi;
    private static double clockT;
    private static long lastNs;
    private static double dtAvg;          // smoothed frame time (ms) so uneven frame starts do not make the camera stutter
    private static CamTrack track;        // smooth camera path built from the recorded states
    public static volatile boolean injectingSound, injectingCrack;

    // ---- sound bookkeeping: recorded sounds are played, and a sound the GAME makes by itself is only blocked if the same
    // sound was recorded around that moment (so nothing is played twice, and nothing the recording missed is lost)
    public static volatile int soundsLoaded, soundsInjected;
    private static boolean hasMusic;   // v1.1.3: the recording has its own music
    public static volatile String soundLast = "-";
    private static volatile int soundClock;
    private static final String[] recentId = new String[48];
    private static final int[] recentMs = new int[48];
    private static int recentPos;

    private static void rememberInjected(String id, int ms) { recentId[recentPos] = id; recentMs[recentPos] = ms; recentPos = (recentPos + 1) % recentId.length; }

    /** True = the recording has this very sound (just played, or about to), so the game's own copy must stay silent. */
    public static boolean blockGameSound(net.minecraft.client.resources.sounds.SoundInstance si) {
        try {
            if (hasMusic && si.getSource() == net.minecraft.sounds.SoundSource.MUSIC) return true;
            String id = String.valueOf(si.getIdentifier());
            int F = soundClock;
            for (int i = 0; i < recentId.length; i++) if (id.equals(recentId[i]) && Math.abs(F - recentMs[i]) <= 160) return true;
            List<Out> o = outs;
            if (o == null) return false;
            for (int k = oi; k < o.size(); k++) {
                Out e = o.get(k);
                if (e.ms() > F + 160) break;
                if (e.kind() == 7 && id.equals(e.id())) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }
    private static BufferedWriter dbg;
    private static long dbgNext;
    private static boolean hasInput, inputPrimed;
    // v1.0.35: recordings that start in the singleplayer / multiplayer menu (GUIREC04). menuPhase = the menus before the world are being replayed.
    private static List<Mn> menus;
    private static volatile boolean menuPhase, hasMenu;
    private static int menuEndMs, menuW, menuH, mi;
    /** True if the recorded screen at this time was one of the mod's own screens: the input made there is skipped (it must not hit the real menus). */
    private static boolean menuOwnAt(int ms) {
        if (menus == null || menus.isEmpty()) return false;
        if (mi >= menus.size()) mi = 0;
        while (mi + 1 < menus.size() && menus.get(mi + 1).ms() <= ms) mi++;
        String n = screens.getOrDefault(menus.get(mi).sid(), "");
        return n.endsWith(".RecorderScreen") || n.endsWith(".RecSettingsScreen") || n.endsWith(".SkinScreen") || n.endsWith(".ExportScreen") || n.endsWith(".ModsScreen")
                || n.endsWith(".CursorEditorScreen") || n.endsWith(".CursorItemScreen") || n.endsWith(".CursorPngScreen") || n.endsWith(".LeaveWarnScreen");
    }
    // v1.0.53: menus AFTER / BETWEEN worlds (leave the server, singleplayer / multiplayer list, join again ...): the world is thrown away and the recorded menu input runs on the real menus.
    private static volatile boolean interlude;
    private static int[] segEnd = {0};
    private static boolean[] segIl = {false};
    private static int firstMenuAfter(int ms) { if (menus != null) for (int i = 0; i < menus.size(); i++) if (menus.get(i).ms() > ms) return i; return -1; }
    private static int ilScreenIx = -1;     // recorded menu screen to show once the game has finished disconnecting
    public static boolean inMenuPhase() { return menuPhase; }
    public static boolean hasMenu() { return hasMenu; }
    private static int ki;
    public static volatile boolean injecting;
    public static volatile long lastWindow;
    private static Map<Integer, String> screens;
    private static int pi, si, ii, jj, tickNo, lastSidSeen;
    private static long lastBreak = Long.MIN_VALUE;
    private static EmbeddedChannel channel;
    private static Connection connection;
    private static boolean ourScreen, prevSwing;
    private static int noScreenSince = -1, containerSince = -1;
    public static volatile boolean cameraHookRan;   // GameRenderer.update ran this frame (see GameRendererMixin)
    private static boolean keepBob;                    // smooth.txt contains the word "bob": keep vanilla view bobbing in replays
    private static int fN; private static double fSum, fSq, fMax;   // frame-time stats for the debug log

    /** View bobbing is driven by the replay's own physics (not by the recording) = random sway while sprinting. Off in replays. */
    public static boolean suppressBob() { return playing && !keepBob; }
    private static int prevSwingTime;
    public static volatile String status = "";

    // ---- smooth UI cursor (v1.0.11): path of the recorded mouse cursor while a screen was open
    private static double[] cT, cX, cY;       // sample time (ms), position (recorded window pixels)
    private static boolean[] cBrk;            // true = this sample starts a new run (no curve to the previous one)
    private static int cN, cIdx;
    private static double curX, curY;         // result of cursorAt()
    private static double recX, recY;         // the exact cursor position of the last RECORDED move event
    private static boolean haveRec, smoothed; // smoothed = the cursor currently sits on the smooth path, not on the recorded point
    private static int notUsingSince = -1;

    /** True = block the game's "let go of the item". Only while the recording says the item was still in use. */
    public static boolean keepUsingItem() {
        if (states == null || states.isEmpty()) return true;
        St s = states.get(Math.min(si, states.size() - 1));
        return !hasInput || s.pose() < 0 || (s.f2() & 4) != 0;
    }

    private static int btnMask;               // mouse buttons currently held (drags must follow the recorded points exactly)

    // ---- editor support (v1.0.12): pause, jump forward (fast-forward) and backward (restart + fast-forward)
    private static volatile boolean paused;
    private static volatile int seekTarget = -1;      // ms we are fast-forwarding to, -1 = none
    private static volatile boolean restartPending;   // jump backwards: reload the replay from 0, then fast-forward (done between frames, in onTick)
    private static int restartTarget;
    private static boolean restarting;                // the restart disconnects the world on purpose: onLeave() must not end the replay
    private static int totalMs;
    // v1.0.44: one file can hold several worlds (see SegMap). segPi[k] = index of the first packet of world k, segMs[k] = its time.
    private static int[] segPi = {0}, segMs = {0}, segReady = {-1};
    private static int segCur;
    private static volatile int segSwitchPending = -1;   // feed() found the first packet of the next world: the switch is done in onTick
    private static volatile boolean segLoading;          // the next world is being loaded (the export does not capture, see switching())
    public static boolean switching() { return segLoading || holding; }

    // Edit cuts: all packets of a deleted part share ONE millisecond. There the clock waits until the world is rebuilt (export does not capture).
    private static int[] cutMs = new int[0], cutN = new int[0];
    private static int cutI, holdFrames;
    private static long holdUntil;
    private static volatile boolean holding;

    private static void findCuts() {
        List<int[]> c = new ArrayList<>();
        for (int i = 0, j; i < pkts.size(); i = j) {
            for (j = i + 1; j < pkts.size() && pkts.get(j).ms() == pkts.get(i).ms(); j++) { }
            if (j - i >= PktSmooth.CUT_PACKETS) c.add(new int[]{pkts.get(i).ms(), j - i});
        }
        cutMs = c.stream().mapToInt(x -> x[0]).toArray();
        cutN = c.stream().mapToInt(x -> x[1]).toArray();
    }

    private static void holdAtCut(Minecraft mc, double before) {
        if (holding) {
            clockT = cutMs[cutI - 1];
            boolean enoughFrames = !ReplayExport.active || ReplayExport.frame - holdFrames >= 120;
            if (enoughFrames && System.nanoTime() >= holdUntil) holding = false;
            return;
        }
        if (paused || seekTarget >= 0 || restartPending || mc.level == null || mc.player == null) return;
        while (cutI < cutMs.length && cutMs[cutI] < before - 500) cutI++;
        if (cutI >= cutMs.length || clockT < cutMs[cutI]) return;
        clockT = cutMs[cutI];
        holdUntil = System.nanoTime() + Math.min(10000L, 2000L + cutN[cutI] / 3) * 1_000_000L;
        holdFrames = ReplayExport.frame;
        holding = true;
        cutI++;
    }
    private static int segOf(int ms) { int k = 0; for (int i = 0; i < segMs.length; i++) if (segMs[i] <= ms) k = i; return k; }
    private static long startNs;                      // v1.0.28: when this replay (re)started, for the "world never loaded" watchdog
    private static String blockedWhy = "";           // v1.0.29: why feed() stopped giving packets (shown in replay_debug.log)
    private static int loadingTicks;                  // ticks the loading screen has been open
    private static boolean levelSeen;                 // the replayed world (level + player) exists
    private static int readyMs = -1;                  // replay time when the world was ready the first time (a jump back never goes before it)
    private static final HashMap<Integer, int[]> heldKeys = new HashMap<>();   // keys held by the recorded input (to release them on a jump)

    public static void setPaused(boolean p) { paused = p; }
    public static boolean isPaused() { return paused; }
    public static int timeMs() { return (int) clockT; }
    /**
     * Mobs / players popped in "all at once" when you came close: the game only draws an entity closer than size * 64 blocks * viewScale
     * (Entity.shouldRenderAtSqrDistance; viewScale = the "Entity Distance" video option, default 1.0). During a replay the scale is
     * raised to the maximum (5.0) and then put back to the player's own option.
     */
    /**
     * v1.0.21: far entities is now an OPTION (slider "Far entities" in the Replays screen and the Export screen, 1.0 .. 5.0, saved in far.properties).
     * 1.0 = OFF (default): the player's own "Entity Distance" option is left alone, exactly like GUI Recorder 1.0.13, which previewed fine.
     * The always-on 5.0 of v1.0.18 made the game draw every entity up to 5x farther; on phones that is a lot more work every frame
     * and the replay preview could suddenly close ("back") after 10-12 seconds. Raise it only as far as your device can take.
     */
    public static volatile double farEntityScale = 1.0;
    public static void setFarEntityScale(double v) { farEntityScale = Math.max(1.0, Math.min(5.0, Math.round(v * 10.0) / 10.0)); }

    private static void farEntities(boolean on) {
        try {
            var mc = Minecraft.getInstance();
            double own = mc.options.entityDistanceScaling().get();
            net.minecraft.world.entity.Entity.setViewScale(on && farEntityScale > 1.0 ? Math.min(5.0, farEntityScale) : own);
        } catch (Throwable ignored) {}
    }

    // v1.0.24: "Loaded" slider = render distance while a replay plays (Far record ON). Recording: Sent 32 / Loaded 2 keeps the live game light;
    // later set Loaded 32 in the Replays screen and Play / Edit shows the world as if it was played at 32. Your own setting is put back on leave.
    private static int oldPlayRd = -1;
    private static void replayRd(boolean on) {
        try {
            var mc = Minecraft.getInstance();
            if (on) {
                if (ReplayExport.active || !FarChunks.isEnabled() || oldPlayRd > 0) return;   // export sets its own value
                int want = Math.max(2, Math.min(FarChunks.MAX_CHUNKS, FarChunks.near()));
                int cur = mc.options.renderDistance().get();
                if (cur == want) return;
                oldPlayRd = cur;
                mc.options.renderDistance().set(want);
            } else if (oldPlayRd > 0) {
                mc.options.renderDistance().set(oldPlayRd);
                oldPlayRd = -1;
            }
        } catch (Throwable ignored) { oldPlayRd = -1; }
    }
    public static boolean worldReady() { return readyMs >= 0; }
    private static int expSeen = -1;
    public static int totalMs() { return totalMs; }
    public static boolean seeking() { return seekTarget >= 0 || restartPending; }
    /** While the editor is open (replay paused) the REAL mouse / keyboard work, the replay's own input is stopped. */
    /** v1.0.24: where the REPLAY's own recorded cursor is (GUI units). The editor screen draws it there, apart from the real mouse. */
    public static volatile boolean ghostOn;
    public static volatile double ghostX, ghostY;
    private static void updateGhost(Minecraft mc, St s) {
        try {
            if (!haveRec || s.sid() == 0 || s.w() <= 0 || s.h() <= 0) { ghostOn = false; return; }
            double px = smoothed ? curX : recX, py = smoothed ? curY : recY;
            ghostX = ReplayExport.mapX(px, s.w(), s.h(), mc.getWindow().getWidth()) / ReplayExport.cw(mc.getWindow().getWidth()) * mc.getWindow().getGuiScaledWidth();
            ghostY = py / s.h() * mc.getWindow().getGuiScaledHeight();
            ghostOn = true;
        } catch (Throwable t) { ghostOn = false; }
    }
    public static boolean realInput() { return playing && ((paused && ReplayEditor.active) || ownUi()); }

    /**
     * v1.0.30: true while one of the mod's OWN screens (menu, cursor editor, skins, mods list) is open during a replay. Then the replay is
     * paused and YOUR real mouse / keyboard work: before, the replay kept pulling the mouse to the recorded position and dropped every
     * click, so nothing could be drawn in the cursor editor when it was opened with F8 during a replay.
     */
    public static boolean ownUi() {
        if (!playing || ReplayExport.active || !userUi) return false;
        var sc = Minecraft.getInstance().gui.screen();
        return sc instanceof CursorEditorScreen || sc instanceof CursorItemScreen || sc instanceof CursorPngScreen || sc instanceof RecorderScreen || sc instanceof RecSettingsScreen || sc instanceof SkinScreen || sc instanceof ModsScreen;
    }
    /** The mod's own menus (they get a visible cursor that follows your real mouse). */
    public static boolean isOwnScreen(net.minecraft.client.gui.screens.Screen sc) {
        return sc instanceof CursorEditorScreen || sc instanceof CursorItemScreen || sc instanceof CursorPngScreen || sc instanceof RecorderScreen || sc instanceof RecSettingsScreen || sc instanceof SkinScreen || sc instanceof ModsScreen || sc instanceof ExportScreen || sc instanceof ClipScreen;
    }
    /** A REAL F8 key press (not the recorded one the replay plays back) happened and the menu has not been opened for it yet. */
    public static volatile boolean userF8;
    /** The mod menu on screen was opened by YOU (real F8) while a replay plays. A menu opened by the RECORDED F8 is replay-driven instead:
     *  the recorded cursor + clicks operate it by themselves and the replay keeps running (v1.0.32). */
    public static volatile boolean userUi;
    /** v1.0.47: while a replay plays, YOUR keys do nothing except F7 (leave) - also with an inventory / chat / menu open. F8 is blocked too (except in edit mode). */
    public static volatile boolean leaveRequested;
    public static volatile boolean allowF8;
    public static boolean takeUserF8() { boolean u = userF8; userF8 = false; return u; }
    private static boolean uiPaused;      // the replay was paused only because an own screen is open
    private static void syncUiPause() {
        if (!playing) { uiPaused = false; userUi = false; return; }
        if (userUi && !isOwnScreen(Minecraft.getInstance().gui.screen())) userUi = false;     // you closed your menu
        boolean ui = ownUi();
        if (ui && !paused) { paused = true; uiPaused = true; }
        else if (!ui && uiPaused) { paused = false; uiPaused = false; }
    }

    /** Jump to ms: forward = fast-forward through the packets, backward = reload the replay and fast-forward (the world has to be rebuilt). */
    public static void seekTo(int ms) {
        if (!playing || pkts == null) return;
        ms = Math.max(0, Math.min(totalMs, ms));
        if (ms >= (int) clockT) { seekTarget = ms; restartPending = false; }
        else { restartPending = true; restartTarget = ms; seekTarget = -1; }
        status = "Seeking...";
    }

    public static boolean isPlaying() { return playing; }

    /**
     * v1.0.35: while the MENUS of a recording are replayed the recorded clicks run on the REAL singleplayer / multiplayer screens. The click on
     * "Join Server" / "Play Selected World" must NOT really connect or load a world (the replay brings its own world from the recording), so
     * the game's real join entry points ask this first. True = cancel the real join; a "connecting" screen is shown instead until the
     * recorded world's first packet arrives.
     */
    /** v1.0.52: the recording contains a "transfer" / "disconnect" packet of the server. During a replay it must not do anything to the real game. */
    public static boolean ignoreRecordedLeave(String what) {
        if (!playing || restarting) return false;
        ring("recorded " + what + " packet ignored at clock=" + (int) clockT + " pi=" + pi + " seg=" + segCur);
        try { if (dbg != null) { dbg.write("  recorded " + what + " packet ignored (the replay goes on)\n"); dbg.flush(); } } catch (Exception ignored) {}
        return true;
    }

    public static boolean blockRealJoin() {
        if (playing && !menuPhase && !restarting) { ring("real connection attempt blocked at clock=" + (int) clockT); return true; }   // v1.0.52: a replay never opens a real connection
        if (!playing || !menuPhase) return false;
        try { Minecraft.getInstance().gui.setScreen(new GenericMessageScreen(net.minecraft.network.chat.Component.literal("Connecting to the server..."))); }
        catch (Throwable ignored) {}
        return true;
    }

    /** v1.0.53: from here on the recorded MENUS run (the world is gone). fromLeave = the game already disconnected by itself. */
    private static void enterInterlude(Minecraft mc, boolean fromLeave) throws Exception {
        int ix = firstMenuAfter(segCur < segEnd.length ? segEnd[segCur] : (int) clockT);      // the first menu the recording showed after the world
        interlude = true; menuPhase = true; hasMenu = true; inputPrimed = false; injecting = false; heldKeys.clear(); btnMask = 0; haveRec = false; smoothed = false;
        try { if (channel != null) channel.close(); } catch (Throwable ignored) {}
        if (!fromLeave) {
            restarting = true;
            try { mc.disconnect(new TitleScreen(), false); } finally { restarting = false; }
        }
        ring("menus start (interlude) clock=" + (int) clockT + " seg=" + segCur + " fromLeave=" + fromLeave);
        if (!fromLeave && ix >= 0) openMenuScreen(mc, ix);
        else if (fromLeave) ilScreenIx = ix;       // the game picks its own screen after Disconnect (title screen): the recorded one (server list ...) is put in front next frame
        status = "";
    }

    /** First screen of a menu recording: the world list / server list the recording started in (Back goes to the title screen, like in the game). */
    private static void openMenuScreen(Minecraft mc) { openMenuScreen(mc, 0); }
    private static void openMenuScreen(Minecraft mc, int idx) {
        try {
            net.minecraft.client.gui.screens.Screen title = new TitleScreen();
            net.minecraft.client.gui.screens.Screen first = title;
            // v1.1.1: compare with the CLASS names: in the real game they are "net.minecraft.class_123", so a readable name never matched.
            // A "saving world" / progress screen can be recorded first: look on until a list or the title screen shows up.
            for (int i = Math.max(0, idx); menus != null && i < menus.size(); i++) {
                String n = screens.getOrDefault(menus.get(i).sid(), "");
                if (n.equals(SelectWorldScreen.class.getName())) { first = new SelectWorldScreen(title); break; }
                if (n.equals(JoinMultiplayerScreen.class.getName())) { first = new JoinMultiplayerScreen(title); break; }
                if (n.equals(TitleScreen.class.getName())) break;
            }
            mc.gui.setScreen(first);
        } catch (Throwable t) {
            menuPhase = false; clockT = Math.max(0, menuEndMs - 50);
            status = "Menu part skipped: " + t;
        }
    }

    /** Recorded time of the last injected mouse press (left / right) that the game has not consumed yet, -1 = none. */
    private static volatile int clickMs = -1;

    /**
     * Block-place / attack glitch: the camera of a replay is a smoothed curve, so at the moment the recorded click is
     * consumed it can look at a slightly different block than your real aim did (ghost block on the 1st block, then
     * the real one on the 2nd). Right before the game acts on the click, re-pick the target from the RAW recorded
     * camera sample of that moment, then put the smoothed camera back.
     */
    public static void repickAtClick(Minecraft mc) {
        int t = clickMs;
        clickMs = -1;
        if (!playing || t < 0 || states == null || states.size() < 1 || mc.player == null || mc.level == null) return;
        if (mc.gui.screen() != null) return;
        try {
            int k = Math.min(Math.max(si, 0), states.size() - 1);
            while (k + 1 < states.size() && states.get(k + 1).ms() <= t) k++;
            while (k > 0 && states.get(k).ms() > t) k--;
            St a = states.get(k), b = states.get(Math.min(k + 1, states.size() - 1));
            double f = (b.ms() > a.ms()) ? Mth.clamp((t - a.ms()) / (double) (b.ms() - a.ms()), 0.0, 1.0) : 0.0;
            if (a.sid() != 0 || b.sid() != 0) return;
            double x = a.x() + (b.x() - a.x()) * f, y = a.y() + (b.y() - a.y()) * f, z = a.z() + (b.z() - a.z()) * f;
            float yaw = a.yaw() + Mth.wrapDegrees(b.yaw() - a.yaw()) * (float) f;
            float pit = Mth.clamp(a.pitch() + (b.pitch() - a.pitch()) * (float) f, -90f, 90f);
            var p = mc.player;
            double ox = p.getX(), oy = p.getY(), oz = p.getZ();
            float oyaw = p.getYRot(), opit = p.getXRot();
            p.setPos(x, y, z); p.setYRot(yaw); p.setXRot(pit);
            net.minecraft.world.phys.HitResult hr;
            try { hr = p.raycastHitResult(1.0f, p); }
            finally { p.setPos(ox, oy, oz); p.setYRot(oyaw); p.setXRot(opit); }
            if (hr != null) {
                mc.hitResult = hr;
                mc.crosshairPickEntity = hr instanceof net.minecraft.world.phys.EntityHitResult eh ? eh.getEntity() : null;
            }
        } catch (Throwable ignored) {}
    }

    // ---------------------------------------------------------------- loading
    private static void load(Path f) throws IOException {
        soundsLoaded = 0;
        List<Integer> markList = new ArrayList<>();
        pkts = new ArrayList<>(); states = new ArrayList<>(); invs = new ArrayList<>(); cinvs = new ArrayList<>(); inputs = new ArrayList<>(); outs = new ArrayList<>(); menus = new ArrayList<>(); menuW = 0; menuH = 0; screens = new HashMap<>();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new InflaterInputStream(new BufferedInputStream(Files.newInputStream(f)), new java.util.zip.Inflater(), 1 << 15), 1 << 16))) {
            byte[] magic = new byte[8]; in.readFully(magic);
            String mg = new String(magic);
            if (!mg.equals("GUIREC01") && !mg.equals("GUIREC02") && !mg.equals("GUIREC03") && !mg.equals("GUIREC04")) throw new IOException("Not a GUIREC file");
            boolean v2 = !mg.equals("GUIREC01"), v3 = mg.equals("GUIREC03") || mg.equals("GUIREC04");
            while (true) {
                int t;
                try { t = in.readUnsignedByte(); } catch (EOFException e) { break; }
                if (t == 0) break;
                try {
                    if (t == 1) {
                        int ms = in.readInt(); int ph = in.readUnsignedByte(); int len = in.readInt();
                        byte[] b = new byte[len]; in.readFully(b); pkts.add(new Pkt(ms, b, ph != 0, ph == 2));
                    } else if (t == 2) {
                        int ms = in.readInt();
                        double x = in.readDouble(), y = in.readDouble(), z = in.readDouble();
                        float yaw = in.readFloat(), pit = in.readFloat();
                        int slot = in.readUnsignedByte(); int sid = in.readShort();
                        float mx = in.readFloat(), my = in.readFloat(); int w = in.readShort(), h = in.readShort();
                        int fl = 0; String extra = "";
                        if (v2) { fl = in.readUnsignedByte(); extra = in.readUTF(); }
                        int pose = -1, f2 = 0, ut = 0, stg = -1; long brk = Long.MIN_VALUE;
                        if (v3) { pose = in.readUnsignedByte(); f2 = in.readUnsignedByte(); ut = in.readShort(); brk = in.readLong(); stg = in.readByte(); }
                        states.add(new St(ms, x, y, z, yaw, pit, slot, sid, mx, my, w, h, fl, extra, pose, f2, ut, brk, stg));
                    } else if (t == 3) {
                        int id = in.readShort(); screens.put(id, in.readUTF());
                    } else if (t == 4) {
                        int ms = in.readInt(); int n = in.readUnsignedByte();
                        int[] sl = new int[n]; byte[][] dt = new byte[n][];
                        for (int k = 0; k < n; k++) { sl[k] = in.readUnsignedByte(); int len = in.readInt(); dt[k] = new byte[len]; in.readFully(dt[k]); }
                        invs.add(new Inv(ms, 0, sl, dt));
                    } else if (t == 5) {
                        int ms = in.readInt(); int cid = in.readInt(); int n = in.readUnsignedShort();
                        int[] sl = new int[n]; byte[][] dt = new byte[n][];
                        for (int k = 0; k < n; k++) { sl[k] = in.readUnsignedShort(); int len = in.readInt(); dt[k] = new byte[len]; in.readFully(dt[k]); }
                        cinvs.add(new Inv(ms, cid, sl, dt));
                    } else if (t == 6) {
                        int ms = in.readInt(); int kind = in.readUnsignedByte();
                        switch (kind) {
                            case 0 -> { int a = in.readUnsignedByte(), k = in.readInt(), sc = in.readInt(), md = in.readInt(); inputs.add(new In(ms, 0, a, k, sc, md, 0, 0)); }
                            case 1 -> inputs.add(new In(ms, 1, in.readInt(), 0, 0, 0, 0, 0));
                            case 2 -> { int b = in.readInt(), md = in.readInt(), a = in.readUnsignedByte(); inputs.add(new In(ms, 2, b, md, a, 0, 0, 0)); }
                            case 3, 4 -> { double x = in.readDouble(), y = in.readDouble(); inputs.add(new In(ms, kind, 0, 0, 0, 0, x, y)); }
                            default -> throw new IOException("Bad input kind " + kind);
                        }
                    } else if (t == 7) {
                        int ms = in.readInt(); String id = in.readUTF(); int src = in.readUnsignedByte();
                        float vol = in.readFloat(), pit = in.readFloat(); double x = in.readDouble(), y = in.readDouble(), z = in.readDouble();
                        int att = in.readUnsignedByte(); boolean rel = in.readUnsignedByte() != 0;
                        outs.add(new Out(ms, 7, id, src, vol, pit, x, y, z, att, rel, 0, 0)); soundsLoaded++;
                    } else if (t == 8) {
                        int ms = in.readInt(); long pos = in.readLong(); int stage = in.readByte();
                        outs.add(new Out(ms, 8, "", 0, 0, 0, 0, 0, 0, 0, false, pos, stage));
                    } else if (t == 9) {
                        int ms = in.readInt(); int sid = in.readShort(); in.readFloat(); in.readFloat(); int mw = in.readShort(), mh = in.readShort();
                        if (menus.isEmpty()) { menuW = mw; menuH = mh; }
                        menus.add(new Mn(ms, sid));
                    } else if (t == 10) {
                        markList.add(in.readInt());     // v1.0.44: a new connection (world / server) starts with the next packet
                    } else throw new IOException("Bad record type " + t);
                } catch (EOFException e) { break; }
            }
        }
        applySegments(markList);
        hasMusic = outs.stream().anyMatch(o -> o.kind() == 7 && o.src() == net.minecraft.sounds.SoundSource.MUSIC.ordinal());
        // smooth camera path (cubic curve through the recorded per-frame camera samples)
        int ns = states.size();
        double[] ts = new double[ns], tx = new double[ns], ty = new double[ns], tz = new double[ns], tyaw = new double[ns], tpit = new double[ns];
        for (int k = 0; k < ns; k++) {
            St s = states.get(k);
            ts[k] = s.ms(); tx[k] = s.x(); ty[k] = s.y(); tz[k] = s.z(); tyaw[k] = s.yaw(); tpit[k] = s.pitch();
        }
        // strength knob: .minecraft/guirec/smooth.txt containing a number (1 = default, 2 = smoother, 0 = off)
        double strength = 1.0;
        boolean noPkt = false, noPre = false;
        noGlide = false; allowF8 = false;
        keepBob = false;
        try {
            Path cfg = f.toAbsolutePath().getParent().getParent().resolve("smooth.txt");
            if (Files.exists(cfg)) {
                String txt = Files.readString(cfg).trim();
                keepBob = txt.toLowerCase().contains("bob");
                noGlide = txt.toLowerCase().contains("noglide");   // v1.0.46: "noglide" = long teleports (ender pearl) jump instantly again
                allowF8 = txt.toLowerCase().contains("allowf8");   // v1.0.47: "allowf8" = F8 menu usable again while a replay plays
                noPre = txt.toLowerCase().contains("nopreload");   // v1.0.54: "nopreload" = chunks arrive exactly when they were recorded
                noPkt = txt.toLowerCase().contains("nopkt");   // v1.0.34: "nopkt" in smooth.txt = packets exactly as recorded (no hitch smoothing)
                String first = txt.split("\\s+")[0];
                try { strength = Math.max(0.0, Math.min(6.0, Double.parseDouble(first))); } catch (NumberFormatException ignored) {}
            }
        } catch (Exception ignored) {}
        camStrength = strength;
        track = makeTrack();
        // v1.0.34: characters / world: a hitch while recording delivers several server ticks in one burst after a silence; spread that burst over the silence
        if (!noPkt) {
            try {
                int np = pkts.size();
                for (int sgi = 0; sgi < segPi.length; sgi++) {     // v1.0.44: every world on its own (the pause between two worlds is no hitch)
                    int a = segPi[sgi], b = sgi + 1 < segPi.length ? segPi[sgi + 1] : np;
                    int[] pm = new int[b - a];
                    byte[][] pd = new byte[b - a][];
                    for (int k = a; k < b; k++) { pm[k - a] = pkts.get(k).ms(); pd[k - a] = pkts.get(k).data(); }
                    if (PktSmooth.smooth(pm, pd) > 0)
                        for (int k = a; k < b; k++) if (pm[k - a] != pkts.get(k).ms()) pkts.set(k, new Pkt(pm[k - a], pkts.get(k).data(), pkts.get(k).play(), pkts.get(k).cut()));
                }
            } catch (Throwable ignored) {}
        }
        findCuts();
        if (!noPre) { try { preloadChunks(); } catch (Throwable t) { ring("preload failed: " + t); } }
        buildCursor();
        buildGlides();
        totalMs = !states.isEmpty() ? states.get(states.size() - 1).ms() : (pkts.isEmpty() ? 0 : pkts.get(pkts.size() - 1).ms());
        menuEndMs = pkts.isEmpty() ? 0 : pkts.get(0).ms();
        if (!menus.isEmpty()) totalMs = Math.max(totalMs, menus.get(menus.size() - 1).ms());      // v1.0.53: the menus after the last world belong to the recording
        segEnd = new int[segMs.length]; segIl = new boolean[segMs.length];
        for (int k = 0; k < segMs.length; k++) {
            int lo = segMs[k], hi = k + 1 < segMs.length ? segMs[k + 1] : Integer.MAX_VALUE, last = lo;
            for (St e : states) if (e.ms() >= lo && e.ms() < hi) last = Math.max(last, e.ms());
            segEnd[k] = last;
            for (Mn m : menus) if (m.ms() > last && m.ms() < hi) { segIl[k] = true; break; }
        }
    }

    private static <T> List<T> remap(List<T> l, SegMap sm, java.util.function.ToIntFunction<T> ms, java.util.function.BiFunction<T, Integer, T> with) {
        List<T> o = new ArrayList<>(l.size());
        for (T e : l) { int x = ms.applyAsInt(e); if (sm.inGap(x)) continue; o.add(with.apply(e, sm.map(x))); }
        return o;
    }

    /** v1.0.44: several worlds in one file: drop worlds that never loaded, cut the pauses between the worlds, remember where each world starts. */

    // ---------------------------------------------------------------- v1.0.54: chunk preload
    // While recording, the server (esp. the internal one on a phone) makes and sends far chunks one by one: Sent 32 gave ~12 chunks / second,
    // so the file holds them spread over minutes and the replay / export showed them just as slowly. The packets are all in the file though.
    // Here every chunk is handed to the game as soon as the player was close enough to it for the whole time until it was really sent
    // (the game would have dropped it earlier otherwise), at most PRE_PER_TICK (200) chunks per 50 ms, i.e. practically all at once during the join. Chunks are only moved EARLIER.
    private static final int PRE_PER_TICK = 200;
    private static int pktId(byte[] d) {
        int id = 0, sh = 0, p = 0;
        while (p < d.length && sh < 35) { int b = d[p++] & 0xFF; id |= (b & 0x7F) << sh; sh += 7; if ((b & 0x80) == 0) break; }
        return id;
    }
    /** chunk packet = id, then x and z as two big-endian ints. null if the packet is too short. */
    private static int[] chunkXZ(byte[] d) {
        int p = 0;
        while (p < d.length && (d[p] & 0x80) != 0) p++;
        p++;
        if (p + 8 > d.length) return null;
        int x = ((d[p] & 0xFF) << 24) | ((d[p + 1] & 0xFF) << 16) | ((d[p + 2] & 0xFF) << 8) | (d[p + 3] & 0xFF);
        int z = ((d[p + 4] & 0xFF) << 24) | ((d[p + 5] & 0xFF) << 16) | ((d[p + 6] & 0xFF) << 8) | (d[p + 7] & 0xFF);
        return new int[]{x, z};
    }

    private static void preloadChunks() {
        if (pkts == null || pkts.isEmpty() || states == null || states.isEmpty()) return;
        int ns = states.size();
        int[] sms = new int[ns], scx = new int[ns], scz = new int[ns];
        for (int i = 0; i < ns; i++) {
            St e = states.get(i);
            sms[i] = e.ms(); scx[i] = ((int) Math.floor(e.x())) >> 4; scz[i] = ((int) Math.floor(e.z())) >> 4;
        }
        int np = pkts.size(), movedAll = 0;
        // loading-screen fix: a world switch inside one connection (respawn, 1v1 / arena join) throws all chunks away.
        // The recorded screen shows where that happened: {last sample before it, first sample with the loading screen}.
        // A chunk sent after a switch must never be moved back over it.
        java.util.ArrayList<int[]> switches = new java.util.ArrayList<>();
        boolean wasLoading = false;
        for (int i = 0; i < ns; i++) {
            String scr = screens.getOrDefault(states.get(i).sid(), "");
            boolean loading = scr.endsWith("LevelLoadingScreen") || scr.endsWith("ServerReconfigScreen");
            if (loading && !wasLoading && i > 0) switches.add(new int[]{sms[i - 1], sms[i]});
            wasLoading = loading;
        }
        for (int sgi = 0; sgi < segPi.length; sgi++) {
            int a = segPi[sgi], b = sgi + 1 < segPi.length ? segPi[sgi + 1] : np;
            if (b - a < 100) continue;
            // 1. which packet id is "chunk with light"? the PLAY id with the most bytes, whose first 8 bytes are sane chunk coordinates
            java.util.HashMap<Integer, long[]> st = new java.util.HashMap<>();
            for (int k = a; k < b; k++) {
                Pkt p = pkts.get(k);
                if (!p.play()) continue;
                long[] v = st.computeIfAbsent(pktId(p.data()), x -> new long[2]);
                v[0]++; v[1] += p.data().length;
            }
            int cid = -1; long best = 0;
            for (var en : st.entrySet()) if (en.getValue()[1] > best) { best = en.getValue()[1]; cid = en.getKey(); }
            if (cid < 0) continue;
            long cnt = st.get(cid)[0];
            if (cnt < 40 || best / cnt < 1000) continue;
            // 2. the first sending of every chunk position (a chunk sent again after it was forgotten stays where it is)
            java.util.ArrayList<Integer> cand = new java.util.ArrayList<>();
            java.util.HashSet<Long> seen = new java.util.HashSet<>();
            boolean sane = true; int fx = 0, fz = 0, first = 0;
            for (int k = a; k < b && sane; k++) {
                Pkt p = pkts.get(k);
                if (!p.play() || pktId(p.data()) != cid) continue;
                int[] xz = chunkXZ(p.data());
                if (xz == null || Math.abs(xz[0]) > 1_900_000 || Math.abs(xz[1]) > 1_900_000) { sane = false; break; }
                if (cand.isEmpty()) { fx = xz[0]; fz = xz[1]; }
                else if (++first < 20 && (Math.abs(xz[0] - fx) > 300 || Math.abs(xz[1] - fz) > 300)) { sane = false; break; }
                if (seen.add(((long) xz[0] << 32) ^ (xz[1] & 0xFFFFFFFFL))) cand.add(k);
            }
            if (!sane || cand.size() < 40) { ring("preload: seg " + sgi + " skipped (id " + cid + ", sane=" + sane + ", chunks=" + cand.size() + ")"); continue; }
            // 3. new time of every chunk
            int firstMs = pkts.get(cand.get(0)).ms();
            int[] newMs = new int[cand.size()];
            int moved = 0;
            // v1.1.3: start 1 s after the world's first camera sample (join packets are all in by then), even if the
            // recording device got its first chunk much later (slow world generation = empty world in the replay)
            int base = firstMs, segStart = pkts.get(a).ms();
            for (int s = 0; s < ns; s++) if (sms[s] >= segStart) { base = Math.min(firstMs, sms[s] + 1000); break; }
            for (int i = 0; i < cand.size(); i++) {
                Pkt p = pkts.get(cand.get(i));
                int[] xz = chunkXZ(p.data());
                int T = p.ms();
                newMs[i] = T;
                // last camera sample at or before the sending time
                int lo = 0, hi = ns - 1, idx = -1;
                while (lo <= hi) { int mid = (lo + hi) >>> 1; if (sms[mid] <= T) { idx = mid; lo = mid + 1; } else hi = mid - 1; }
                if (idx < 0) continue;
                int d0 = Math.max(Math.abs(xz[0] - scx[idx]), Math.abs(xz[1] - scz[idx]));
                int earliest = sms[idx], k = idx;
                while (k > 0) {
                    int pcx = scx[k - 1], pcz = scz[k - 1];
                    if (Math.abs(pcx - scx[k]) > 8 || Math.abs(pcz - scz[k]) > 8) break;       // teleport / other dimension: never reach back over it
                    if (Math.max(Math.abs(xz[0] - pcx), Math.abs(xz[1] - pcz)) > d0 + 1) break;   // the game would not keep the chunk any more
                    k--; earliest = sms[k];
                }
                int paced = base + (i / PRE_PER_TICK) * 50;
                int t = Math.min(T, Math.max(Math.max(earliest, base), paced));
                for (int c : cutMs) if (c <= T) t = Math.max(t, c);   // never pull a chunk back across an edit cut
                for (int[] sw : switches) if (T > sw[0]) t = Math.max(t, Math.min(T, sw[1]));   // never across a world switch
                if (t < T) { newMs[i] = t; moved++; }
            }
            if (moved == 0) continue;
            // 4. rewrite this world's packet list in the new time order (stable: equal times keep the recorded order)
            java.util.ArrayList<Pkt> seg = new java.util.ArrayList<>(pkts.subList(a, b));
            for (int i = 0; i < cand.size(); i++) {
                int k = cand.get(i) - a;
                if (newMs[i] != seg.get(k).ms()) seg.set(k, new Pkt(newMs[i], seg.get(k).data(), seg.get(k).play(), seg.get(k).cut()));
            }
            seg.sort(java.util.Comparator.comparingInt(Pkt::ms));
            for (int k = 0; k < seg.size(); k++) pkts.set(a + k, seg.get(k));
            movedAll += moved;
            ring("preload: seg " + sgi + " chunks=" + cand.size() + " moved earlier=" + moved);
        }
    }

    private static void applySegments(List<Integer> marks) {
        segPi = new int[]{0}; segMs = new int[]{0}; segReady = new int[]{-1}; segCur = 0; segSwitchPending = -1; segLoading = false;
        if (marks.isEmpty() || pkts.isEmpty()) return;
        int np = pkts.size();
        int[] pm = new int[np];
        for (int i = 0; i < np; i++) pm[i] = pkts.get(i).ms();
        int[] sms = new int[states.size()];
        for (int i = 0; i < sms.length; i++) sms[i] = states.get(i).ms();
        SegMap sm = SegMap.build(pm, marks.stream().mapToInt(Integer::intValue).toArray(), sms);
        if (!sm.multi) return;
        List<Pkt> np2 = new ArrayList<>(np);
        int[] st = new int[sm.n]; int cur = -1;
        for (int i = 0; i < np; i++) {
            int seg = sm.pktSeg[i];
            if (seg < 0) continue;
            if (seg != cur) { cur = seg; st[seg] = np2.size(); }
            np2.add(new Pkt(sm.mapPkt(pm[i], seg), pkts.get(i).data(), pkts.get(i).play(), pkts.get(i).cut()));
        }
        pkts = np2;
        List<St> ns2 = new ArrayList<>(states.size());
        for (St e : states) ns2.add(new St(sm.map(e.ms()), e.x(), e.y(), e.z(), e.yaw(), e.pitch(), e.slot(), e.sid(), e.mx(), e.my(), e.w(), e.h(), e.flags(), e.extra(), e.pose(), e.f2(), e.useTicks(), e.brk(), e.stage()));
        states = ns2;
        invs = remap(invs, sm, Inv::ms, (e, m) -> new Inv(m, e.cid(), e.slots(), e.data()));
        cinvs = remap(cinvs, sm, Inv::ms, (e, m) -> new Inv(m, e.cid(), e.slots(), e.data()));
        inputs = remap(inputs, sm, In::ms, (e, m) -> new In(m, e.kind(), e.i1(), e.i2(), e.i3(), e.i4(), e.d1(), e.d2()));
        outs = remap(outs, sm, Out::ms, (e, m) -> new Out(m, e.kind(), e.id(), e.src(), e.vol(), e.pitch(), e.x(), e.y(), e.z(), e.att(), e.rel(), e.pos(), e.stage()));
        menus = remap(menus, sm, Mn::ms, (e, m) -> new Mn(m, e.sid()));
        segPi = st; segMs = new int[sm.n]; segReady = new int[sm.n];
        for (int k = 0; k < sm.n; k++) { segMs[k] = pkts.get(st[k]).ms(); segReady[k] = -1; }
    }

    // ---------------------------------------------------------------- long teleport glide (v1.0.46)
    // A pearl that flies out of the area the recording had loaded is never reported by the server: the camera stands still for the whole
    // flight and then the player is teleported. Here that is found in the recorded camera track (a jump of more than 24 blocks between two
    // frames, shortly after a right click) and the player is flown from where it stopped to the landing spot, taking exactly the time the
    // flight really took (from the throw / from where the camera stopped, until the jump).
    private static boolean noGlide;
    private static int[] glT0 = new int[0], glT1 = new int[0];
    private static double[][] glA = new double[0][], glB = new double[0][];
    private static int glI;

    private static void pgReset() { glI = 0; }

    private static double dist3(St a, St b) { double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z(); return Math.sqrt(dx * dx + dy * dy + dz * dz); }

    private static void buildGlides() {
        glI = 0; glT0 = new int[0]; glT1 = new int[0]; glA = new double[0][]; glB = new double[0][];
        if (states == null || states.size() < 2 || inputs == null) return;
        int nc = 0; int[] cl = new int[inputs.size()];
        for (In e : inputs) if (e.kind() == 2 && e.i1() == 1 && e.i3() == 1) cl[nc++] = e.ms();         // right mouse button pressed
        if (nc == 0) return;
        ArrayList<double[]> o = new ArrayList<>();
        for (int i = 1; i < states.size(); i++) {
            St a = states.get(i - 1), b = states.get(i);
            if (b.ms() - a.ms() > 3000 || dist3(a, b) <= 24) continue;
            boolean atCut = false;
            for (int c : cutMs) if (c >= a.ms() && c <= b.ms()) atCut = true;
            if (atCut) continue;                                                                           // edit cut: snap, never fly across
            int ci = -1;
            for (int k = 0; k < nc && cl[k] <= b.ms(); k++) ci = k;                                       // last right click before the jump
            if (ci < 0 || b.ms() - cl[ci] > 20000) continue;                                            // no throw: portal, /tp, respawn... stay as they were
            int k = i - 1;
            while (k > 0 && dist3(states.get(k - 1), a) < 2.0) k--;                                       // where the camera stopped
            int start = Math.max(cl[ci], states.get(k).ms());
            if (b.ms() - start < 400) continue;
            if (!o.isEmpty() && start < (int) o.get(o.size() - 1)[1]) continue;
            o.add(new double[]{start, b.ms(), a.x(), a.y(), a.z(), b.x(), b.y(), b.z()});
        }
        int n = o.size();
        glT0 = new int[n]; glT1 = new int[n]; glA = new double[n][]; glB = new double[n][];
        for (int k = 0; k < n; k++) { double[] r = o.get(k); glT0[k] = (int) r[0]; glT1[k] = (int) r[1]; glA[k] = new double[]{r[2], r[3], r[4]}; glB[k] = new double[]{r[5], r[6], r[7]}; }
    }

    private static void pearlTick(Minecraft mc) {
        var p = mc.player;
        if (noGlide || glT0.length == 0 || p == null || mc.level == null || seekTarget >= 0 || restarting) return;
        int t = (int) clockT;
        if (glI > 0 && (glI >= glT0.length || glT0[glI - 1] > t)) glI = 0;                              // time went backwards
        while (glI < glT0.length && glT1[glI] < t) glI++;
        if (glI >= glT0.length || t < glT0[glI]) return;
        double u = (t - glT0[glI]) / (double) (glT1[glI] - glT0[glI]);                                 // 0..1 over the real flight time
        double[] a = glA[glI], b = glB[glI];
        double d = Math.sqrt((b[0] - a[0]) * (b[0] - a[0]) + (b[1] - a[1]) * (b[1] - a[1]) + (b[2] - a[2]) * (b[2] - a[2]));
        double arc = Math.min(25.0, d * 0.12) * 4.0 * u * (1.0 - u);                                   // thrown arc
        p.setPos(a[0] + (b[0] - a[0]) * u, a[1] + (b[1] - a[1]) * u + arc, a[2] + (b[2] - a[2]) * u);
        p.setDeltaMovement(0, 0, 0);
    }

    // ---------------------------------------------------------------- recipe book (v1.0.47)
    /** The recipe book is ALWAYS closed when an inventory / crafting table opens in a replay (it shifts the whole window: recorded clicks would miss).
     *  Done while no screen is open, so a screen is never changed under your eyes. */
    private static void syncRecipeBook(Minecraft mc) {
        if (mc.gui.screen() == null) RecipeBookSync.set(mc, false);
    }

    // ---------------------------------------------------------------- smooth cursor path
    /**
     * The recording was made at e.g. 20 fps, so the mouse cursor only has ~20 positions per second (GLFW hands over all events
     * of a frame at once). Replaying them as they are shows the cursor, the carried item, hover highlights and the player model
     * in the inventory moving at 20 fps even when the replay runs at 120. Here we build a smooth monotone curve through the
     * recorded cursor positions of the time a screen was open; onFrame() then moves the cursor along it every rendered frame.
     * Several events with the same millisecond (one recorded frame) are spread over the time since the previous frame.
     */
    private static void buildCursor() {
        cN = 0; cIdx = 0;
        ArrayList<double[]> raw = new ArrayList<>();   // t, x, y, startsRun
        int sp = 0;
        boolean prevValid = false;
        double lastT = -1e9;
        for (In e : inputs) {
            if (e.kind() != 3) continue;
            while (sp < states.size() && states.get(sp).ms() < e.ms()) sp++;   // sp = first state at/after the event
            boolean valid = sp > 0 && sp < states.size() && states.get(sp).sid() != 0 && states.get(sp - 1).sid() != 0;
            if (!valid) { prevValid = false; continue; }
            boolean brk = !prevValid || e.ms() - lastT > 200;
            raw.add(new double[]{e.ms(), e.d1(), e.d2(), brk ? 1 : 0});
            prevValid = true; lastT = e.ms();
        }
        // one sample per recorded frame (same ms): spread the events of a frame over the time since the previous frame
        ArrayList<double[]> out = new ArrayList<>();
        int i = 0;
        double prevT = 0; boolean havePrev = false;
        while (i < raw.size()) {
            int j = i;
            while (j + 1 < raw.size() && raw.get(j + 1)[0] == raw.get(i)[0] && raw.get(j + 1)[3] == 0) j++;
            int n = j - i + 1;
            double t = raw.get(i)[0];
            boolean runStart = raw.get(i)[3] != 0;
            if (runStart || !havePrev || t <= prevT) {
                double[] r = raw.get(j);
                out.add(new double[]{t, r[1], r[2], 1});
            } else {
                for (int k = 0; k < n; k++) {
                    double[] r = raw.get(i + k);
                    out.add(new double[]{prevT + (t - prevT) * (k + 1) / n, r[1], r[2], 0});
                }
            }
            prevT = t; havePrev = true;
            i = j + 1;
        }
        cN = out.size();
        cT = new double[cN]; cX = new double[cN]; cY = new double[cN]; cBrk = new boolean[cN];
        for (int k = 0; k < cN; k++) { double[] r = out.get(k); cT[k] = r[0]; cX[k] = r[1]; cY[k] = r[2]; cBrk[k] = r[3] != 0; }
    }

    private static double tangent(double[] y, int k) {
        boolean hp = k > 0 && !cBrk[k], hn = k + 1 < cN && !cBrk[k + 1];
        double d0 = hp ? (y[k] - y[k - 1]) / (cT[k] - cT[k - 1]) : 0, d1 = hn ? (y[k + 1] - y[k]) / (cT[k + 1] - cT[k]) : 0;
        if (!hp && !hn) return 0;
        if (!hp) return d1;
        if (!hn) return d0;
        if (d0 * d1 <= 0) return 0;                       // local extreme: flat, so the curve never overshoots
        double h0 = cT[k] - cT[k - 1], h1 = cT[k + 1] - cT[k], w1 = 2 * h1 + h0, w2 = h1 + 2 * h0;
        return (w1 + w2) / (w1 / d0 + w2 / d1);
    }

    private static double hermite(double[] y, int k, double s, double h) {
        double m0 = tangent(y, k) * h, m1 = tangent(y, k + 1) * h;
        double s2 = s * s, s3 = s2 * s;
        return (2 * s3 - 3 * s2 + 1) * y[k] + (s3 - 2 * s2 + s) * m0 + (-2 * s3 + 3 * s2) * y[k + 1] + (s3 - s2) * m1;
    }

    /** Cursor on the smooth path at time T (ms). False if T is not inside a continuous stretch of recorded cursor movement. */
    private static boolean cursorAt(double T) {
        if (cN < 2) return false;
        if (cIdx >= cN || cT[cIdx] > T) cIdx = 0;                                  // time went backwards: restart the search
        while (cIdx + 1 < cN && cT[cIdx + 1] <= T) cIdx++;
        int k = cIdx;
        if (k + 1 >= cN || cBrk[k + 1] || T < cT[k]) return false;
        double h = cT[k + 1] - cT[k], s = (T - cT[k]) / h;
        curX = hermite(cX, k, s, h); curY = hermite(cY, k, s, h);
        return true;
    }

    /** Put the cursor back on the exact recorded point before a click / scroll / key, so the game hits exactly what was hit. */
    private static void snapToRecorded(Minecraft mc, long win, double sx, double sy) {
        if (!smoothed || !haveRec) return;
        smoothed = false;
        if (((Object) mc.mouseHandler) instanceof MouseAccess mm) mm.guirec$move(win, ReplayExport.fixX(recX * sx, sx, sy, mc.getWindow().getWidth(), mc.getWindow().getHeight()), recY * sy);
    }

    private static net.minecraft.client.gui.screens.Screen lastScr;
    /**
     * v1.0.32: when the screen changes (a menu opens / you go back to the previous menu) the game puts the mouse in the CENTRE of the window;
     * the replayed cursor then sat there until the next recorded move (a held button even blocked the smoothing) and jumped to its real place
     * a moment later. Put it on the recorded place in the same frame instead.
     */
    private static void keepCursorOnScreenChange(Minecraft mc, St s) {
        var sc = mc.gui.screen();
        if (sc == lastScr) return;
        lastScr = sc;
        if (sc == null || paused || !haveRec || s.w() <= 0 || s.h() <= 0 || mc.mouseHandler.isMouseGrabbed()) return;
        double x = recX, y = recY;
        if (btnMask == 0 && cN >= 2 && cursorAt(clockT)) { x = curX; y = curY; }
        var w = mc.getWindow();
        if (!(((Object) mc.mouseHandler) instanceof MouseAccess mm)) return;
        long win = lastWindow != 0 ? lastWindow : w.handle();
        injecting = true;
        try { mm.guirec$move(win, ReplayExport.mapX(x, s.w(), s.h(), w.getWidth()), y * ReplayExport.ch(w.getHeight()) / s.h()); } finally { injecting = false; }
    }

    /** Every rendered frame: move the cursor along the smooth path (only while a screen is open and no button is held). */
    private static void smoothCursor(Minecraft mc, St s) {
        if (paused || cN < 2 || mc.gui.screen() == null || btnMask != 0 || s.w() <= 0 || s.h() <= 0 || mc.mouseHandler.isMouseGrabbed()) return;
        if (!cursorAt(clockT)) return;
        var w = mc.getWindow();
        double x = ReplayExport.mapX(curX, s.w(), s.h(), w.getWidth()), y = curY * ReplayExport.ch(w.getHeight()) / s.h();
        if (x == mc.mouseHandler.xpos() && y == mc.mouseHandler.ypos()) return;
        if (!(((Object) mc.mouseHandler) instanceof MouseAccess mm)) return;
        long win = lastWindow != 0 ? lastWindow : mc.getWindow().handle();
        injecting = true;
        try { mm.guirec$move(win, x, y); smoothed = true; } finally { injecting = false; }
    }

    // ---------------------------------------------------------------- start / stop
    public static void play(Minecraft mc, Path f) { play(mc, f, false); }

    /** Creates the in-memory connection that the recorded packets are fed into (the same for a start and for a restart). */
    private static void startConnection(Minecraft mc) throws Exception {
        status = "Loading replay...";
        connection = new Connection(PacketFlow.CLIENTBOUND);
        channel = new EmbeddedChannel();
        Connection.configureInMemoryPipeline(channel.pipeline(), PacketFlow.CLIENTBOUND);
        channel.pipeline().addLast(HandlerNames.PACKET_HANDLER, connection);
        connection.channelActive(channel.pipeline().context(connection));

        mc.gui.hud.getChat().clearMessages(false);   // every start / restart begins with an empty chat (no doubled lines)
        var user = mc.getUser();
        GameProfile profile = new GameProfile(user.getProfileId(), user.getName());
        CommonListenerCookie cookie = new CommonListenerCookie(
                new LevelLoadTracker(), profile,
                mc.getTelemetryManager().createWorldSessionManager(false, null, null, null),
                RegistryAccess.EMPTY, FeatureFlags.DEFAULT_FLAGS, "vanilla", null, null,
                new java.util.HashMap<>(), mc.gui.hud.getChat().storeState(), new java.util.HashMap<>(), ServerLinks.EMPTY, new java.util.HashMap<>(), false);
        var listener = new ClientConfigurationPacketListenerImpl(mc, connection, cookie);
        connection.setupInboundProtocol(ConfigurationProtocols.CLIENTBOUND, listener);
        connection.setupOutboundProtocol(ConfigurationProtocols.SERVERBOUND);
    }

    /** All replay positions back to the start (play and restart). */
    private static void resetPlayback() {
        interlude = false; ilScreenIx = -1; inputPrimed = false; ki = 0; injecting = false;
        btnMask = 0; haveRec = false; smoothed = false; cIdx = 0; heldKeys.clear();
        pgReset();
        oi = 0; clockT = 0; lastNs = 0; dtAvg = 0; injectingSound = false; injectingCrack = false;
        soundsInjected = 0; soundLast = "-"; java.util.Arrays.fill(recentId, null);
        startNs = System.nanoTime(); levelSeen = false;
        segSwitchPending = -1; segLoading = false;
        cutI = 0; holding = false;
        mi = 0; pi = 0; si = 0; ii = 0; jj = 0; tickNo = 0; lastSidSeen = 0; lastBreak = Long.MIN_VALUE; ourScreen = false; prevSwing = false; prevSwingTime = 0; noScreenSince = -1; containerSince = -1;
    }

    /** edit = open in the editor (timeline, jump, delete, split, save). */
    public static void play(Minecraft mc, Path f, boolean edit) {
        if (playing) return;
        if (ReplayRecorder.menuSessionRunning()) { status = "A full recording is running: press Stop rec first, then play."; return; }
        if (ReplayRecorder.isSaving(f)) { status = "This recording is still being saved - wait a few seconds, then press again."; return; }
        try {
            load(f);
            Clips.load(f);
            if (pkts.isEmpty()) { status = "Replay has no packets."; return; }
            startConnection(mc);
            hasInput = !inputs.isEmpty();
            resetPlayback();
            paused = false; seekTarget = -1; restartPending = false; restarting = false; readyMs = -1;
            hasMenu = menus != null && !menus.isEmpty() && menus.get(0).ms() < menuEndMs; menuPhase = false;   // v1.0.53: only menus BEFORE the first world start the replay in a menu
            if (hasMenu) {
                if (edit) clockT = Math.max(0, menuEndMs - 50);   // the editor starts at the world; the menus before it are skipped
                else menuPhase = true;                              // Play / Export: start in the recorded menu
            }
            try { Path dp = mc.gameDirectory.toPath().resolve("guirec").resolve("replay_debug.log"); Files.createDirectories(dp.getParent()); dbg = Files.newBufferedWriter(dp); dbgNext = 0; } catch (Exception ignored) { dbg = null; }
            ReplayEditor.end();
            if (edit) ReplayEditor.begin(f, totalMs);
            playing = true; expSeen = -1; farEntities(true); replayRd(true);
            ReplayRecorder.stop();
            if (menuPhase) openMenuScreen(mc);
        } catch (Throwable t) {
            t.printStackTrace();
            menuPhase = false; hasMenu = false;
            status = t instanceof OutOfMemoryError ? "Not enough memory to load this replay (the file is too big for this device)." : "Could not start replay: " + t;
            playing = false;
            pkts = null; states = null; invs = null; cinvs = null; inputs = null; outs = null; track = null;   // free the memory of a half loaded file
        }
    }

    public static void stop(Minecraft mc) {
        if (!playing) return;
        ReplayExport.finish(); farEntities(false); replayRd(false);
        playing = false; paused = false; seekTarget = -1; restartPending = false; ReplayEditor.end(); menuPhase = false; hasMenu = false; interlude = false; segLoading = false; segSwitchPending = -1;
        try { if (channel != null) channel.close(); } catch (Throwable ignored) {}
        channel = null; connection = null; track = null; pkts = null; states = null; invs = null; cinvs = null; inputs = null; outs = null; injecting = false;
        try { if (dbg != null) dbg.close(); } catch (Exception ignored) {} dbg = null;
        mc.disconnect(new TitleScreen(), false);
    }

    /**
     * The game left the replay by itself (pause menu > Disconnect, Save and Quit, the replayed server disconnecting...):
     * give up the replay state WITHOUT touching the connection again. Before, only F7 reset it, so after leaving any other way
     * "playing" stayed true: the next replay silently did nothing, and on a real server every hook kept cancelling the
     * mouse, keys, sounds and outgoing packets (= broken game / crash).
     */
    public static void onLeave() {
        if (!playing || restarting) return;     // a restart (jump backwards in the editor) disconnects on purpose
        if (interlude) return;
        // v1.0.54: the recorded "Back to server list" / kick left the world, nobody recorded a menu after it, but ANOTHER world follows in the file:
        // go straight on with that world (before: the replay ended right here, in the watch mode and in the export)
        if (pkts != null && segCur + 1 < segPi.length && (ReplayEditor.active || !(segCur < segIl.length && segIl[segCur]))) {
            if (segSwitchPending < 0) {
                segSwitchPending = segCur + 1;
                clockT = Math.max(clockT, segMs[segCur + 1]);
                skipInputs((int) clockT);
                status = "Loading the next world...";
                ring("recorded leave, no menus: going on with world " + (segCur + 1) + " clock=" + (int) clockT);
            }
            return;
        }
        // v1.0.53: the RECORDED click on "Disconnect" left the replayed server. The recording goes on in the menus: do not end the replay.
        if (pkts != null && menus != null && firstMenuAfter((int) clockT) >= 0) { try { enterInterlude(Minecraft.getInstance(), true); return; } catch (Throwable ignored) {} }
        if (ReplayExport.active) ReplayExport.noteEx("replay left by the game at t=" + (int) clockT + "/" + totalMs + " ms, packet " + pi + "/" + (pkts == null ? -1 : pkts.size()) + ", free heap MB=" + (Runtime.getRuntime().maxMemory() - Runtime.getRuntime().totalMemory() + Runtime.getRuntime().freeMemory()) / 1048576, new Throwable("who disconnected"));
        ReplayExport.finish(); farEntities(false); replayRd(false);
        playing = false; paused = false; seekTarget = -1; restartPending = false; ReplayEditor.end(); menuPhase = false; hasMenu = false; interlude = false; segLoading = false; segSwitchPending = -1;
        try { if (channel != null) channel.close(); } catch (Throwable ignored) {}
        channel = null; connection = null; track = null; pkts = null; states = null; invs = null; cinvs = null; inputs = null; outs = null;
        injecting = false; injectingSound = false; injectingCrack = false; cameraHookRan = false;
        try { if (dbg != null) dbg.close(); } catch (Exception ignored) {} dbg = null;
    }

    /** Safety net before starting a replay: a replay flag left over while no world is open is stale. */
    public static void cleanupStale(Minecraft mc) {
        if (playing && mc.level == null) onLeave();
    }

    // ---------------------------------------------------------------- once per game tick
    public static void onTick(Minecraft mc) {
        syncUiPause();
        if (!playing) return;
        try {
            // v1.0.28 watchdog: if the replayed world never appears (incomplete / broken file) the game used to sit on the loading screen forever
            if (!levelSeen && !menuPhase) {
                if (mc.level != null && mc.player != null) levelSeen = true;
                else if (!restartPending && System.nanoTime() - startNs > 60_000_000_000L) {
                    status = "The replay world did not load in 60 s: the recording is incomplete or too big. Details: guirec/replay_debug.log";
                    stop(mc);
                    mc.gui.setScreen(new RecorderScreen(mc.gui.screen()));
                    return;
                }
            }
            // a replay has no server, so "Loading terrain" can stay forever while the replay runs behind it: close it after 1 s
            var scr = mc.gui.screen();
            if (mc.level != null && mc.player != null && scr != null && scr.getClass().getName().endsWith(".LevelLoadingScreen")) {
                if (++loadingTicks >= 20) { loadingTicks = 0; mc.gui.setScreen(null); ring("loading screen closed by replay, clock=" + (int) clockT); }
            } else loadingTicks = 0;
            if (restartPending) { restartPending = false; doRestart(mc); return; }
            if (segSwitchPending >= 0) { int k = segSwitchPending; segSwitchPending = -1; enterSegment(mc, k); return; }   // v1.0.44: next world of the file
            if (readyMs < 0 && mc.level != null && mc.player != null && mc.gui.screen() == null) { readyMs = (int) clockT + 200; ring("world ready clock=" + (int) clockT + " seg=" + segCur); if (segCur < segReady.length) segReady[segCur] = readyMs; segLoading = false; }
            // the editor screen comes back by itself after a jump / when a replayed server menu replaced it
            if (ReplayEditor.wantEditor && ReplayEditor.active && seekTarget < 0 && mc.level != null && mc.player != null
                    && !(mc.gui.screen() instanceof ReplayEditorScreen) && !(mc.gui.screen() instanceof ClipScreen)
                    && (mc.gui.screen() == null || mc.gui.screen() instanceof AbstractContainerScreen<?> || mc.gui.screen() instanceof ChatScreen || mc.gui.screen() instanceof PauseScreen))
                mc.gui.setScreen(new ReplayEditorScreen(mc.gui.screen()));
            tickNo++;
            if (!interlude) { channel.releaseOutbound(); connection.tick(); pearlTick(mc); }
        } catch (Throwable t) {
            t.printStackTrace(); ReplayExport.noteEx("onTick", t);
            status = "Replay error: " + t;
            playing = false;
        }
    }

    // ---------------------------------------------------------------- v1.0.54: exact camera
    /** true = the camera moves exactly as you recorded it (no smoothing); false = the smooth camera (default). Set with the buttons in the export screen / editor. */
    public static volatile boolean exactCam;
    private static double camStrength = 1.0;

    private static CamTrack makeTrack() {
        int ns = states.size();
        double[] ts = new double[ns], tx = new double[ns], ty = new double[ns], tz = new double[ns], tyaw = new double[ns], tpit = new double[ns];
        for (int k = 0; k < ns; k++) {
            St s = states.get(k);
            ts[k] = s.ms(); tx[k] = s.x(); ty[k] = s.y(); tz[k] = s.z(); tyaw[k] = s.yaw(); tpit[k] = s.pitch();
        }
        return new CamTrack(ts, tx, ty, tz, tyaw, tpit, ns, camStrength, exactCam);
    }

    /** Switch between the smooth and the exact camera; a replay that is playing / paused in the editor changes at once. */
    public static void setExactCam(boolean v) {
        exactCam = v;
        FarChunks.save();
        try { if (playing && states != null && !states.isEmpty()) track = makeTrack(); } catch (Throwable t) { t.printStackTrace(); }
    }

    // ---------------------------------------------------------------- v1.0.55: auto-cut (editor)
    /** Stretches (editor ms) where the camera stood still for at least minMs and nothing was pressed (AFK, waiting). 0.5 s are kept at both ends. */
    public static List<int[]> findIdle(int minMs) {
        List<int[]> out = new ArrayList<>();
        if (states == null || states.size() < 2) return out;
        int n = states.size(), i = 0;
        while (i < n - 1) {
            St a = states.get(i);
            int j = i + 1;
            while (j < n) {
                St b = states.get(j);
                double dx = b.x() - a.x(), dy = b.y() - a.y(), dz = b.z() - a.z();
                if (dx * dx + dy * dy + dz * dz > 0.36 || Math.abs(Mth.wrapDegrees(b.yaw() - a.yaw())) > 5f || Math.abs(b.pitch() - a.pitch()) > 5f) break;
                j++;
            }
            int from = a.ms(), to = states.get(j - 1).ms();
            if (to - from >= minMs && !pressedBetween(from, to)) { out.add(new int[]{from + 500, to - 500}); i = j; }
            else i++;
        }
        return out;
    }

    private static boolean pressedBetween(int a, int b) {
        if (inputs == null) return false;
        for (In e : inputs) {
            if (e.ms() < a) continue;
            if (e.ms() > b) break;
            if ((e.kind() == 0 && e.i1() != 0) || (e.kind() == 2 && e.i3() != 0)) return true;
        }
        return false;
    }

    /** Worlds shorter than maxMs that are followed by another world (lobby / captcha / verification servers), with the menus after them. */
    public static List<int[]> findShortWorlds(int maxMs) {
        List<int[]> out = new ArrayList<>();
        if (segMs == null || segEnd == null || segMs.length < 2) return out;
        for (int k = 0; k + 1 < segMs.length && k < segEnd.length; k++)
            if (segEnd[k] - segMs[k] < maxMs) out.add(new int[]{k == 0 ? 0 : segMs[k], segMs[k + 1]});
        return out;
    }

    // ---------------------------------------------------------------- editor: jumping
    /** v1.0.54: a cut that ends in the pause between two worlds (server list, rejoin) goes on with the next WORLD, the menus in between are not shown. */
    private static int skipGap(int ms) {
        for (int k = 0; k + 1 < segMs.length && k < segEnd.length; k++)
            if (ms > segEnd[k] && ms < segMs[k + 1]) return segMs[k + 1];
        return ms;
    }

    /** Jump backwards: throw the replayed world away and load the replay again from 0 (then fast-forward to the target). */
    private static void doRestart(Minecraft mc) throws Exception {
        int k = segOf(restartTarget);                       // v1.0.44: only the world that contains the target is loaded again
        int base = segReady[k] >= 0 ? segReady[k] : (k == 0 ? 0 : segMs[k] + 300);
        int target = Math.max(restartTarget, base);          // before the world is ready it is not even there
        restarting = true; menuPhase = false;
        try {
            try { if (channel != null) channel.close(); } catch (Throwable ignored) {}
            mc.disconnect(new TitleScreen(), false);
        } finally { restarting = false; }
        startConnection(mc);
        resetPlayback();
        pi = segPi[k]; segCur = k; readyMs = segReady[k];
        seekTarget = target > 0 ? target : -1;
        if (seekTarget < 0) status = "";
    }

    /** v1.0.44: playing on into the next world of the file: the old connection is thrown away, a new one starts with that world's config packets. */
    private static void enterSegment(Minecraft mc, int k) throws Exception {
        restarting = true; menuPhase = false;
        try {
            try { if (channel != null) channel.close(); } catch (Throwable ignored) {}
            mc.disconnect(new TitleScreen(), false);
        } finally { restarting = false; }
        startConnection(mc);
        segCur = k; pi = segPi[k];
        levelSeen = false; readyMs = -1; startNs = System.nanoTime(); segLoading = true; interlude = false;
        ring("enterSegment "+k+" clock="+(int)clockT+" pi="+segPi[k]+" segMs="+segMs[k]);
        inputPrimed = false; injecting = false; heldKeys.clear(); btnMask = 0; haveRec = false; smoothed = false;
        lastBreak = Long.MIN_VALUE; ourScreen = false; prevSwing = false; prevSwingTime = 0; noScreenSince = -1; containerSince = -1; lastSidSeen = 0;
        status = "Loading the next world...";
    }

    /** Fast-forward: give the game every packet up to the target (in slices of ~120 ms per frame, v1.0.47: was 25 ms = 5x faster jumps), drop the input / sounds in between. */
    private static void seekStep(Minecraft mc) {
        long t0 = System.nanoTime();
        int target = seekTarget;
        try {
            if (segOf(target) != segCur) { restartTarget = target; seekTarget = -1; restartPending = true; return; }   // v1.0.44: the target is in another world
            while (true) {
                int pm = pi < pkts.size() ? pkts.get(pi).ms() : Integer.MAX_VALUE;
                if (pm > target) { finishSeek(mc, target); return; }
                if (System.nanoTime() - t0 > 120_000_000L) { clockT = Math.max(clockT, pm); skipInputs((int) clockT); status = "Seeking..."; return; }
                ChannelHandlerContext ctx = channel.pipeline().context(HandlerNames.DECODER);
                if (ctx == null) { finishSeek(mc, target); return; }
                apply(ctx, pkts.get(pi), true);
                pi++;
            }
        } catch (Throwable t) {
            t.printStackTrace(); ReplayExport.noteEx("seekStep", t);
            status = "Replay error: " + t;
            playing = false;
        }
    }

    private static void finishSeek(Minecraft mc, int target) {
        clockT = target; seekTarget = -1; lastNs = 0; dtAvg = 0; status = "";
        pgReset();
        skipInputs(target);
        releaseHeld(mc);
        // a screen that was open before the jump but was not open at the target time: close it (the recorded keys that closed it were skipped)
        if (states != null && !states.isEmpty() && mc.level != null && mc.player != null) {
            int k = Math.min(si, states.size() - 1);
            while (k + 1 < states.size() && states.get(k + 1).ms() <= target) k++;
            while (k > 0 && states.get(k).ms() > target) k--;
            if (states.get(k).sid() == 0 && (mc.gui.screen() instanceof AbstractContainerScreen<?> || mc.gui.screen() instanceof ChatScreen || mc.gui.screen() instanceof PauseScreen))
                mc.gui.setScreen(null);
        }
    }

    /** Drop recorded input / sounds / cracks older than F (a jump skips them), but remember which keys / buttons are still held. */
    private static void skipInputs(int F) {
        if (inputs == null) return;
        while (ki < inputs.size() && inputs.get(ki).ms() < F) {
            In e = inputs.get(ki++);
            if (e.kind() == 0) { if (e.i1() == 0) heldKeys.remove(e.i2()); else heldKeys.put(e.i2(), new int[]{e.i3(), e.i4()}); }
            else if (e.kind() == 2) { int b = e.i1(); if (b >= 0 && b < 31) { if (e.i3() == 0) btnMask &= ~(1 << b); else btnMask |= (1 << b); } }
            else if (e.kind() == 3) { recX = e.d1(); recY = e.d2(); haveRec = true; }
        }
        while (oi < outs.size() && outs.get(oi).ms() < F) oi++;
    }

    /** After a jump nothing may stay held down (a W / attack press whose release was skipped). */
    private static void releaseHeld(Minecraft mc) {
        if (heldKeys.isEmpty() && btnMask == 0) return;
        long win = lastWindow != 0 ? lastWindow : mc.getWindow().handle();
        injecting = true;
        try {
            if (((Object) mc.keyboardHandler) instanceof KbAccess k)
                for (var en : new ArrayList<>(heldKeys.entrySet())) k.guirec$key(win, 0, en.getKey(), en.getValue()[0], en.getValue()[1]);
            if (((Object) mc.mouseHandler) instanceof MouseAccess mm)
                for (int b = 0; b < 31; b++) if ((btnMask & (1 << b)) != 0) mm.guirec$button(win, b, 0, 0);
        } catch (Throwable ignored) {
        } finally { injecting = false; }
        heldKeys.clear(); btnMask = 0; smoothed = false;
    }

    // ---------------------------------------------------------------- ONE timeline for packets AND input
    /**
     * Packets and recorded input are processed together, strictly in the order (and at the millisecond) they happened,
     * at the start of every frame, exactly like the real game processes network tasks and input.
     * Heavy bursts (chunk loading) are spread over a few frames so the preview does not freeze.
     */
    private static void feed(Minecraft mc, int F) {
        if (segSwitchPending >= 0) return;
        blockedWhy = "";
        long t0 = System.nanoTime();
        long bytes = 0;   // packet bytes handed to the game this frame (chunk bursts are spread over several frames)
        // v1.0.24: join burst = like the real game: while the world is loading and for 20 s after it is ready, packets are applied with NO per-frame limit
        // (the real client does not spread chunk packets either). After that the lag-saving limits are back.
        final boolean burst = holding || ReplayExport.active || readyMs < 0 || F < readyMs + 20000;   // v1.0.40: an export has no real-time budget: every packet due is applied in THIS frame (no late / bunched movement)
        St sref = (states == null || states.isEmpty()) ? null : states.get(Math.min(si, states.size() - 1));
        var w = mc.getWindow();
        double sx = menuPhase && menuW > 0 ? ReplayExport.cw(w.getWidth()) / (double) menuW : sref != null && sref.w() > 0 ? ReplayExport.cw(w.getWidth()) / (double) sref.w() : 1.0;
        double sy = menuPhase && menuH > 0 ? ReplayExport.ch(w.getHeight()) / (double) menuH : sref != null && sref.h() > 0 ? ReplayExport.ch(w.getHeight()) / (double) sref.h() : 1.0;
        long win = lastWindow != 0 ? lastWindow : mc.getWindow().handle();
        try {
            while (true) {
                boolean ready = (mc.level != null && mc.player != null) || menuPhase;   // v1.0.35: menu phase = recorded input runs on the real menus
                if (ready && !menuPhase && !inputPrimed) {
                    while (ki < inputs.size() && inputs.get(ki).ms() < F - 100) ki++;   // skip what happened while loading
                    while (oi < outs.size() && outs.get(oi).ms() < F - 100) oi++;
                    inputPrimed = true;
                }
                int pm = pi < pkts.size() ? pkts.get(pi).ms() : Integer.MAX_VALUE;
                int im = hasInput && ready && ki < inputs.size() ? inputs.get(ki).ms() : Integer.MAX_VALUE;
                int om = ready && oi < outs.size() ? outs.get(oi).ms() : Integer.MAX_VALUE;
                int m = Math.min(pm, Math.min(im, om));
                if (m > F) break;
                if (!burst && System.nanoTime() - t0 > 4_000_000L && F - m < 400) break;   // time budget (unless we are far behind)
                if (pm <= im && pm <= om) {
                    if (segCur + 1 < segPi.length && pi == segPi[segCur + 1]) { segSwitchPending = segCur + 1; ring("feed reached next world: pi=" + pi + " clock=" + F); break; }   // v1.0.44: the next world starts here
                    // spread chunk bursts: a limited amount of packet data per frame, more allowed the further behind we are
                    // (order is never changed: we just stop here and continue next frame). No limit when >400 ms behind.
                    long behind = F - pm;
                    if (!burst && behind < 400 && bytes >= 40_000L + behind * 300L) break;
                    bytes += pkts.get(pi).data().length;
                    ChannelHandlerContext ctx = channel.pipeline().context(HandlerNames.DECODER);
                    if (ctx == null) { blockedWhy = "decoder missing: the protocol switch after packet #" + (pi - 1) + " did not finish"; break; }
                    apply(ctx, pkts.get(pi), isQuiet(pkts.get(pi)));
                    pi++;
                } else if (im <= om) {
                    In e = inputs.get(ki++);
                    if (menuPhase && menuOwnAt(e.ms())) continue;   // v1.0.39: clicks made in the mod's own menus are not replayed
                    injecting = true;
                    try {
                        switch (e.kind()) {
                            case 0 -> { snapToRecorded(mc, win, sx, sy);
                                if (e.i1() == 0) heldKeys.remove(e.i2()); else heldKeys.put(e.i2(), new int[]{e.i3(), e.i4()});
                                if (((Object) mc.keyboardHandler) instanceof KbAccess k) k.guirec$key(win, e.i1(), e.i2(), e.i3(), e.i4()); }
                            case 1 -> { if (((Object) mc.keyboardHandler) instanceof KbAccess k) k.guirec$char(win, e.i1()); }
                            case 2 -> {
                                snapToRecorded(mc, win, sx, sy);
                                int b = e.i1();
                                if (e.i3() != 0 && (b == 0 || b == 1 || b == 3)) clickMs = e.ms();   // remember WHEN this click happened (see repickAtClick)
                                if (b >= 0 && b < 31) { if (e.i3() == 0) btnMask &= ~(1 << b); else btnMask |= (1 << b); }
                                if (((Object) mc.mouseHandler) instanceof MouseAccess mm) mm.guirec$button(win, e.i1(), e.i2(), e.i3());
                            }
                            case 3 -> {
                                recX = e.d1(); recY = e.d2(); haveRec = true; smoothed = false;
                                if (((Object) mc.mouseHandler) instanceof MouseAccess mm) mm.guirec$move(win, ReplayExport.fixX(e.d1() * sx, sx, sy, w.getWidth(), w.getHeight()), e.d2() * sy);
                            }
                            case 4 -> { snapToRecorded(mc, win, sx, sy); if (((Object) mc.mouseHandler) instanceof MouseAccess mm) mm.guirec$scroll(win, e.d1(), e.d2()); }
                            default -> {}
                        }
                    } finally { injecting = false; }
                } else {
                    Out o = outs.get(oi++);
                    if (o.kind() == 7) {
                        try {
                            var source = net.minecraft.sounds.SoundSource.values()[Math.min(o.src(), net.minecraft.sounds.SoundSource.values().length - 1)];
                            float level = ReplayExport.active ? 1f : FarChunks.volumeFor(source);
                            float volume = level >= 1f ? o.vol() : Math.min(1f, o.vol()) * level;
                            var inst = new net.minecraft.client.resources.sounds.SimpleSoundInstance(
                                    net.minecraft.resources.Identifier.parse(o.id()),
                                    source,
                                    volume, o.pitch(), net.minecraft.util.RandomSource.create(), false, 0,
                                    net.minecraft.client.resources.sounds.SoundInstance.Attenuation.values()[Math.min(o.att(), 1)],
                                    o.x(), o.y(), o.z(), o.rel());
                            rememberInjected(o.id(), o.ms());
                            injectingSound = true;
                            try { soundLast = String.valueOf(mc.getSoundManager().play(inst)); } finally { injectingSound = false; }
                            soundsInjected++;
                        } catch (Throwable ex) { soundLast = "error: " + ex; }   // one bad sound must never stop the replay
                    } else if (mc.level != null && mc.player != null) {
                        injectingCrack = true;
                        try { mc.level.destroyBlockProgress(mc.player.getId(), BlockPos.of(o.pos()), o.stage()); }
                        finally { injectingCrack = false; }
                    }
                }
            }
            if (pi >= pkts.size() && F > pkts.get(pkts.size() - 1).ms() + 3000) status = "Replay finished. Press F7 to leave.";
        } catch (Throwable t) {
            t.printStackTrace(); ReplayExport.noteEx("feed", t);
            status = "Replay error: " + t;
            playing = false;
        }
    }

    /** v1.0.46: one line per second while a screen is open: replay clock vs the recorded cursor / input times, window sizes, recipe book, inventory position. */
    private static String cursorDiag(Minecraft mc, int F) {
        try {
            St sr = (states == null || states.isEmpty()) ? null : states.get(Math.min(si, states.size() - 1));
            String lay = "?";
            try {
                Object sc = mc.gui.screen();
                java.lang.reflect.Field fl = null;
                for (Class<?> c = sc.getClass(); c != null && fl == null; c = c.getSuperclass()) { try { fl = c.getDeclaredField("leftPos"); } catch (NoSuchFieldException ignored) {} }
                if (fl != null) { fl.setAccessible(true); lay = String.valueOf(fl.getInt(sc)); }
            } catch (Throwable ignored) {}
            String nextIn = (inputs != null && ki < inputs.size()) ? (inputs.get(ki).ms() + " kind=" + inputs.get(ki).kind()) : "-";
            String stMs = sr == null ? "-" : String.valueOf(sr.ms());
            double sx = curX, sy = curY; int sIdx = cIdx;      // cursorAt() writes these: put them back, the log must not change the replay
            boolean on = cursorAt(clockT);
            double lx = curX, ly = curY; curX = sx; curY = sy; cIdx = sIdx;
            var w = mc.getWindow();
            return String.format(java.util.Locale.ROOT,
                    "  cursor: clock=%.0f F=%d state.ms=%s nextInput.ms=%s pathOn=%b path=(%.1f,%.1f) rec=(%.1f,%.1f) mouse=(%.1f,%.1f) recWin=%dx%d win=%dx%d(fb) screenWin=%dx%d rb=%d leftPos=%s smoothed=%b btn=%d cN=%d%n",
                    clockT, F, stMs, nextIn, on, lx, ly, recX, recY, mc.mouseHandler.xpos(), mc.mouseHandler.ypos(),
                    sr == null ? 0 : sr.w(), sr == null ? 0 : sr.h(), w.getWidth(), w.getHeight(), w.getScreenWidth(), w.getScreenHeight(),
                    RecipeBookSync.isOpen(mc), lay, smoothed, btnMask, cN);
        } catch (Throwable t) { return "  cursor: diag failed " + t + "\n"; }
    }

    // v1.0.50: the replay sometimes freezes after a world change (server menu / reconnect). The cause is not known yet, so nothing is "fixed" here:
    // when the picture stands still for 3 s although the replay should run, a full dump is written to .minecraft/guirec/stall_debug.log (send that file).
    private static int wdPi = -1, wdKi = -1, wdClock = -1, wdDumps;
    private static long wdSince, wdLastDump;
    private static final java.util.ArrayDeque<String> RING = new java.util.ArrayDeque<>();
    /** world / segment events + a per-second summary are kept for the last 40 s and written into the dump */
    private static void ring(String s) { synchronized (RING) { RING.addLast(String.format("%tT ", System.currentTimeMillis()) + s); while (RING.size() > 80) RING.removeFirst(); } }

    private static void stallWatch(Minecraft mc, int now) {
        long t = System.currentTimeMillis();
        if (!playing || pkts == null || paused || seekTarget >= 0 || restartPending || menuPhase || holding || segSwitchPending >= 0 || ReplayExport.active) { wdSince = t; wdClock = now; return; }
        if (pi != wdPi || ki != wdKi) { wdPi = pi; wdKi = ki; wdClock = now; wdSince = t; return; }
        if (t - wdSince < 3000) return;
        boolean overdue = pi < pkts.size() && pkts.get(pi).ms() < now - 1500;     // packets are due and nobody takes them
        boolean frozen = Math.abs(now - wdClock) <= 50;                            // or the replay clock itself stands still
        if (!(overdue || frozen)) { wdSince = t; wdClock = now; return; }          // only a quiet moment of the recording
        if (wdDumps >= 6 || t - wdLastDump < 15000) return;
        wdLastDump = t; wdDumps++;
        try {
            Path p = mc.gameDirectory.toPath().resolve("guirec").resolve("stall_debug.log");
            Files.createDirectories(p.getParent());
            StringBuilder b = new StringBuilder();
            b.append("==== STALL #").append(wdDumps).append(" ").append(java.time.LocalDateTime.now()).append(" ====\n");
            b.append("clock=").append((int) clockT).append(" total=").append(totalMs).append(" paused=").append(paused).append(" uiPaused=").append(uiPaused).append(" seekTarget=").append(seekTarget)
             .append(" restartPending=").append(restartPending).append(" restarting=").append(restarting).append(" segLoading=").append(segLoading).append(" levelSeen=").append(levelSeen)
             .append(" readyMs=").append(readyMs).append(" userUi=").append(userUi).append(" primed=").append(inputPrimed).append(" injecting=").append(injecting).append(" hasInput=").append(hasInput).append('\n');
            b.append("pi=").append(pi).append("/").append(pkts.size()).append(" ki=").append(ki).append(" oi=").append(oi).append(" si=").append(si).append(" blockedWhy=").append(blockedWhy).append('\n');
            b.append("segCur=").append(segCur).append(" segPi=").append(java.util.Arrays.toString(segPi)).append(" segMs=").append(java.util.Arrays.toString(segMs)).append(" segReady=").append(java.util.Arrays.toString(segReady)).append('\n');
            b.append("level=").append(mc.level != null).append(" player=").append(mc.player != null).append(" screen=").append(mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getName())
             .append(" connected=").append(connection != null && connection.isConnected()).append(" channelOpen=").append(channel != null && channel.isOpen())
             .append(" pipeline=").append(channel == null ? "-" : channel.pipeline().names()).append('\n');
            for (int k = Math.max(0, pi - 6); k < Math.min(pkts.size(), pi + 8); k++)
                b.append(k == pi ? " >> " : "    ").append("pkt#").append(k).append(" ms=").append(pkts.get(k).ms()).append(" len=").append(pkts.get(k).data().length)
                 .append(" id=").append(pkts.get(k).data().length > 0 ? (pkts.get(k).data()[0] & 0xFF) : -1).append('\n');
            if (inputs != null) for (int k = Math.max(0, ki - 2); k < Math.min(inputs.size(), ki + 4); k++) b.append("    input#").append(k).append(" ms=").append(inputs.get(k).ms()).append(" kind=").append(inputs.get(k).kind()).append('\n');
            b.append("--- last events ---\n");
            synchronized (RING) { for (String r : RING) b.append(r).append('\n'); }
            b.append('\n');
            Files.writeString(p, b.toString(), java.nio.charset.StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            status = "The replay seems stuck: details were written to guirec/stall_debug.log";
        } catch (Throwable ignored) {}
    }

    /** One line per second into .minecraft/guirec/replay_debug.log: send this file if something does not replay right. */
    private static void debug(Minecraft mc, int F) {
        if (dbg == null) return;
        long nowMs = System.currentTimeMillis();
        if (nowMs < dbgNext) return;
        dbgNext = nowMs + 1000;
        ring("T=" + F + " pi=" + pi + " ki=" + ki + " level=" + (mc.level != null) + " screen=" + (mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName()) + " paused=" + paused + " seg=" + segCur);
        try {
            String hit = mc.hitResult == null ? "null" : mc.hitResult.getType().toString();
            dbg.write(String.format("T=%d pkt=%d/%d input=%d/%d out=%d/%d level=%b screen=%s grabbed=%b attackDown=%b hit=%s ground=%s slot=%s%n",
                    F, pi, pkts.size(), ki, inputs.size(), oi, outs.size(), mc.level != null,
                    mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName(),
                    mc.mouseHandler.isMouseGrabbed(), mc.options.keyAttack.isDown(), hit,
                    mc.player == null ? "-" : String.valueOf(mc.player.onGround()),
                    mc.player == null ? "-" : String.valueOf(mc.player.getInventory().getSelectedSlot())));
            dbg.write("  state: clock=" + (int) clockT + " paused=" + paused + " uiPaused=" + uiPaused + " seek=" + seekTarget + " restartPending=" + restartPending + " seg=" + segCur + "/" + segPi.length
                    + " segSwitchPending=" + segSwitchPending + " segLoading=" + segLoading + " levelSeen=" + levelSeen + " menuPhase=" + menuPhase + " userUi=" + userUi + " injecting=" + injecting + " primed=" + inputPrimed + "\n");
            dbg.write(String.format("  sounds: in file=%d played=%d last=%s%n", soundsLoaded, soundsInjected, soundLast));
            try {
                String nx = pi < pkts.size() ? ("#" + pi + " ms=" + pkts.get(pi).ms() + " len=" + pkts.get(pi).data().length + " id=" + (pkts.get(pi).data().length > 0 ? (pkts.get(pi).data()[0] & 0xFF) : -1)) : "-";
                String pv = pi > 0 ? ("#" + (pi - 1) + " ms=" + pkts.get(pi - 1).ms() + " len=" + pkts.get(pi - 1).data().length + " id=" + (pkts.get(pi - 1).data().length > 0 ? (pkts.get(pi - 1).data()[0] & 0xFF) : -1)) : "-";
                dbg.write("  diag: last=" + pv + " next=" + nx + " blocked=" + (blockedWhy.isEmpty() ? "no" : blockedWhy)
                        + " channelOpen=" + (channel != null && channel.isOpen()) + " connected=" + (connection != null && connection.isConnected())
                        + " pipeline=" + (channel == null ? "-" : channel.pipeline().names()) + " exportActive=" + ReplayExport.active + " ready=" + readyMs + "\n");
            } catch (Throwable ignored) {}
            if (mc.gui.screen() != null && mc.level != null) dbg.write(cursorDiag(mc, F));   // v1.0.46: why is the cursor / inventory off?
            if (mc.level != null) dbg.write(String.format("  chunks: loaded=%d renderDistance(option)=%d effective=%d%n",
                    mc.level.getChunkSource().getLoadedChunksCount(), mc.options.renderDistance().get(), mc.options.getEffectiveRenderDistance()));
            if (fN > 1) {
                double avg = fSum / fN, sd = Math.sqrt(Math.max(0, fSq / fN - avg * avg));
                dbg.write(String.format("  frames=%d (%.0f fps) frame-time avg=%.2f ms sd=%.2f ms max=%.1f ms%n", fN, 1000.0 / avg, avg, sd, fMax));
                fN = 0; fSum = 0; fSq = 0; fMax = 0;
            }
            dbg.flush();
        } catch (Exception ignored) {}
    }

    // ---------------------------------------------------------------- once per frame, BEFORE it is drawn
    public static void onFrame(Minecraft mc, float partial) {
        if (!playing || restartPending) return;
        syncUiPause();
        // smooth replay clock: real time between frames, but a long hitch (chunk loading) never makes time jump
        // The clock advances by a smoothed frame time (moving average), so a frame that merely STARTED a bit late/early
        // does not produce a camera step. The average keeps the total equal to real time (no drift).
        long nowNs = System.nanoTime();
        double before = clockT;
        if (lastNs == 0) lastNs = nowNs;
        double dt = (nowNs - lastNs) / 1_000_000.0;
        if (ReplayExport.active && (readyMs >= 0 || hasMenu) && !segLoading) {
            // video export: every rendered frame is exactly 1/fps of replay time (independent of how long rendering takes)
            lastNs = nowNs;
            if (!paused && seekTarget < 0 && expSeen != ReplayExport.frame) { expSeen = ReplayExport.frame; clockT += ReplayExport.stepMs(); }
        } else if (paused || seekTarget >= 0) {
            lastNs = nowNs;                                    // paused (editor open) or jumping: the clock does not run
        } else if (dt < 0.3 && clockT > 0) {
            // a second call inside the same frame (the game also renders extra frames when a screen opens): same time, no new step
        } else {
            lastNs = nowNs;
            if (dt < 1000.0) { fN++; fSum += dt; fSq += dt * dt; if (dt > fMax) fMax = dt; }
            if (dt > 40.0) {
                clockT += 40.0;                                    // hitch (chunk loading): time never jumps
            } else {
                dtAvg = dtAvg == 0 ? dt : dtAvg + (dt - dtAvg) * 0.15;
                clockT += dtAvg;
            }
        }
        // editor: a deleted part is skipped (its packets are still given to the game, see ReplayEdit)
        if (ReplayEditor.active && seekTarget < 0 && !paused) {
            int de = ReplayEditor.deletedEnd((int) clockT);
            if (de >= 0) seekTarget = Math.min(skipGap(de), Math.max(totalMs, (int) clockT));
        }
        if (seekTarget >= 0) seekStep(mc);
        holdAtCut(mc, before);
        // port fix: dead time BEFORE the world exists (e.g. a 29 s resource-pack wait inside the configuration phase of the recording)
        // is skipped, otherwise the replay sits on the title screen and the 30 s "world did not load" watchdog throws you out.
        if (!menuPhase && !paused && seekTarget < 0 && !ReplayExport.active && !segLoading && readyMs < 0 && !levelSeen
                && mc.level == null && pkts != null && pi < pkts.size()) {
            int nx = pkts.get(pi).ms();
            if (nx - clockT > 1500) clockT = nx - 200;
        }
        int now = (int) clockT;                                // whole ms only for packets / input / state lookup
        soundClock = now;
        try { ClipOverlay.frame(mc, now); } catch (Throwable ignored) {}
        if (menuPhase && !userUi) {   // v1.0.39: a mod screen that the recorded click opened (Watch out...) closes again: its input is skipped
            try { var sc0 = mc.gui.screen(); if (isOwnScreen(sc0)) sc0.onClose(); } catch (Throwable ignored) {}
        }
        if (interlude) {
            if (ilScreenIx >= 0 && mc.level == null) { int ix = ilScreenIx; ilScreenIx = -1; openMenuScreen(mc, ix); }
            if (segCur + 1 >= segPi.length && now >= totalMs) { interlude = false; menuPhase = false; status = "Replay finished. Press F7 to leave."; }   // the end of the recording
        } else if (menuPhase && (now >= menuEndMs || (mc.level != null && mc.player != null))) { menuPhase = false; inputPrimed = false; startNs = System.nanoTime(); }
        else if (!menuPhase && seekTarget < 0 && !restartPending && !segLoading && segSwitchPending < 0 && mc.level != null && segCur < segIl.length && segIl[segCur] && now > segEnd[segCur] + 200) {
            if (ReplayEditor.active) {      // v1.0.54: the editor never shows the menus between two worlds: straight on with the next world
                if (segCur + 1 < segPi.length) { segSwitchPending = segCur + 1; clockT = Math.max(clockT, segMs[segCur + 1]); skipInputs((int) clockT); }
            } else {
                try { enterInterlude(mc, false); } catch (Throwable t) { t.printStackTrace(); }      // this world is over, menus follow
            }
        }
        if (seekTarget < 0 && playing) feed(mc, now);
        try { stallWatch(mc, now); } catch (Throwable ignored) {}
        debug(mc, now);
        if (!playing || states == null || states.isEmpty() || mc.player == null || mc.level == null) return;
        boolean closedEdge = false;
        while (si + 1 < states.size() && states.get(si + 1).ms() <= now) {
            si++;
            int sd = states.get(si).sid();
            if (sd == 0 && lastSidSeen != 0) closedEdge = true;
            lastSidSeen = sd;
        }
        St s = states.get(si);
        var p = mc.player;

        // camera: sampled from the smooth cubic path at the exact (fractional) replay time
        track.evalSmoothVelocity(clockT);          // also leaves the camera for clockT in track.cur
        double[] c = track.cur;
        p.setPos(c[0], c[1], c[2]);
        float yaw = (float) c[3], pit = Mth.clamp((float) c[4], -90.0f, 90.0f);
        p.setYRot(yaw); p.setXRot(pit);
        p.setOldPosAndRot();                       // old = new, so the game's own partial-tick lerp cannot add a second, wrong blend
        p.setYHeadRot(yaw); p.yHeadRotO = yaw;
        // smooth real velocity (blocks per tick) so view-bobbing and the arm sway behave
        p.setDeltaMovement(track.vel[0], track.vel[1], track.vel[2]);
        p.getInventory().setSelectedSlot(s.slot());

        if (s.pose() >= 0) p.setOnGround((s.f2() & 16) != 0);   // block-breaking speed depends on being on the ground
        // sprint comes from the recording, not from re-simulated logic: the replay's own physics can drop sprint for a tick
        // (collision at the snapped position...) which makes the sprint FOV and view-bobbing flicker
        if (s.pose() >= 0 && p.isSprinting() != ((s.f2() & 1) != 0)) p.setSprinting((s.f2() & 1) != 0);
        // arm swing from the recording, in BOTH modes: while you hold attack the game restarts the swing every few ticks.
        // Re-running the game logic alone only swung once (the swing restart depends on the re-simulated block progress,
        // which does not match the recorded block breaks). p.swing() ignores a restart that comes too early, so no double swing.
        boolean swing = (s.flags() & 1) != 0;
        int swingTime = (s.flags() >> 2) & 7;
        if (swing && (!prevSwing || swingTime < prevSwingTime))
            { InteractionHand sh = (s.flags() & 2) != 0 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
              p.swing(sh, p.getItemInHand(sh).getAttackAnimation(), false); }
        prevSwing = swing; prevSwingTime = swingTime;

        // INVENTORY, in BOTH modes. The recording stores every change of the inventory / carried item / open chest exactly as
        // the client showed it (including the instant client-side result of your click, long before the server's answer).
        // Re-running the clicks alone can miss (slot hit slightly differently, menu not open yet...) and then the result only
        // shows when the recorded server packet arrives = "items appear late". Applying the recorded values at their time fixes that.
        // items the client changed itself (creative inventory, cursor item)
        try {
            while (ii < invs.size() && invs.get(ii).ms() <= now) {
                Inv e = invs.get(ii++);
                for (int k = 0; k < e.slots().length; k++) {
                    ItemStack st = ItemStack.OPTIONAL_STREAM_CODEC.decode(
                            new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(e.data()[k]), mc.level.registryAccess()));
                    int sl = e.slots()[k];
                    if (sl == 100) p.containerMenu.setCarried(st);
                    else if (sl < p.inventoryMenu.slots.size()) p.inventoryMenu.getSlot(sl).set(st);
                }
            }
        } catch (Throwable ex) { ex.printStackTrace(); }

        // item moves inside the open menu (chest, crafting table...)
        try {
            while (jj < cinvs.size() && cinvs.get(jj).ms() <= now) {
                Inv e = cinvs.get(jj);
                if (p.containerMenu.containerId != e.cid()) {
                    if (now - e.ms() > 1500) { jj++; continue; }   // menu never opened here: drop
                    break;                                          // menu packet not here yet: wait
                }
                for (int k = 0; k < e.slots().length; k++) {
                    int sl = e.slots()[k];
                    if (sl >= p.containerMenu.slots.size()) continue;
                    ItemStack st = ItemStack.OPTIONAL_STREAM_CODEC.decode(
                            new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(e.data()[k]), mc.level.registryAccess()));
                    p.containerMenu.getSlot(sl).set(st);
                }
                jj++;
            }
        } catch (Throwable ex) { ex.printStackTrace(); }

        // SAFETY NET for the open screen in input mode: the replayed keys normally close the inventory / chest. If a container
        // screen is STILL open although the recording has had no screen for a good while, close it (a missed key).
        // IMPORTANT: the grace time counts from the moment the replay's screen OPENED. A server menu (NPC / lobby compass) opens in
        // the replay from its packet slightly BEFORE the recorded screen state flips, so "recorded: no screen" is briefly true while
        // the menu is legitimately open; closing it then made menus flicker away or never show.
        boolean containerOpen = mc.gui.screen() instanceof AbstractContainerScreen<?>;
        if (containerOpen) { if (containerSince < 0) containerSince = now; } else containerSince = -1;
        if (s.sid() == 0) { if (noScreenSince < 0) noScreenSince = now; } else noScreenSince = -1;
        if (hasInput && containerOpen && noScreenSince >= 0 && now - Math.max(noScreenSince, containerSince) > 500) {
            p.closeContainer(); ourScreen = false; containerSince = -1;
        }

        updateGhost(mc, s);
        // safety net: the recording says the item was let go (shield lowered, bow shot...) but the replay is still using it
        if (hasInput && s.pose() >= 0 && p.isUsingItem() && (s.f2() & 4) == 0) {
            if (notUsingSince < 0 || now < notUsingSince) notUsingSince = now;
            else if (now - notUsingSince > 250) { p.stopUsingItem(); notUsingSince = -1; }
        } else notUsingSince = -1;
        if (hasInput) { syncRecipeBook(mc); keepCursorOnScreenChange(mc, s); smoothCursor(mc, s); return; }   // new recordings: the real game logic re-runs on the recorded input

        // ---- old recordings without input: best-effort emulation below ----
        // client-side body state: pose, sprint, sneak, eating / bow, block-break cracks
        if (s.pose() >= 0 && s.pose() < Pose.values().length) p.setPose(Pose.values()[s.pose()]);
        p.setSprinting((s.f2() & 1) != 0);
        p.setShiftKeyDown((s.f2() & 2) != 0);
        boolean using = (s.f2() & 4) != 0;
        if (using && !p.isUsingItem()) p.startUsingItem((s.f2() & 8) != 0 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
        else if (!using && p.isUsingItem()) p.stopUsingItem();
        if (s.brk() != Long.MIN_VALUE && s.stage() >= 0) {
            mc.level.destroyBlockProgress(p.getId(), BlockPos.of(s.brk()), s.stage());
            lastBreak = s.brk();
        } else if (lastBreak != Long.MIN_VALUE) {
            mc.level.destroyBlockProgress(p.getId(), BlockPos.of(lastBreak), -1);
            lastBreak = Long.MIN_VALUE;
        }

        if (ownUi()) return;      // v1.0.30: own screen open: the replay must not open / close screens or move the mouse now

        // screens
        String name = s.sid() == 0 ? "" : screens.getOrDefault(s.sid(), "");
        if (name.endsWith("CreativeModeInventoryScreen")) {
            if (!(mc.gui.screen() instanceof CreativeModeInventoryScreen)) {
                mc.gui.setScreen(new CreativeModeInventoryScreen(p, FeatureFlags.DEFAULT_FLAGS, true)); ourScreen = true;
            }
            if (mc.gui.screen() instanceof CreativeAccess ca) {
                String[] parts = s.extra().split(";", 3);
                try {
                    if (parts.length >= 1) ca.guirec$setTab(Integer.parseInt(parts[0]));
                    if (parts.length >= 2) ca.guirec$setScroll(Float.parseFloat(parts[1]));
                    if (parts.length >= 3) ca.guirec$setSearch(parts[2]);
                } catch (NumberFormatException ignored) {}
            }
        } else if (name.endsWith("InventoryScreen")) {
            if (!(mc.gui.screen() instanceof InventoryScreen)) { mc.gui.setScreen(new InventoryScreen(p)); ourScreen = true; }
        } else if (name.endsWith("PauseScreen")) {
            if (!(mc.gui.screen() instanceof PauseScreen)) { mc.gui.setScreen(new PauseScreen(true)); ourScreen = true; }
        } else if (name.endsWith("ChatScreen")) {
            if (!(mc.gui.screen() instanceof ChatScreen)) { mc.gui.setScreen(new ChatScreen("", false)); ourScreen = true; }
            if (mc.gui.screen() instanceof ChatAccess ca) ca.guirec$setText(s.extra());
        } else if (name.isEmpty() && mc.gui.screen() != null) {
            // recorded: no screen open. Close containers (the server never tells us when the player closes one).
            if (mc.gui.screen() instanceof AbstractContainerScreen<?>) { if (closedEdge) { p.closeContainer(); ourScreen = false; } }
            else if (ourScreen) { mc.gui.setScreen(null); ourScreen = false; }
        }

        if (mc.gui.screen() != null && s.w() > 0 && s.h() > 0 && mc.mouseHandler instanceof MouseAccess m) {
            var w = mc.getWindow();
            m.guirec$set(ReplayExport.mapX(s.mx(), s.w(), s.h(), w.getWidth()), s.my() * ReplayExport.ch(w.getHeight()) / s.h());
        }
    }
}
