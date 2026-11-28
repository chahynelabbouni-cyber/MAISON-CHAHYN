package com.sonpro.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.WritableByteChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Replaces the audio of an MP4/MOV file without touching anything else: the video bytes, all other
 * tracks and the metadata are copied as they are. Only the audio track's sample tables change, and
 * the new audio frames are stored in an extra 'mdat'.
 */
final class Mp4AudioReplace {
    interface Progress { void update(long done, long total) throws Exception; }

    /** frames: AAC access units (no ADTS), same count as the original, 1024 samples each. */
    static void run(FileChannel in, WritableByteChannel out, List<byte[]> frames, byte[] csd, Progress progress) throws Exception {
        long fileSize = in.size();
        List<long[]> top = new ArrayList<>(); // {typeInt, start, size}
        long pos = 0;
        while (pos + 8 <= fileSize) {
            ByteBuffer h = read(in, pos, 16 <= fileSize - pos ? 16 : 8);
            long size = h.getInt(0) & 0xffffffffL;
            int type = h.getInt(4);
            if (size == 1) size = h.getLong(8);
            else if (size == 0) size = fileSize - pos;
            if (size < 8 || pos + size > fileSize) {
                if (pos + size > fileSize && pos + 8 <= fileSize) size = fileSize - pos; // truncated last box
                else throw new IOException("Fichier vidéo mal formé (boîte " + str(type) + ").");
            }
            top.add(new long[]{type, pos, size});
            pos += size;
        }
        long[] moovBox = null; int lastMdat = -1;
        for (int i = 0; i < top.size(); i++) {
            String t = str((int) top.get(i)[0]);
            if (t.equals("moov")) moovBox = top.get(i);
            if (t.equals("mdat")) lastMdat = i;
            if (t.equals("moof")) throw new IOException("Vidéo fragmentée non prise en charge.");
        }
        if (moovBox == null || lastMdat < 0) throw new IOException("Structure MP4 non reconnue.");

        // parse moov
        ByteBuffer mb = read(in, moovBox[1], (int) moovBox[2]);
        Node moov = Node.parse(mb, 0, (int) moovBox[2]);

        // output layout: original boxes without moov; after the last mdat: [new audio mdat][moov]
        long audioBytes = 0;
        for (byte[] f : frames) audioBytes += f.length;
        boolean bigMdat = audioBytes + 8 > 0xffffffffL;
        long audioMdatSize = audioBytes + (bigMdat ? 16 : 8);
        final List<long[]> kept = new ArrayList<>(); // {origStart, size, newStart}
        long np = 0, audioMdatStart = -1;
        for (int i = 0; i < top.size(); i++) {
            long[] b = top.get(i);
            if (b == moovBox) continue;
            kept.add(new long[]{b[1], b[2], np});
            np += b[2];
            if (i == lastMdat) { audioMdatStart = np; np += audioMdatSize; }
        }
        final long audioDataStart = audioMdatStart + (bigMdat ? 16 : 8);

        Node audio = null;
        for (Node trak : moov.all("trak")) {
            Node hdlr = trak.path("mdia", "hdlr");
            boolean isAudio = hdlr != null && hdlr.data.length >= 12 && str(ByteBuffer.wrap(hdlr.data).getInt(8)).equals("soun");
            Node stbl = trak.path("mdia", "minf", "stbl");
            if (stbl == null) continue;
            if (isAudio && audio == null) { audio = trak; continue; }
            // shift chunk offsets of every other track to their new position
            Node co = stbl.child("stco"), co64 = stbl.child("co64");
            long[] offs = co != null ? readOffsets(co, false) : co64 != null ? readOffsets(co64, true) : null;
            if (offs == null) continue;
            for (int i = 0; i < offs.length; i++) offs[i] = map(kept, offs[i]);
            stbl.replace(co != null ? co : co64, offsetsBox(offs));
        }
        if (audio == null) throw new IOException("Pas de piste son dans la vidéo.");
        Node stbl = audio.path("mdia", "minf", "stbl");
        Node stsz = stbl.child("stsz");
        if (stsz == null) throw new IOException("Table audio absente.");
        int origCount = ByteBuffer.wrap(stsz.data).getInt(8);
        // exactly as many frames as the original: identical timing tables (stts, edit list) stay valid
        List<byte[]> fr = new ArrayList<>(frames);
        // the encoder adds priming frames (silence) at the START: drop those, otherwise the sound lags the picture
        while (fr.size() > origCount) fr.remove(0);
        while (fr.size() < origCount) fr.add(fr.get(fr.size() - 1));
        long[] aoffs = new long[origCount];
        ByteBuffer sz = ByteBuffer.allocate(12 + 4 * origCount);
        sz.putInt(0).putInt(0).putInt(origCount);
        long ap = audioDataStart;
        for (int i = 0; i < origCount; i++) { aoffs[i] = ap; sz.putInt(fr.get(i).length); ap += fr.get(i).length; }
        audioBytes = ap - audioDataStart;
        stbl.replace(stsz, new Node("stsz", sz.array()));
        Node stsc = stbl.child("stsc");
        Node newStsc = new Node("stsc", ByteBuffer.allocate(20).putInt(0).putInt(1).putInt(1).putInt(1).putInt(1).array());
        if (stsc != null) stbl.replace(stsc, newStsc); else stbl.children.add(newStsc);
        Node aco = stbl.child("stco") != null ? stbl.child("stco") : stbl.child("co64");
        if (aco != null) stbl.replace(aco, offsetsBox(aoffs)); else stbl.children.add(offsetsBox(aoffs));
        if (csd != null) fixEsds(stbl, csd);

        // recompute mdat size in case padding/trimming changed the byte count
        audioMdatSize = audioBytes + (bigMdat ? 16 : 8);
        byte[] moovBytes = moov.serialize();

        long total = np + moovBytes.length, done = 0;
        for (int i = 0, k = 0; i < top.size(); i++) {
            long[] b = top.get(i);
            if (b == moovBox) continue;
            done += copy(in, b[1], b[2], out, done, total, progress);
            if (i == lastMdat) {
                ByteBuffer h = ByteBuffer.allocate(bigMdat ? 16 : 8);
                if (bigMdat) h.putInt(1).put("mdat".getBytes("US-ASCII")).putLong(audioMdatSize);
                else h.putInt((int) audioMdatSize).put("mdat".getBytes("US-ASCII"));
                h.flip(); writeFully(out, h);
                for (int f = 0; f < origCount; f++) writeFully(out, ByteBuffer.wrap(fr.get(f)));
                writeFully(out, ByteBuffer.wrap(moovBytes));
                done += audioMdatSize + moovBytes.length;
            }
            k++;
        }
    }

