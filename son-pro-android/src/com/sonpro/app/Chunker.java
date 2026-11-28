package com.sonpro.app;

/** Runs the enhancer over long audio in overlapping chunks (bounded memory) and measures loudness. */
final class Chunker {
    interface Source { float[] read(long start, int n) throws Exception; }
    interface Sink { void write(float[] x) throws Exception; }
    interface Step { void done(long processed, long total); }

    static final int CHUNK = 20 * Enhancer.SR, PRE = 2 * Enhancer.SR, POST = Enhancer.SR, XF = 960;

    /** Returns the make-up gain that brings speech to about -18 dBFS RMS (max +15 dB). */
    static float run(Enhancer en, Source src, Sink sink, long total, Step step) throws Exception {
        float[] tail = null;
        double speechPow = 0; long speechN = 0;
        for (long s = 0; s < total; s += CHUNK) {
            long e = Math.min(total, s + CHUNK);
            long a = Math.max(0, s - PRE), b = Math.min(total, e + POST);
            float[] y = en.process(src.read(a, (int) (b - a)));
            int off = (int) (s - a), n = (int) (e - s);
            float[] core = new float[n];
            System.arraycopy(y, off, core, 0, n);
            if (tail != null) {
                for (int i = 0; i < Math.min(XF, n); i++) {
                    float w = (i + 0.5f) / XF;
                    core[i] = tail[i] * (1 - w) + core[i] * w;
                }
            }
            tail = null;
            if (e < total && off + n + XF <= y.length) { tail = new float[XF]; System.arraycopy(y, off + n, tail, 0, XF); }
            sink.write(core);
            for (int i = 0; i + 480 <= n; i += 480) {
                double p = 0;
                for (int j = 0; j < 480; j++) { float v = core[i + j]; p += v * v; }
                p /= 480;
                if (p > 1e-5) { speechPow += p; speechN++; }
            }
            step.done(e, total);
        }
        double rms = speechN > 0 ? Math.sqrt(speechPow / speechN) : 0;
        return rms > 0 ? (float) Math.min(Math.pow(10, 15 / 20.0), Math.pow(10, -18 / 20.0) / rms) : 1f;
    }
}
