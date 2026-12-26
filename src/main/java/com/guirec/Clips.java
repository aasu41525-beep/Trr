package com.guirec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * v1.0.49: clips of the replay editor = text on the picture and Minecraft sound effects, each with a start time (text also an end time).
 * They are stored next to the replay in "<replay>.guirec.clips" (a plain text file), so the original recording is never changed.
 * While a replay plays (watching, editing or exporting) the clips of THAT file are shown / played.
 */
public final class Clips {
    private Clips() {}

    public static final class Clip {
        public int type;                    // 0 = text, 1 = sound effect
        public int start, end = 3000;       // ms on the replay timeline (a sound only uses start)
        public String text = "Your text";   // "|" = new line
        public int font, in = 1, out = 1, loop;
        public int color = 0xFFFFFF;
        public float size = 2f, px = 0.5f, py = 0.5f;   // size = text scale, px / py = centre of the text (0..1 of the screen)
        public int flags = F_SHADOW;
        public String sound = "entity.player.levelup";
        public float vol = 1f, pitch = 1f;

        public Clip copy() {
            Clip c = new Clip();
            c.type = type; c.start = start; c.end = end; c.text = text; c.font = font; c.in = in; c.out = out; c.loop = loop;
            c.color = color; c.size = size; c.px = px; c.py = py; c.flags = flags; c.sound = sound; c.vol = vol; c.pitch = pitch;
            return c;
        }
    }

    public static final int F_BOLD = 1, F_ITALIC = 2, F_UNDER = 4, F_STRIKE = 8, F_SHADOW = 16, F_OUTLINE = 32, F_BOX = 64;
    public static final String[] FLAG_NAMES = {"Bold", "Italic", "Underline", "Strike", "Shadow", "Outline", "Box"};

    /** The clips of the replay that plays right now (edited live by the editor). */
    public static volatile List<Clip> active = new ArrayList<>();
    /** The editor changed clips since the replay was loaded (so Save is worth it even without a cut). */
    public static volatile boolean dirty;

    // ---------------------------------------------------------------- choices (shown in the clip screen)
    /** id = font file in assets/guirec/font (null namespace part = "guirec:"), or a vanilla font with "minecraft:" in front. */
    public static final String[][] FONTS = {
            {"Minecraft", ""},
            {"Minecraft uniform", "minecraft:uniform"},
            {"Enchanting table", "minecraft:alt"},
            {"Illager runes", "minecraft:illageralt"},
            {"Minecraft TTF", "guirec:minecraft_ttf"},
            {"Baby Gemoy", "guirec:baby_gemoy"},
            {"Christmas Berries", "guirec:christmas_berries"},
            {"Cyber Gaming", "guirec:cyber_gaming"},
            {"Human Rarity", "guirec:human_rarity"},
            {"Jambro", "guirec:jambro"},
            {"Jelly Funny", "guirec:jelly_funny"},
            {"Mevisto", "guirec:mevisto"},
            {"Monsterkins", "guirec:monsterkins"},
            {"Neivak", "guirec:neivak"},
            {"Offwhite", "guirec:offwhite"},
            {"Offwhite outline", "guirec:offwhite_outline"},
            {"PGR Bubblegum", "guirec:pgr_bubblegum"},
    };

    /** appear / disappear animations (same list for "in" and "out") */
    public static final String[] ANIMS = {
            "None", "Fade", "From left", "From right", "Rise", "Drop", "Zoom", "Big zoom", "Pop", "Spin", "Swing",
            "Typewriter", "Wave letters", "Pop letters", "Stretch", "Bounce"};

    /** effects that keep going while the text is on screen */
    public static final String[] LOOPS = {
            "None", "Pulse", "Shake", "Wave", "Rainbow", "Blink", "Float", "Swing", "Glitch", "Heartbeat", "Jelly", "Flicker", "Gradient", "Neon glow"};

    public static final int[] COLORS = {
            0xFFFFFF, 0xFFD700, 0xFFAA00, 0xFF5555, 0xFF0000, 0xAA0000, 0xFF55FF, 0xAA00AA, 0x5555FF, 0x0000AA, 0x55FFFF,
            0x00AAAA, 0x55FF55, 0x00AA00, 0xFFFF55, 0xAAAAAA, 0x555555, 0x000000, 0xF9801D, 0x3AB3DA, 0x80C71F, 0xC74EBD,
            0xFED83D, 0xB02E26};
    public static final String[] COLOR_NAMES = {
            "White", "Gold", "Orange", "Light red", "Red", "Dark red", "Pink", "Purple", "Blue", "Dark blue", "Aqua",
            "Teal", "Lime", "Green", "Yellow", "Grey", "Dark grey", "Black", "Orange 2", "Sky blue", "Leaf green", "Magenta",
            "Sun yellow", "Brick"};