    // ---- helpers ----

    private static long map(List<long[]> kept, long o) throws IOException {
        for (long[] k : kept) if (o >= k[0] && o < k[0] + k[1]) return k[2] + (o - k[0]);
        throw new IOException("Décalage de données invalide dans la vidéo.");
    }

    private static long[] readOffsets(Node n, boolean wide) {
        ByteBuffer b = ByteBuffer.wrap(n.data);
        int count = b.getInt(4);
        long[] o = new long[count];
        for (int i = 0; i < count; i++) o[i] = wide ? b.getLong(8 + 8 * i) : b.getInt(8 + 4 * i) & 0xffffffffL;
        return o;
    }

    private static Node offsetsBox(long[] offs) {
        boolean wide = false;
        for (long o : offs) if (o > 0xffffffffL) { wide = true; break; }
        ByteBuffer b = ByteBuffer.allocate(8 + offs.length * (wide ? 8 : 4));
        b.putInt(0).putInt(offs.length);
        for (long o : offs) { if (wide) b.putLong(o); else b.putInt((int) o); }
        return new Node(wide ? "co64" : "stco", b.array());
    }

    /** Makes the AAC decoder config of the track match the new frames. */
    private static void fixEsds(Node stbl, byte[] csd) {
        Node stsd = stbl.child("stsd");
        if (stsd == null) return;
        // stsd: version/flags(4) count(4) then sample entries; mp4a entry has 28 bytes before child boxes
        ByteBuffer b = ByteBuffer.wrap(stsd.data);
        if (stsd.data.length < 16) return;
        int esize = b.getInt(8);
        if (!str(b.getInt(12)).equals("mp4a") || 8 + esize > stsd.data.length) return;
        int childStart = 8 + 8 + 28, end = 8 + esize;
        // QuickTime sound description v1/v2 have extra fields
        int qtVersion = b.getShort(8 + 8 + 8) & 0xffff;
        if (qtVersion == 1) childStart += 16; else if (qtVersion == 2) childStart += 36;
        int p = childStart;
        while (p + 8 <= end) {
            int s = b.getInt(p);
            if (s < 8 || p + s > end) return;
            if (str(b.getInt(p + 4)).equals("esds")) {
                byte[] cur = esdsCsd(Arrays.copyOfRange(stsd.data, p + 8, p + s));
                if (cur != null && Arrays.equals(cur, csd)) return; // already matching
                byte[] ne = esdsBox(csd);
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                o.write(stsd.data, 0, p); o.write(ne, 0, ne.length); o.write(stsd.data, p + s, stsd.data.length - (p + s));
                byte[] nd = o.toByteArray();
                ByteBuffer.wrap(nd).putInt(8, esize - s + ne.length);
                stsd.data = nd;
                return;
            }
            p += s;
        }
    }

