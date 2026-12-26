package com.guirec;

import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * v1.0.49: makes an empty resource pack ".minecraft/resourcepacks/LMC-Fonts" with the folder assets/guirec/font inside. The clip editor
 * lists 13 extra fonts by file name; this build does not contain them (their licences forbid giving them away), so you put your own
 * .ttf / .otf files with those names into that folder and turn the pack on (Options > Resource Packs). Nothing is overwritten.
 */
public final class FontFolder {
    private FontFolder() {}

    public static void init() {
        try {
            Path pack = FabricLoader.getInstance().getGameDir().resolve("resourcepacks").resolve("LMC-Fonts");
            Path fonts = pack.resolve("assets").resolve("guirec").resolve("font");
            Files.createDirectories(fonts);
            Path mc = pack.resolve("pack.mcmeta");
            if (!Files.exists(mc))
                Files.writeString(mc, "{\"pack\":{\"description\":\"LMC Recorder: your own fonts\",\"pack_format\":64,\"min_format\":0,\"max_format\":9999,\"supported_formats\":{\"min_inclusive\":0,\"max_inclusive\":9999}}}", StandardCharsets.UTF_8);
            Path rd = pack.resolve("README.txt");
            if (!Files.exists(rd))
                Files.writeString(rd, String.join("\n",
                        "Put font files here: assets/guirec/font/",
                        "",
                        "Names the clip editor knows (any of .ttf / .otf):",
                        "  minecraft_ttf, baby_gemoy, christmas_berries, cyber_gaming, human_rarity, jambro, jelly_funny, mevisto,",
                        "  monsterkins, neivak, offwhite, offwhite_outline, pgr_bubblegum",
                        "Example: assets/guirec/font/neivak.ttf",
                        "",
                        "Then: Options > Resource Packs > turn LMC-Fonts on (if the game calls it incompatible, still turn it on).",
                        "In the clip editor, Clips > Look > Font: a font that is still missing shows '(not added)'.",
                        "Download only fonts whose licence lets you use them.", ""), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {}
    }
}
