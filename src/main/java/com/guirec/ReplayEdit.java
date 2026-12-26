package com.guirec;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * Cuts a .guirec file (no Minecraft classes in here, it only moves records around).
 *
 * Deleting a part of the timeline [a,b):
 *   - camera / screen state, sounds, cracks and input inside the part are dropped (only "release" events are kept, so no key stays stuck)
 *   - NETWORK PACKETS inside the part are KEPT but moved to the cut point: the world must still receive every block / entity change,
 *     otherwise the rest of the replay would show a different world. They are simply played in one go when the replay reaches the cut.
 *   - everything after the part moves earlier by (b-a) ms.
 * Split = the same cut done twice: one file keeps [0,t), the other keeps [t,end).
 */
public final class ReplayEdit {
    private ReplayEdit() {}

    private record Rec(int type, int ms, byte[] raw, boolean release) {}

    /** Copies every byte the DataInputStream reads, so a record can be written back exactly as it was. */
    private static final class Capture extends FilterInputStream {
        final ByteArrayOutputStream cap = new ByteArrayOutputStream(256);
        Capture(InputStream in) { super(in); }
        @Override public int read() throws IOException { int b = in.read(); if (b >= 0) cap.write(b); return b; }
        @Override public int read(byte[] b, int off, int len) throws IOException { int n = in.read(b, off, len); if (n > 0) cap.write(b, off, n); return n; }
    }

    private static void skip(DataInputStream in, int n) throws IOException { in.readFully(new byte[n]); }

    private static String magic;

    private static List<Rec> read(Path f) throws IOException {
        List<Rec> out = new ArrayList<>();
        try (InputStream raw = new BufferedInputStream(new InflaterInputStream(new BufferedInputStream(Files.newInputStream(f)), new Inflater(), 1 << 15), 1 << 16)) {
            Capture cap = new Capture(raw);
            DataInputStream in = new DataInputStream(cap);
            byte[] mg = new byte[8];
            new DataInputStream(raw).readFully(mg);
            magic = new String(mg);
            if (!magic.equals("GUIREC01") && !magic.equals("GUIREC02") && !magic.equals("GUIREC03") && !magic.equals("GUIREC04")) throw new IOException("Not a GUIREC file");
            boolean v2 = !magic.equals("GUIREC01"), v3 = magic.equals("GUIREC03") || magic.equals("GUIREC04");
            while (true) {
                cap.cap.reset();
                int t;
                try { t = in.readUnsignedByte(); } catch (EOFException e) { break; }
                if (t == 0) break;
                int ms = -1;
                boolean release = false;
                try {
                    switch (t) {
                        case 1 -> { ms = in.readInt(); in.readUnsignedByte(); skip(in, in.readInt()); }
                        case 2 -> {
                            ms = in.readInt(); skip(in, 24 + 8 + 1 + 2 + 8 + 4);   // 3 doubles, 2 floats, slot, screen id, 2 floats, 2 shorts
                            if (v2) { in.readUnsignedByte(); in.readUTF(); }
                            if (v3) skip(in, 1 + 1 + 2 + 8 + 1);
                        }
                        case 3 -> { in.readShort(); in.readUTF(); }
                        case 4 -> { ms = in.readInt(); int n = in.readUnsignedByte(); for (int k = 0; k < n; k++) { in.readUnsignedByte(); skip(in, in.readInt()); } }
                        case 5 -> { ms = in.readInt(); in.readInt(); int n = in.readUnsignedShort(); for (int k = 0; k < n; k++) { in.readUnsignedShort(); skip(in, in.readInt()); } }
                        case 6 -> {
                            ms = in.readInt(); int kind = in.readUnsignedByte();
                            switch (kind) {
                                case 0 -> { int a = in.readUnsignedByte(); skip(in, 12); release = a == 0; }
                                case 1 -> skip(in, 4);
                                case 2 -> { skip(in, 8); int a = in.readUnsignedByte(); release = a == 0; }
                                case 3, 4 -> skip(in, 16);
                                default -> throw new IOException("Bad input kind " + kind);
                            }
                        }
                        case 7 -> { ms = in.readInt(); in.readUTF(); in.readUnsignedByte(); skip(in, 8 + 24 + 2); }
                        case 8 -> { ms = in.readInt(); skip(in, 9); }
                        case 9 -> { ms = in.readInt(); skip(in, 2 + 4 + 4 + 2 + 2); }
                        case 10 -> { ms = in.readInt(); }
                        default -> throw new IOException("Bad record type " + t);
                    }
                } catch (EOFException e) { break; }
                out.add(new Rec(t, ms, cap.cap.toByteArray(), release));
            }
        }
        return compress(out);
    }

