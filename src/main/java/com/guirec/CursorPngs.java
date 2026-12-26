package com.guirec;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * Custom cursor PNGs (up to 1024x1024).
 *  - Folder .minecraft/guirec/cursor_pngs (made when the game starts): put any .png cursor pictures there (any size up to 1024x1024, transparent
 *    background works; the picture does not have to be square).
 *  - In the game: Recorder menu -> Settings -> "Cursor PNGs": every file is a card. Click a card = use it as your cursor. On the right you can edit it:
 *    the click point (hot spot, click inside the big picture) and the size of this cursor.
 *  - The picture is drawn so that its LONGEST side is as big as the 16x16 cursors (so the normal "Cursor size" slider still works);
 *    the per-cursor "Size" multiplier (x0.25 .. x4) is on top of that.
 *  - Hot spot and size are kept per file in .minecraft/guirec/cursor_png.properties. A file that is changed on disk is loaded again by itself.
 */
public final class CursorPngs {
    private CursorPngs() {}

    public static final int MAX = 1024;
    public static final String PREFIX = "png:";

    public record Tex(Identifier id, int w, int h) {}
    private record Loaded(Identifier id, int w, int h, long mtime) {}

    private static final Map<String, Loaded> loaded = new LinkedHashMap<>(16, 0.75f, true);   // access order = least recently used first
    private static final java.util.Set<String> failed = new java.util.HashSet<>();
    private static final Map<String, Long> lastCheck = new HashMap<>();
    private static final Map<String, String> fileError = new HashMap<>();
    private static final int KEEP = 64;                                                        // textures kept at the same time

    private static final Map<String, float[]> cfg = new HashMap<>();                          // file -> {hotX 0..1, hotY 0..1, scale}

    public static Path dir() { return Minecraft.getInstance().gameDirectory.toPath().resolve("guirec").resolve("cursor_pngs"); }
    private static Path cfgFile() { return Minecraft.getInstance().gameDirectory.toPath().resolve("guirec").resolve("cursor_png.properties"); }

    /** Game start: make the folder (+ a short README) and read the saved hot spots / sizes. */
    public static void init() {
        try {
            Path d = dir();
            Files.createDirectories(d);
            Path readme = d.resolve("README.txt");
            if (!Files.exists(readme)) Files.writeString(readme,
                    "LMC Recorder - custom cursor PNGs\n\n"
                  + "Put cursor pictures here (.png, any size up to 1024x1024, transparent background is fine).\n"
                  + "In the game: F8 -> Settings -> Cursor PNGs -> click a picture to use it.\n"
                  + "There you can also set the click point (hot spot) and the size of each cursor.\n"
                  + "The picture is drawn so that its longest side is as big as a normal cursor; the \"Cursor size\" slider makes all cursors bigger / smaller.\n");
        } catch (Throwable ignored) {}
        try {
            Path p = cfgFile();
            if (Files.exists(p)) {
                Properties pr = new Properties();
                try (InputStream i = Files.newInputStream(p)) { pr.load(i); }
                for (String k : pr.stringPropertyNames()) {
                    if (!k.endsWith(".png.hot")) continue;
                    String f = k.substring(0, k.length() - 4);
                    try {
                        String[] h = pr.getProperty(k).split(",");
                        float sc = Float.parseFloat(pr.getProperty(f + ".size", "1").trim());
                        cfg.put(f, new float[] { clamp01(Float.parseFloat(h[0].trim())), clamp01(Float.parseFloat(h[1].trim())), clampScale(sc) });
                    } catch (Exception ignored) {}
                }
            }
        } catch (Throwable ignored) {}
    }

    private static float clamp01(float v) { return Math.max(0f, Math.min(1f, v)); }
    private static float clampScale(float v) { return Math.max(0.25f, Math.min(4f, v)); }

    private static void save() {
        try {
            Properties pr = new Properties();
            for (var e : cfg.entrySet()) {
                float[] c = e.getValue();
                pr.setProperty(e.getKey() + ".hot", c[0] + "," + c[1]);
                pr.setProperty(e.getKey() + ".size", String.valueOf(c[2]));
            }
            Path p = cfgFile();
            Files.createDirectories(p.getParent());
            try (var o = Files.newOutputStream(p)) { pr.store(o, "LMC Recorder cursor PNGs: hot spot (0..1 of the picture) and size per file"); }
        } catch (Throwable ignored) {}
    }

    private static float[] of(String file) { return cfg.getOrDefault(file, new float[] { 0f, 0f, 1f }); }
    public static float hotX(String file) { return of(file)[0]; }
    public static float hotY(String file) { return of(file)[1]; }
    public static float sizeOf(String file) { return of(file)[2]; }

