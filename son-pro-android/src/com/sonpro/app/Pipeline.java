package com.sonpro.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Video in -> clean-voice video out. Everything is streamed through small buffers and temp files,
 * so any video size works (8K, long recordings). The picture is copied untouched (no re-encode).
 */
final class Pipeline {
    interface Progress { void update(int percent, String step); boolean cancelled(); void log(String line); }
    static final class Cancelled extends Exception { Cancelled() { super("Annulé"); } }

    private final Context ctx;
    private final Progress progress;

    private final float attenDb;
    Pipeline(Context ctx, Progress progress, float attenDb) { this.ctx = ctx; this.progress = progress; this.attenDb = attenDb; }
    private void check() throws Cancelled { if (progress.cancelled()) throw new Cancelled(); }

    /** Returns the Uri of the new video in the Gallery. */
    Uri run(Uri src) throws Exception {
        File dir = ctx.getCacheDir();
        File raw = new File(dir, "in.f32"), clean = new File(dir, "out.f32");
        try {
            progress.update(0, "Lecture du son…");
            long[] info = decodeAudio(src, raw);           // {samples, startUs}
            long samples = info[0];
            if (samples == 0) throw new Exception("Cette vidéo n'a pas de son.");
            if (decodedRms < 1e-6) throw new Exception("Le son de la vidéo n'a pas pu être lu (silence complet après décodage).");
            progress.update(15, "Nettoyage de la voix…");
            enhance(raw, clean, samples);
            progress.log(String.format(java.util.Locale.US, "level in %.1f dBFS, after AI+voice %.1f dBFS, make-up gain %+.1f dB",
                    20 * Math.log10(stats.inRms + 1e-12), 20 * Math.log10(stats.outRms + 1e-12), 20 * Math.log10(stats.gain)));
            if (stats.outRms * stats.gain < stats.inRms * 0.03) // > 30 dB quieter than the original: something is wrong, never save a mute video
                throw new Exception("Le résultat serait presque muet : vidéo non enregistrée. Il n'y a peut-être pas de voix dans cette vidéo. Essaie la force « Légère ».");
            progress.update(85, "Création de la vidéo…");
            return mux(src, clean, samples, info[1]);
        } finally {
            raw.delete(); clean.delete();
        }
    }

    // ---------- 1. decode audio -> mono float 48 kHz temp file ----------