    private static Rec withMs(Rec r, int ms) {
        byte[] c = r.raw().clone();
        c[1] = (byte) (ms >>> 24); c[2] = (byte) (ms >>> 16); c[3] = (byte) (ms >>> 8); c[4] = (byte) ms;
        return new Rec(r.type(), ms, c, r.release());
    }

    /** v1.0.44: a file with several worlds (type-10 markers) is edited on the same shortened timeline the player shows (see SegMap). */
    private static List<Rec> compress(List<Rec> in) {
        List<Integer> pm = new ArrayList<>(), mk = new ArrayList<>(), sm = new ArrayList<>();
        for (Rec r : in) { if (r.type() == 1) pm.add(r.ms()); else if (r.type() == 10) mk.add(r.ms()); else if (r.type() == 2) sm.add(r.ms()); }
        if (mk.isEmpty()) return in;
        SegMap m = SegMap.build(pm.stream().mapToInt(Integer::intValue).toArray(), mk.stream().mapToInt(Integer::intValue).toArray(), sm.stream().mapToInt(Integer::intValue).toArray());
        if (!m.multi) return in;
        List<Rec> o = new ArrayList<>(in.size());
        int pc = 0, cur = -1;
        for (Rec r : in) {
            switch (r.type()) {
                case 3 -> o.add(r);
                case 10 -> { }                                   // markers are written again below, in front of the first packet of each world
                case 1 -> {
                    int seg = m.pktSeg[pc++];
                    if (seg < 0) break;
                    int t = m.mapPkt(r.ms(), seg);
                    if (seg != cur) {
                        if (cur >= 0) o.add(withMs(new Rec(10, t, new byte[]{10, 0, 0, 0, 0}, false), t));
                        cur = seg;
                    }
                    o.add(withMs(r, t));
                }
                default -> { if (!m.inGap(r.ms())) o.add(withMs(r, m.map(r.ms()))); }
            }
        }
        return o;
    }

    /** Sorted, merged ranges [a,b) in original ms; b may be Integer.MAX_VALUE (= to the end). */
    private static List<long[]> merge(List<long[]> in) {
        List<long[]> s = new ArrayList<>();
        for (long[] r : in) if (r[1] > r[0]) s.add(new long[]{Math.max(0, r[0]), r[1]});
        s.sort(Comparator.comparingLong(r -> r[0]));
        List<long[]> m = new ArrayList<>();
        for (long[] r : s) {
            if (!m.isEmpty() && r[0] <= m.get(m.size() - 1)[1]) m.get(m.size() - 1)[1] = Math.max(m.get(m.size() - 1)[1], r[1]);
            else m.add(new long[]{r[0], r[1]});
        }
        return m;
    }