    public static void setHot(String file, float x, float y) {
        float[] c = of(file).clone();
        c[0] = clamp01(x); c[1] = clamp01(y);
        cfg.put(file, c);                 // in memory only (called while dragging); commit() writes the file
    }

    /** writes hot spots / sizes to disk */
    public static void commit() { save(); }

    public static void setSize(String file, float s) {
        float[] c = of(file).clone();
        c[2] = clampScale(Math.round(s * 100f) / 100f);
        cfg.put(file, c); save();
    }

    public static void resetEdit(String file) { cfg.remove(file); save(); }

    public static List<String> list() {
        List<String> out = new ArrayList<>();
        try (var s = Files.list(dir())) {
            s.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png"))
             .map(p -> p.getFileName().toString()).sorted(String.CASE_INSENSITIVE_ORDER).forEach(out::add);
        } catch (Throwable ignored) {}
        return out;
    }

    public static boolean isSelected(String file) { return (PREFIX + file).equals(CursorStyle.selected); }
    public static void use(String file) { CursorStyle.select(PREFIX + file); }

    public static void forgetCache() { failed.clear(); fileError.clear(); lastCheck.clear(); }
    /** why this file cannot be shown ("" = fine) */
    public static String errorOf(String file) { return fileError.getOrDefault(file, ""); }

    /** Texture of a file in the folder (loaded on first use / when the file changed), or null. Render thread only. */
    public static Tex texture(String file) {
        try {
            long now = System.currentTimeMillis();
            Loaded cached = loaded.get(file);
            Long lc = lastCheck.get(file);
            if (lc != null && now - lc < 1000) return cached != null ? new Tex(cached.id(), cached.w(), cached.h()) : null;   // a file is looked at once per second
            lastCheck.put(file, now);
            Path p = dir().resolve(file);
            if (!Files.isRegularFile(p)) { fileError.put(file, "file not found"); return null; }
            long mt = Files.getLastModifiedTime(p).toMillis();
            if (cached != null && cached.mtime() == mt) return new Tex(cached.id(), cached.w(), cached.h());
            String key = file + "@" + mt;
            if (failed.contains(key)) return null;
            Minecraft mc = Minecraft.getInstance();
            NativeImage img;
            try (InputStream in = Files.newInputStream(p)) { img = NativeImage.read(in); }
            int w = img.getWidth(), h = img.getHeight();
            if (w < 1 || h < 1 || w > MAX || h > MAX) {
                fileError.put(file, "max " + MAX + "x" + MAX + " (is " + w + "x" + h + ")");
                img.close(); failed.add(key); return null;
            }
            String safe = file.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "_");
            Identifier id = Identifier.parse("guirec:cursor_pngs/" + safe + "_" + Integer.toHexString(file.hashCode()) + "_" + Long.toHexString(mt));
            if (cached != null) { try { mc.getTextureManager().release(cached.id()); } catch (Throwable ignored) {} }
            final String label = "LMC cursor " + file;
            mc.getTextureManager().register(id, new DynamicTexture(() -> label, img));
            loaded.put(file, new Loaded(id, w, h, mt));
            fileError.remove(file);
            trim(file);
            return new Tex(id, w, h);
        } catch (Throwable t) {
            fileError.put(file, t.getClass().getSimpleName());
            failed.add(file + "@0");
            return null;
        }
    }

    /** keeps at most KEEP textures (the ones used longest ago are released) */
    private static void trim(String keep) {
        try {
            while (loaded.size() > KEEP) {
                var it = loaded.entrySet().iterator();
                var e = it.next();
                if (e.getKey().equals(keep)) { if (!it.hasNext()) break; e = it.next(); }
                try { Minecraft.getInstance().getTextureManager().release(e.getValue().id()); } catch (Throwable ignored) {}
                lastCheck.remove(e.getKey());
                loaded.remove(e.getKey());
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Draws the cursor picture with its hot spot at (0,0) of the current matrix (the caller already moved to the mouse and scaled by cursorSize / 8,
     * so 16 units = a normal cursor). Returns false if the file cannot be loaded (the caller then draws the arrow).
     */
    public static boolean draw(GuiGraphicsExtractor g, String file) {
        Tex t = texture(file);
        if (t == null) return false;
        float s = 16f * sizeOf(file) / Math.max(t.w(), t.h());
        g.pose().pushMatrix();
        g.pose().scale(s, s);
        g.pose().translate(-hotX(file) * t.w(), -hotY(file) * t.h());
        g.blit(RenderPipelines.GUI_TEXTURED, t.id(), 0, 0, 0f, 0f, t.w(), t.h(), t.w(), t.h(), t.w(), t.h(), 0xFFFFFFFF);
        g.pose().popMatrix();
        return true;
    }
}