    private long[] decodeAudio(Uri src, File out) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(ctx, src, null);
        int track = -1; MediaFormat fmt = null;
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) { track = i; fmt = f; break; }
        }
        if (track < 0) { ex.release(); progress.log("no audio track"); return new long[]{0, 0}; }
        progress.log("audio track: " + fmt);
        ex.selectTrack(track);
        long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : 0;
        MediaCodec dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
        dec.configure(fmt, null, null, 0);
        dec.start();
        int rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE), ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        int enc = 2; // AudioFormat.ENCODING_PCM_16BIT
        Resampler rs = null;
        long count = 0, startUs = -1; double sumSq = 0;
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        boolean inDone = false, outDone = false;
        ByteBuffer fb = ByteBuffer.allocate(4 * 8192).order(ByteOrder.LITTLE_ENDIAN);
        try (BufferedOutputStream os = new BufferedOutputStream(new FileOutputStream(out), 1 << 20)) {
            while (!outDone) {
                check();
                if (!inDone) {
                    int ii = dec.dequeueInputBuffer(10000);
                    if (ii >= 0) {
                        ByteBuffer b = dec.getInputBuffer(ii);
                        int n = ex.readSampleData(b, 0);
                        if (n < 0) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true; }
                        else {
                            if (startUs < 0) startUs = ex.getSampleTime();
                            dec.queueInputBuffer(ii, 0, n, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int oi = dec.dequeueOutputBuffer(bi, 10000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey("pcm-encoding")) enc = of.getInteger("pcm-encoding");
                    progress.log("decoder output: " + of);
                } else if (oi >= 0) {
                    if (rs == null) rs = new Resampler(rate, Enhancer.SR);
                    ByteBuffer b = dec.getOutputBuffer(oi);
                    b.position(bi.offset); b.limit(bi.offset + bi.size);
                    b.order(ByteOrder.LITTLE_ENDIAN);
                    int bytesPer = enc == 4 ? 4 : 2;
                    int frames = bi.size / (bytesPer * ch);
                    float[] mono = new float[frames];
                    for (int f = 0; f < frames; f++) {
                        float s = 0;
                        for (int c = 0; c < ch; c++) s += enc == 4 ? b.getFloat() : b.getShort() / 32768f;
                        mono[f] = s / ch;
                    }
                    dec.releaseOutputBuffer(oi, false);
                    float[] r = rs.push(mono);
                    for (float v : r) { sumSq += (double) v * v;
                        fb.putFloat(v);
                        if (!fb.hasRemaining()) { os.write(fb.array(), 0, fb.position()); fb.clear(); }
                    }
                    count += r.length;
                    if (durUs > 0) progress.update((int) Math.min(15, 15 * bi.presentationTimeUs / durUs), "Lecture du son…");
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
                }
            }
            os.write(fb.array(), 0, fb.position());
        } finally {
            dec.stop(); dec.release(); ex.release();
        }
        decodedRms = Math.sqrt(sumSq / Math.max(1, count));
        progress.log(String.format(java.util.Locale.US, "decoded %d samples (%.1f s) at %d Hz x%d ch, enc %d, rms %.1f dBFS",
                count, count / 48000.0, rate, ch, enc, 20 * Math.log10(decodedRms + 1e-12)));
        return new long[]{count, Math.max(0, startUs)};
    }

    /** Streaming linear-phase resampler (windowed sinc); pass-through when rates match. */
    static final class Resampler {
        final int from, to; final double ratio; double pos = 0; float[] hist = new float[0];
        static final int TAPS = 16;
        Resampler(int from, int to) { this.from = from; this.to = to; ratio = (double) from / to; }
        float[] push(float[] in) {
            if (from == to) return in;
            float[] buf = new float[hist.length + in.length];
            System.arraycopy(hist, 0, buf, 0, hist.length);
            System.arraycopy(in, 0, buf, hist.length, in.length);
            double cutoff = Math.min(1.0, 1.0 / ratio);
            ArrayList<Float> out = new ArrayList<>();
            while (pos + TAPS < buf.length) {
                int c = (int) Math.floor(pos); double fr = pos - c; double s = 0, ws = 0;
                for (int k = -TAPS + 1; k <= TAPS; k++) {
                    int i = c + k; if (i < 0) continue;
                    double xx = k - fr, sinc = xx == 0 ? 1 : Math.sin(Math.PI * xx * cutoff) / (Math.PI * xx * cutoff);
                    double w = 0.5 + 0.5 * Math.cos(Math.PI * xx / TAPS);
                    s += buf[i] * sinc * w; ws += sinc * w;
                }
                out.add((float) (s / ws));
                pos += ratio;
            }
            int keep = Math.max(0, (int) Math.floor(pos) - TAPS);
            hist = new float[buf.length - keep];
            System.arraycopy(buf, keep, hist, 0, hist.length);
            pos -= keep;
            float[] r = new float[out.size()];
            for (int i = 0; i < r.length; i++) r[i] = out.get(i);
            return r;
        }
    }

    // ---------- 2. enhance in overlapping chunks ----------

    private void enhance(File in, File out, final long total) throws Exception {
        try (Enhancer en = new Enhancer(asset("enc.onnx"), asset("erb_dec.onnx"), asset("df_dec.onnx"), attenDb);
             final RandomAccessFile ra = new RandomAccessFile(in, "r");
             final BufferedOutputStream os = new BufferedOutputStream(new FileOutputStream(out), 1 << 20)) {
            stats = Chunker.run(en, new Chunker.Source() {
                @Override public float[] read(long start, int n) throws Exception { return Pipeline.read(ra, start, n); }
            }, new Chunker.Sink() {
                @Override public void write(float[] x) throws Exception {
                    ByteBuffer bb = ByteBuffer.allocate(x.length * 4).order(ByteOrder.LITTLE_ENDIAN);
                    for (float v : x) bb.putFloat(v);
                    os.write(bb.array());
                }
            }, total, new Chunker.Step() {
                @Override public void done(long p, long t) throws Exception { check(); progress.update(15 + (int) (70 * p / t), "Nettoyage de la voix…"); }
            });
            gain = stats.gain;
            os.flush();
        }
    }
    private float gain = 1f;
    private double decodedRms;
    private Chunker.Stats stats;

    private static float[] read(RandomAccessFile ra, long start, int n) throws Exception {
        byte[] b = new byte[n * 4];
        ra.seek(start * 4); ra.readFully(b);
        ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        float[] x = new float[n];
        for (int i = 0; i < n; i++) x[i] = bb.getFloat();
        return x;
    }

    private byte[] asset(String name) throws Exception {
        try (InputStream is = ctx.getAssets().open(name)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16]; int r;
            while ((r = is.read(buf)) > 0) bo.write(buf, 0, r);
            return bo.toByteArray();
        }
    }

    // ---------- 3. encode AAC + copy video into a new MP4 in the Gallery ----------

    private static final class Sample { final int off, size, flags; final long pts; Sample(int o, int s, long p, int f) { off = o; size = s; pts = p; flags = f; } }

    private Uri mux(Uri src, File clean, long samples, long startUs) throws Exception {
        // a) encode clean audio to AAC (kept in memory: ~2 MB per minute)
        MediaFormat af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, Enhancer.SR, 2);
        af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        af.setInteger(MediaFormat.KEY_BIT_RATE, 256000);
        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        MediaCodec enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        enc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        enc.start();
        ByteArrayOutputStream aac = new ByteArrayOutputStream();
        List<Sample> aSamples = new ArrayList<>();
        MediaFormat aOut = null;
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(clean), 1 << 20))) {
            long fed = 0; boolean inDone = false, outDone = false;
            byte[] fbuf = new byte[4];
            while (!outDone) {
                check();
                if (!inDone) {
                    int ii = enc.dequeueInputBuffer(10000);
                    if (ii >= 0) {
                        ByteBuffer b = enc.getInputBuffer(ii); b.clear(); b.order(ByteOrder.LITTLE_ENDIAN);
                        int frames = Math.min((int) (samples - fed), b.capacity() / 4);
                        long pts = startUs + fed * 1000000L / Enhancer.SR;
                        for (int f = 0; f < frames; f++) {
                            in.readFully(fbuf);
                            float v = ByteBuffer.wrap(fbuf).order(ByteOrder.LITTLE_ENDIAN).getFloat() * gain;
                            v = limit(v);
                            short s = (short) Math.round(Math.max(-1f, Math.min(1f, v)) * 32767f);
                            b.putShort(s); b.putShort(s);
                        }
                        fed += frames;
                        boolean last = fed >= samples;
                        enc.queueInputBuffer(ii, 0, frames * 4, pts, last ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                        if (last) inDone = true;
                    }
                }
                int oi = enc.dequeueOutputBuffer(bi, 10000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) aOut = enc.getOutputFormat();
                else if (oi >= 0) {
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bi.size > 0) {
                        ByteBuffer b = enc.getOutputBuffer(oi);
                        byte[] d = new byte[bi.size]; b.position(bi.offset); b.get(d);
                        aSamples.add(new Sample(aac.size(), bi.size, bi.presentationTimeUs, bi.flags & ~MediaCodec.BUFFER_FLAG_END_OF_STREAM));
                        aac.write(d);
                    }
                    enc.releaseOutputBuffer(oi, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
                }
            }
        } finally { enc.stop(); enc.release(); }
        byte[] aData = aac.toByteArray();
        progress.log("aac: " + aSamples.size() + " frames, " + aData.length + " bytes, format " + aOut);

        // b) new entry in the Gallery
        ContentResolver cr = ctx.getContentResolver();
        String name = displayName(src);
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.Video.Media.DISPLAY_NAME, name + "_SonPro.mp4");
        cv.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        cv.put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/Son Pro");
        cv.put(MediaStore.Video.Media.IS_PENDING, 1);
        Uri dst = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), cv);
        if (dst == null) throw new Exception("Impossible d'enregistrer dans la Galerie.");
        boolean ok = false;
        try (ParcelFileDescriptor pfd = cr.openFileDescriptor(dst, "rw")) {
            MediaMuxer mx = new MediaMuxer(pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            MediaExtractor ex = new MediaExtractor();
            ex.setDataSource(ctx, src, null);
            int vt = -1; MediaFormat vf = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("video/")) { vt = i; vf = f; break; }
            }
            MediaMetadataRetriever mr = new MediaMetadataRetriever();
            int rot = 0; String loc = null;
            try {
                mr.setDataSource(ctx, src);
                String r = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
                if (r != null) rot = Integer.parseInt(r);
                loc = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION);
            } catch (Exception ignored) {
            } finally { mr.release(); }
            mx.setOrientationHint(rot);
            if (loc != null) {
                Matcher m = Pattern.compile("([+-]\\d+\\.\\d+)([+-]\\d+\\.\\d+)").matcher(loc);
                if (m.find()) try { mx.setLocation(Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2))); } catch (Exception ignored) { }
            }
            int outV = -1;
            if (vt >= 0) { vf.setInteger(MediaFormat.KEY_ROTATION, 0); outV = mx.addTrack(vf); }
            int outA = mx.addTrack(aOut);
            mx.start();
            long durUs = vf != null && vf.containsKey(MediaFormat.KEY_DURATION) ? vf.getLong(MediaFormat.KEY_DURATION) : 0;
            if (vt >= 0) {
                ex.selectTrack(vt);
                int cap = vf.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE) ? vf.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) : 0;
                ByteBuffer buf = ByteBuffer.allocateDirect(Math.max(cap, 32 << 20));
                MediaCodec.BufferInfo vi = new MediaCodec.BufferInfo();
                // interleave video and audio by timestamp so the file plays smoothly everywhere
                int ai = 0;
                while (true) {
                    check();
                    int n = ex.readSampleData(buf, 0);
                    if (n < 0) break;
                    long t = ex.getSampleTime();
                    while (ai < aSamples.size() && aSamples.get(ai).pts <= t) ai = writeAudio(mx, outA, aData, aSamples, ai);
                    vi.set(0, n, t, (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                    mx.writeSampleData(outV, buf, vi);
                    ex.advance();
                    if (durUs > 0) progress.update(85 + (int) Math.min(14, 14 * t / durUs), "Création de la vidéo…");
                }
                while (ai < aSamples.size()) ai = writeAudio(mx, outA, aData, aSamples, ai);
            } else {
                for (int ai = 0; ai < aSamples.size(); ) ai = writeAudio(mx, outA, aData, aSamples, ai);
            }
            mx.stop(); mx.release(); ex.release();
            ok = true;
        } finally {
            if (ok) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.Video.Media.IS_PENDING, 0);
                cr.update(dst, done, null, null);
            } else {
                cr.delete(dst, null, null);
            }
        }
        progress.update(100, "Terminé");
        return dst;
    }

    private static int writeAudio(MediaMuxer mx, int track, byte[] data, List<Sample> s, int i) {
        Sample a = s.get(i);
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        bi.set(0, a.size, a.pts, a.flags);
        mx.writeSampleData(track, ByteBuffer.wrap(data, a.off, a.size).slice(), bi);
        return i + 1;
    }

    /** Soft limiter: transparent below -3 dBFS, never exceeds -1 dBFS. */
    private static float limit(float v) {
        float a = Math.abs(v), knee = 0.708f, ceil = 0.891f;
        if (a <= knee) return v;
        float over = (a - knee) / (ceil - knee);
        float y = knee + (ceil - knee) * (float) Math.tanh(over);
        return Math.copySign(y, v);
    }

    private String displayName(Uri u) {
        try (Cursor c = ctx.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null) return n.replaceAll("\\.[^.]+$", "");
            }
        } catch (Exception ignored) { }
        return "Video_" + System.currentTimeMillis();
    }
}