    /** Writes the edited file. removed = ranges to cut out (original ms). Returns the number of records written. */
    private static int write(List<Rec> recs, List<long[]> removedIn, Path out) throws IOException {
        List<long[]> rm = merge(removedIn);
        int n = rm.size();
        long[] ra = new long[n], rb = new long[n], before = new long[n];   // before[i] = total length removed before range i
        long sum = 0;
        for (int i = 0; i < n; i++) {
            ra[i] = rm.get(i)[0]; rb[i] = rm.get(i)[1]; before[i] = sum;
            if (rb[i] < Integer.MAX_VALUE) sum += rb[i] - ra[i];
        }
        // v1.0.44: a world (segment) that lies completely inside a deleted / cut-off part is dropped with all its packets: every world is built from
        // its own config packets, so nothing of it is needed for the rest. (A partly deleted world keeps its packets, as above.)
        int[] segOf = new int[recs.size()];
        int sg = 0; boolean anySeg = false;
        for (int i = 0; i < recs.size(); i++) { if (recs.get(i).type() == 10) { sg++; anySeg = true; } segOf[i] = sg; }
        boolean[] dropSeg = new boolean[sg + 1];
        if (anySeg) {
            int[] first = new int[sg + 1], last = new int[sg + 1];
            java.util.Arrays.fill(first, Integer.MAX_VALUE);
            for (int i = 0; i < recs.size(); i++) { Rec r = recs.get(i); if (r.type() == 1 || r.type() == 2) { int g = segOf[i]; first[g] = Math.min(first[g], r.ms()); last[g] = Math.max(last[g], r.ms()); } }
            for (int g = 0; g <= sg; g++) {
                if (first[g] == Integer.MAX_VALUE) continue;
                for (int k = 0; k < n; k++) if (ra[k] <= first[g] && last[g] < rb[k]) { dropSeg[g] = true; break; }
            }
        }
        int written = 0;
        try (DataOutputStream o = new DataOutputStream(new DeflaterOutputStream(
                new BufferedOutputStream(new FileOutputStream(out.toFile()), 1 << 16), new Deflater(6), 1 << 15))) {
            o.writeBytes(magic);
            for (int ri = 0; ri < recs.size(); ri++) {
                Rec r = recs.get(ri);
                byte[] raw = r.raw();
                if (r.type() == 3) { o.write(raw); written++; continue; }   // screen dictionary: always kept
                if (dropSeg[segOf[ri]]) continue;                            // v1.0.44: a whole world that is cut away
                long m = r.ms();
                // last range that starts at or before m
                int lo = -1, hi = n - 1;
                while (lo < hi) { int mid = (lo + hi + 1) >>> 1; if (ra[mid] <= m) lo = mid; else hi = mid - 1; }
                boolean inside = lo >= 0 && m < rb[lo];
                long nt;
                if (inside) {
                    if (rb[lo] == Integer.MAX_VALUE) continue;   // cut off the END: nothing after it will ever be shown, drop it all
                    nt = ra[lo] - before[lo];
                    // what survives inside a deleted part: packets (world must stay correct), the player's own inventory changes
                    // (creative: nothing else would restore them) and key / button RELEASES (so nothing stays held)
                    boolean keep = r.type() == 1 || r.type() == 4 || r.type() == 5 || r.type() == 10 || (r.type() == 6 && r.release());
                    if (!keep) continue;
                } else {
                    nt = lo < 0 ? m : m - (before[lo] + (rb[lo] - ra[lo]));
                }
                int t = (int) Math.max(0, nt);
                byte[] c = raw.clone();
                if (inside && r.type() == 1 && c[5] == 1) c[5] = 2;   // from a deleted part: apply silently
                c[1] = (byte) (t >>> 24); c[2] = (byte) (t >>> 16); c[3] = (byte) (t >>> 8); c[4] = (byte) t;
                o.write(c); written++;
            }
            o.writeByte(0);
        }
        return written;
    }