    public static final float[] SIZES = {0.5f, 0.75f, 1f, 1.5f, 2f, 2.5f, 3f, 4f, 5f, 6f, 8f, 10f, 12f};

    /** {label, vanilla sound event id}. A sound that this Minecraft version does not know is simply silent. */
    public static final String[][] SOUNDS = {
            {"Level up", "entity.player.levelup"},
            {"XP orb", "entity.experience_orb.pickup"},
            {"Achievement", "ui.toast.challenge_complete"},
            {"Toast in", "ui.toast.in"},
            {"Button click", "ui.button.click"},
            {"Totem", "item.totem.use"},
            {"Explosion", "entity.generic.explode"},
            {"Thunder", "entity.lightning_bolt.thunder"},
            {"Lightning hit", "entity.lightning_bolt.impact"},
            {"Creeper hiss", "entity.creeper.primed"},
            {"TNT fuse", "entity.tnt.primed"},
            {"Ender teleport", "entity.enderman.teleport"},
            {"Enderman scream", "entity.enderman.scream"},
            {"Dragon growl", "entity.ender_dragon.growl"},
            {"Dragon death", "entity.ender_dragon.death"},
            {"Wither spawn", "entity.wither.spawn"},
            {"Wither shoot", "entity.wither.shoot"},
            {"Warden boom", "entity.warden.sonic_boom"},
            {"Ghast scream", "entity.ghast.scream"},
            {"Blaze shoot", "entity.blaze.shoot"},
            {"Zombie", "entity.zombie.ambient"},
            {"Skeleton", "entity.skeleton.ambient"},
            {"Spider", "entity.spider.ambient"},
            {"Villager yes", "entity.villager.yes"},
            {"Villager no", "entity.villager.no"},
            {"Villager hmm", "entity.villager.ambient"},
            {"Villager trade", "entity.villager.trade"},
            {"Pig", "entity.pig.ambient"},
            {"Cow", "entity.cow.ambient"},
            {"Chicken egg", "entity.chicken.egg"},
            {"Cat meow", "entity.cat.ambient"},
            {"Wolf howl", "entity.wolf.howl"},
            {"Fox screech", "entity.fox.screech"},
            {"Goat horn scream", "entity.goat.screaming.ambient"},
            {"Bell", "block.bell.use"},
            {"Anvil land", "block.anvil.land"},
            {"Chest open", "block.chest.open"},
            {"Chest close", "block.chest.close"},
            {"Beacon on", "block.beacon.activate"},
            {"Beacon off", "block.beacon.deactivate"},
            {"Portal travel", "block.portal.travel"},
            {"Portal ambient", "block.portal.ambient"},
            {"Glass break", "block.glass.break"},
            {"Amethyst chime", "block.amethyst_block.chime"},
            {"Respawn anchor", "block.respawn_anchor.charge"},
            {"Note bell", "block.note_block.bell"},
            {"Note harp", "block.note_block.harp"},
            {"Note pling", "block.note_block.pling"},
            {"Note bass", "block.note_block.bass"},
            {"Note bass drum", "block.note_block.basedrum"},
            {"Note snare", "block.note_block.snare"},
            {"Note hat", "block.note_block.hat"},
            {"Note guitar", "block.note_block.guitar"},
            {"Note flute", "block.note_block.flute"},
            {"Note chime", "block.note_block.chime"},
            {"Note xylophone", "block.note_block.xylophone"},
            {"Note bit", "block.note_block.bit"},
            {"Note banjo", "block.note_block.banjo"},
            {"Note cow bell", "block.note_block.cow_bell"},
            {"Crit hit", "entity.player.attack.crit"},
            {"Sword sweep", "entity.player.attack.sweep"},
            {"Strong hit", "entity.player.attack.strong"},
            {"Player hurt", "entity.player.hurt"},
            {"Player death", "entity.player.death"},
            {"Burp", "entity.player.burp"},
            {"Eat", "entity.generic.eat"},
            {"Item pickup", "entity.item.pickup"},
            {"Arrow hit", "entity.arrow.hit_player"},
            {"Bow shoot", "entity.arrow.shoot"},
            {"Trident thunder", "item.trident.thunder"},
            {"Firework blast", "entity.firework_rocket.blast"},
            {"Firework launch", "entity.firework_rocket.launch"},
            {"Fishing splash", "entity.fishing_bobber.splash"},
            {"Splash", "entity.generic.splash"},
            {"Enchant", "block.enchantment_table.use"},
            {"Firecharge", "item.firecharge.use"},
            {"Elytra", "item.elytra.flying"},
            {"Ender pearl throw", "entity.ender_pearl.throw"},
            {"Shield block", "item.shield.block"},
            {"Door open", "block.wooden_door.open"},
            {"Piston", "block.piston.extend"},
            {"Lever", "block.lever.click"},
            {"Pressure plate", "block.stone_pressure_plate.click_on"},
            {"Music disc 13", "music_disc.13"},
    };

