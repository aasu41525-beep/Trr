package com.guirec;

import net.minecraft.client.Minecraft;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;

/**
 * Key activation + device fingerprint. No separate encrypted payload: the mod itself checks
 * License.activated before letting a few key features run (see ReplayExport.start, CutQuietMixin).
 */
public final class License {
    private License() {}

    private static final String SERVER = "https://guirec-license.onrender.com";

    public static volatile String status = "";
    public static volatile boolean activated;
    public static volatile boolean activating;

    private static Path keyFile(Minecraft mc) { return mc.gameDirectory.toPath().resolve("guirec").resolve("license.key"); }
    private static Path idFile(Minecraft mc) { return mc.gameDirectory.toPath().resolve("guirec").resolve(".dev_id"); }

    private static String sha256(String s) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : h) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return "0"; }
    }

    private static String persistentId(Minecraft mc) {
        try {
            Path f = idFile(mc);
            if (Files.exists(f)) return Files.readString(f).trim();
            String id = java.util.UUID.randomUUID().toString();
            Files.createDirectories(f.getParent());
            Files.writeString(f, id);
            try { f.toFile().setAttribute("dos:hidden", true); } catch (Throwable ignored) {}
            return id;
        } catch (Exception e) { return "fallback-" + System.getProperty("user.name"); }
    }

    private static String macAddress() {
        try {
            var nis = java.net.NetworkInterface.getNetworkInterfaces();
            while (nis.hasMoreElements()) {
                var ni = nis.nextElement();
                byte[] mac = ni.getHardwareAddress();
                if (mac != null && mac.length > 0 && !ni.isLoopback()) {
                    StringBuilder sb = new StringBuilder();
                    for (byte b : mac) sb.append(String.format("%02X", b));
                    return sb.toString();
                }
            }
        } catch (Throwable ignored) {}
        return "no-mac";
    }

    public static String fingerprint(Minecraft mc) {
        String acc = mc.getUser().getProfileId() == null ? "no-acc" : mc.getUser().getProfileId().toString();
        return sha256(acc + "|" + macAddress() + "|" + persistentId(mc));
    }

    public static String savedKey(Minecraft mc) {
        try { return Files.readString(keyFile(mc)).trim(); } catch (Exception e) { return ""; }
    }

    private static void saveKey(Minecraft mc, String key) {
        try { Files.createDirectories(keyFile(mc).getParent()); Files.writeString(keyFile(mc), key); } catch (Exception ignored) {}
    }

    public static void activate(Minecraft mc, String key) {
        if (activating) return;
        activating = true;
        status = "Checking key...";
        Thread t = new Thread(() -> {
            try {
                String fp = fingerprint(mc);
                String body = "{\"key\":\"" + key.trim() + "\",\"fingerprint\":\"" + fp + "\"}";
                URL url = new URL(SERVER + "/activate");
                HttpURLConnection c = (HttpURLConnection) url.openConnection();
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setDoOutput(true);
                c.setConnectTimeout(8000); c.setReadTimeout(8000);
                try (OutputStream os = c.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
                int code = c.getResponseCode();
                InputStream is = code < 400 ? c.getInputStream() : c.getErrorStream();
                String resp = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                if (code == 200) {
                    saveKey(mc, key.trim());
                    activated = true;
                    status = "Activated.";
                } else {
                    activated = false;
                    status = "Not activated: " + resp;
                }
            } catch (Throwable e) {
                status = "Could not reach the license server: " + e;
            } finally { activating = false; }
        }, "guirec-license");
        t.setDaemon(true);
        t.start();
    }

    /** Game start pe ek baar: agar key save hai, use dobara verify kar leta hai (block ho gaya ho toh pata chal jaaye). */
    public static void silentCheck(Minecraft mc) {
        String key = savedKey(mc);
        if (key.isEmpty()) { status = "No key yet - press F6"; return; }
        Thread t = new Thread(() -> {
            try {
                String fp = fingerprint(mc);
                String body = "{\"key\":\"" + key + "\",\"fingerprint\":\"" + fp + "\"}";
                URL url = new URL(SERVER + "/check");
                HttpURLConnection c = (HttpURLConnection) url.openConnection();
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setDoOutput(true);
                c.setConnectTimeout(8000); c.setReadTimeout(8000);
                try (OutputStream os = c.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
                activated = c.getResponseCode() == 200;
                status = activated ? "Activated." : "License no longer valid.";
            } catch (Throwable ignored) {
                // internet na ho toh: jo pichhli state thi wahi rakho (grace), bilkul block mat karo
                activated = true;
            }
        }, "guirec-license-check");
        t.setDaemon(true);
        t.start();
    }
}