    /**
     * v1.0.55: joins several recordings into ONE file, one after the other (every recording becomes its own world of the new file, the player
     * switches between them like between the worlds of a "full" recording). Screen ids of every file are renumbered into one dictionary.
     * All files must come from the same recorder version (same magic).
     */
    public static Path merge(List<Path> srcs, Path outDir) throws IOException {
        if (srcs.size() < 2) throw new IOException("Pick at least 2 replays");
        Files.createDirectories(outDir);
        List<Rec> dict = new ArrayList<>(), all = new ArrayList<>();
        Map<String, Integer> ids = new LinkedHashMap<>();
        String mg0 = null;
        long off = 0;
        for (int fi = 0; fi < srcs.size(); fi++) {
            List<Rec> recs = read(srcs.get(fi));
            if (mg0 == null) mg0 = magic;
            else if (!mg0.equals(magic)) throw new IOException("These replays come from different recorder versions and cannot be merged");
            Map<Integer, Integer> remap = new HashMap<>();
            long maxMs = 0;
            for (Rec r : recs) {
                if (r.type() == 3) {
                    byte[] b = r.raw();
                    int id = ((b[1] & 0xFF) << 8) | (b[2] & 0xFF);
                    int len = ((b[3] & 0xFF) << 8) | (b[4] & 0xFF);
                    String name = new String(b, 5, len, java.nio.charset.StandardCharsets.UTF_8);
                    Integer nid = ids.get(name);
                    if (nid == null) {
                        nid = ids.size() + 1; ids.put(name, nid);
                        byte[] c = b.clone();
                        c[1] = (byte) (nid >>> 8); c[2] = (byte) nid.intValue();
                        dict.add(new Rec(3, -1, c, false));
                    }
                    remap.put(id, nid);
                } else if (r.ms() > maxMs) maxMs = r.ms();
            }
            if (fi > 0) all.add(withMs(new Rec(10, 0, new byte[]{10, 0, 0, 0, 0}, false), (int) off));   // a new world (connection) starts here
            for (Rec r : recs) {
                if (r.type() == 3) continue;
                Rec n = withMs(r, (int) (r.ms() + off));
                byte[] c = n.raw();
                int sp = r.type() == 2 ? 38 : r.type() == 9 ? 5 : -1;      // where the screen id sits in a STATE / MENU record
                if (sp >= 0 && c.length > sp + 1) {
                    int s = ((c[sp] & 0xFF) << 8) | (c[sp + 1] & 0xFF);
                    Integer n2 = s == 0 ? null : remap.get(s);
                    if (n2 != null) { c[sp] = (byte) (n2 >>> 8); c[sp + 1] = (byte) n2.intValue(); }
                }
                all.add(n);
            }
            off = off + maxMs + 1500;
        }
        Path out = outDir.resolve("replay_" + System.currentTimeMillis() + "_merged.guirec");
        try (DataOutputStream o = new DataOutputStream(new DeflaterOutputStream(
                new BufferedOutputStream(new FileOutputStream(out.toFile()), 1 << 16), new Deflater(6), 1 << 15))) {
            o.writeBytes(mg0);
            for (Rec r : dict) o.write(r.raw());
            for (Rec r : all) o.write(r.raw());
            o.writeByte(0);
        }
        return out;
    }

    /**
     * Saves the edit. removed = deleted ranges {a,b}; splits = split points (ms). One file per part between the split points.
     * Files are named replay_<time>_edit.guirec (one part) or replay_<time>_part1.guirec ... and go to outDir (the Replays list).
     */
    public static List<Path> save(Path src, List<int[]> removed, List<Integer> splits, int totalMs, Path outDir) throws IOException {
        List<Rec> recs = read(src);
        Files.createDirectories(outDir);
        TreeSet<Integer> sp = new TreeSet<>();
        for (int s : splits) if (s > 200 && s < totalMs - 200) sp.add(s);
        List<int[]> parts = new ArrayList<>();           // {from, to}  to = MAX_VALUE for the last one
        int prev = 0;
        for (int s : sp) { parts.add(new int[]{prev, s}); prev = s; }
        parts.add(new int[]{prev, Integer.MAX_VALUE});

        long base = System.currentTimeMillis();
        List<Path> files = new ArrayList<>();
        for (int i = parts.size() - 1; i >= 0; i--) {     // last part first, so part 1 ends up on top of the list (newest)
            int[] p = parts.get(i);
            List<long[]> rm = new ArrayList<>();
            for (int[] r : removed) rm.add(new long[]{r[0], r[1]});
            if (p[0] > 0) rm.add(new long[]{0, p[0]});
            if (p[1] != Integer.MAX_VALUE) rm.add(new long[]{p[1], Integer.MAX_VALUE});
            String name = "replay_" + (base + i) + (parts.size() == 1 ? "_edit" : "_part" + (i + 1)) + ".guirec";
            Path out = outDir.resolve(name);
            write(recs, rm, out);
            files.add(0, out);
        }
        return files;
    }
}