    private static byte[] esdsCsd(byte[] d) { // d: version/flags + descriptors
        for (int i = 4; i < d.length - 2; i++) {
            if (d[i] == 0x05) {
                int j = i + 1, len = 0;
                for (int k = 0; k < 4 && j < d.length; k++) { int v = d[j++] & 0xff; len = (len << 7) | (v & 0x7f); if ((v & 0x80) == 0) break; }
                if (len > 0 && len < 64 && j + len <= d.length && (i < 4 || d[i - 1] != 0)) return Arrays.copyOfRange(d, j, j + len);
            }
        }
        return null;
    }

    private static byte[] esdsBox(byte[] csd) {
        ByteBuffer dsi = ByteBuffer.allocate(2 + csd.length); dsi.put((byte) 5).put((byte) csd.length).put(csd);
        ByteBuffer dc = ByteBuffer.allocate(2 + 13 + dsi.capacity());
        dc.put((byte) 4).put((byte) (13 + dsi.capacity())).put((byte) 0x40).put((byte) 0x15)
                .put((byte) 0).putShort((short) 0x1800).putInt(256000).putInt(256000).put(dsi.array());
        ByteBuffer es = ByteBuffer.allocate(2 + 3 + dc.capacity() + 3);
        es.put((byte) 3).put((byte) (3 + dc.capacity() + 3)).putShort((short) 1).put((byte) 0).put(dc.array())
                .put((byte) 6).put((byte) 1).put((byte) 2);
        ByteBuffer box = ByteBuffer.allocate(12 + es.capacity());
        box.putInt(box.capacity()).put(new byte[]{'e', 's', 'd', 's'}).putInt(0).put(es.array());
        return box.array();
    }

    private static long copy(FileChannel in, long start, long size, WritableByteChannel out, long done, long total, Progress p) throws Exception {
        long n = 0;
        while (n < size) {
            long step = Math.min(size - n, 8L << 20);
            long w = in.transferTo(start + n, step, out);
            if (w <= 0) { // fallback for channels that refuse transferTo
                ByteBuffer b = read(in, start + n, (int) step);
                writeFully(out, b); w = step;
            }
            n += w;
            p.update(done + n, total);
        }
        return n;
    }

    private static void writeFully(WritableByteChannel out, ByteBuffer b) throws IOException { while (b.hasRemaining()) out.write(b); }

    private static ByteBuffer read(FileChannel in, long pos, int n) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(n);
        while (b.hasRemaining()) { int r = in.read(b, pos + b.position()); if (r < 0) break; }
        b.flip();
        return b;
    }

    static String str(int t) { return new String(new char[]{(char) (t >>> 24 & 0xff), (char) (t >>> 16 & 0xff), (char) (t >>> 8 & 0xff), (char) (t & 0xff)}); }

    /** Box tree; only the containers on the way to the sample tables are opened. */
    static final class Node {
        static final List<String> CONTAINERS = Arrays.asList("moov", "trak", "mdia", "minf", "stbl", "edts", "dinf");
        final String type; byte[] data; final List<Node> children = new ArrayList<>();
        Node(String type, byte[] data) { this.type = type; this.data = data; }
        boolean container() { return CONTAINERS.contains(type); }

        static Node parse(ByteBuffer b, int start, int size) throws IOException {
            String t = str(b.getInt(start + 4));
            int hdr = (b.getInt(start) == 1) ? 16 : 8;
            Node n = new Node(t, null);
            if (n.container()) {
                int p = start + hdr, end = start + size;
                while (p + 8 <= end) {
                    long s = b.getInt(p) & 0xffffffffL;
                    if (s == 1) s = b.getLong(p + 8);
                    if (s == 0) s = end - p;
                    if (s < 8 || p + s > end) throw new IOException("Boîte invalide dans " + t);
                    n.children.add(parse(b, p, (int) s));
                    p += s;
                }
            } else {
                n.data = new byte[size - hdr];
                b.position(start + hdr); b.get(n.data); b.position(0);
            }
            return n;
        }

        Node child(String t) { for (Node c : children) if (c.type.equals(t)) return c; return null; }
        List<Node> all(String t) { List<Node> r = new ArrayList<>(); for (Node c : children) if (c.type.equals(t)) r.add(c); return r; }
        Node path(String... ts) { Node n = this; for (String t : ts) { if (n == null) return null; n = n.child(t); } return n; }
        void replace(Node old, Node nw) { int i = children.indexOf(old); if (i >= 0) children.set(i, nw); else children.add(nw); }

        byte[] serialize() {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] body;
            if (container()) {
                ByteArrayOutputStream c = new ByteArrayOutputStream();
                for (Node ch : children) { byte[] x = ch.serialize(); c.write(x, 0, x.length); }
                body = c.toByteArray();
            } else body = data;
            ByteBuffer h = ByteBuffer.allocate(8).putInt(8 + body.length);
            for (int i = 0; i < 4; i++) h.put((byte) type.charAt(i));
            o.write(h.array(), 0, 8); o.write(body, 0, body.length);
            return o.toByteArray();
        }
    }
}