    // ---------------------------------------------------------------- storage
    public static Path sidecar(Path replay) { return replay.resolveSibling(replay.getFileName().toString() + ".clips"); }

    private static String esc(String s) { return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", ""); }
    private static String unesc(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) { char n = s.charAt(++i); b.append(n == 't' ? '\t' : n == 'n' ? '\n' : n); }
            else b.append(c);
        }
        return b.toString();
    }

    public static void load(Path replay) {
        List<Clip> out = new ArrayList<>();
        dirty = false;
        try {
            Path f = sidecar(replay);
            if (Files.isRegularFile(f)) {
                for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    if (line.startsWith("LMCCLIPS")) continue;
                    String[] p = line.split("\t", -1);
                    try {
                        Clip c = new Clip();
                        if (p[0].equals("T") && p.length >= 13) {
                            c.type = 0; c.start = Integer.parseInt(p[1]); c.end = Integer.parseInt(p[2]); c.font = Integer.parseInt(p[3]);
                            c.in = Integer.parseInt(p[4]); c.out = Integer.parseInt(p[5]); c.loop = Integer.parseInt(p[6]);
                            c.color = Integer.parseInt(p[7]); c.size = Float.parseFloat(p[8]); c.px = Float.parseFloat(p[9]); c.py = Float.parseFloat(p[10]);
                            c.flags = Integer.parseInt(p[11]); c.text = unesc(p[12]);
                        } else if (p[0].equals("S") && p.length >= 5) {
                            c.type = 1; c.start = Integer.parseInt(p[1]); c.vol = Float.parseFloat(p[2]); c.pitch = Float.parseFloat(p[3]); c.sound = unesc(p[4]);
                        } else continue;
                        out.add(c);
                    } catch (RuntimeException ignored) {}
                }
            }
        } catch (Exception ignored) {}
        active = out;
    }

    public static void write(Path replay, List<Clip> list) throws IOException {
        Path f = sidecar(replay);
        if (list.isEmpty()) { Files.deleteIfExists(f); return; }
        List<String> l = new ArrayList<>();
        l.add("LMCCLIPS1");
        for (Clip c : list) {
            if (c.type == 0)
                l.add("T\t" + c.start + "\t" + c.end + "\t" + c.font + "\t" + c.in + "\t" + c.out + "\t" + c.loop + "\t" + c.color + "\t" + c.size + "\t" + c.px + "\t" + c.py + "\t" + c.flags + "\t" + esc(c.text));
            else
                l.add("S\t" + c.start + "\t" + c.vol + "\t" + c.pitch + "\t" + esc(c.sound));
        }
        Files.write(f, l, StandardCharsets.UTF_8);
    }

    /**
     * Same time shift as ReplayEdit.write: what is deleted is cut out of the timeline. A time inside a deleted part moves to where that part was.
     */
    public static int mapTime(List<int[]> removed, int t) {
        List<int[]> rm = new ArrayList<>();
        for (int[] r : removed) if (r[1] > r[0]) rm.add(new int[]{Math.max(0, r[0]), r[1]});
        rm.sort(Comparator.comparingInt((int[] r) -> r[0]));
        List<int[]> m = new ArrayList<>();
        for (int[] r : rm) {
            if (!m.isEmpty() && r[0] <= m.get(m.size() - 1)[1]) m.get(m.size() - 1)[1] = Math.max(m.get(m.size() - 1)[1], r[1]);
            else m.add(new int[]{r[0], r[1]});
        }
        long before = 0;
        for (int[] r : m) {
            if (t < r[0]) break;
            if (t < r[1]) return (int) (r[0] - before);
            before += r[1] - r[0];
        }
        return (int) Math.max(0, t - before);
    }

    /** Writes the clips for the NEW edited file: times moved by the deleted parts, clips that were completely deleted dropped. */
    public static int writeMapped(Path newReplay, List<Clip> list, List<int[]> removed) throws IOException {
        List<Clip> out = new ArrayList<>();
        for (Clip c : list) {
            Clip n = c.copy();
            n.start = mapTime(removed, c.start);
            if (c.type == 0) {
                n.end = mapTime(removed, c.end);
                if (n.end - n.start < 100) continue;
            } else {
                // a sound that starts inside a deleted part is gone with it
                boolean inside = false;
                for (int[] r : removed) if (c.start >= Math.min(r[0], r[1]) && c.start < Math.max(r[0], r[1])) inside = true;
                if (inside) continue;
            }
            out.add(n);
        }
        write(newReplay, out);
        return out.size();
    }

    public static String fmt(int ms) { return ReplayEditor.fmt(ms); }
}
