package com.sonpro.app;

/** Runs the enhancer over long audio in overlapping chunks (bounded memory) and measures loudness. */
final class Chunker {
    interface Source { float[] read(long start, int n) throws Exception; }
    interface Sink { void write(float[] x) throws Exception; }
    interface Step { void done(long processed, long total) throws Exception; }

    static final int CHUNK = 20 * Enhancer.SR, PRE = 2 * Enhancer.SR, POST = Enhancer.SR, XF = 960;

    static final class Stats { float gain = 1f; double inRms, outRms; }

    /** Enhances, polishes the voice, and returns stats incl. the make-up gain (speech to about -18 dBFS RMS, max +18 dB). */
    static Stats run(Enhancer en, Dereverb dv, Source src, Sink sink, long total, float preGain, Step step) throws Exception {
        float[] tail = null;
        double speechPow = 0; long speechN = 0;
        double inPow = 0, outPow = 0;
        VoiceChain vc = new VoiceChain(Enhancer.SR);
        for (long s = 0; s < total; s += CHUNK) {
            long e = Math.min(total, s + CHUNK);
            long a = Math.max(0, s - PRE), b = Math.min(total, e + POST);
            float[] x = src.read(a, (int) (b - a));
            // the AI only works on normal levels: very quiet recordings would be erased entirely
            if (preGain != 1f) for (int i = 0; i < x.length; i++) x[i] *= preGain;
            if (dv != null) x = dv.process(x);
            float[] y = en.process(x);
            int off = (int) (s - a), n = (int) (e - s);
            for (int i = 0; i < n; i++) inPow += (double) x[off + i] * x[off + i];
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
            vc.process(core);
            for (float v : core) outPow += (double) v * v;
            sink.write(core);
            for (int i = 0; i + 480 <= n; i += 480) {
                double p = 0;
                for (int j = 0; j < 480; j++) { float v = core[i + j]; p += v * v; }
                p /= 480;
                if (p > 1e-5) { speechPow += p; speechN++; }
            }
            step.done(e, total);
        }
        Stats st = new Stats();
        double rms = speechN > 0 ? Math.sqrt(speechPow / speechN) : 0;
        st.gain = rms > 0 ? (float) Math.min(Math.pow(10, 18 / 20.0), Math.pow(10, -18 / 20.0) / rms) : 1f;
        st.inRms = Math.sqrt(inPow / Math.max(1, total));
        st.outRms = Math.sqrt(outPow / Math.max(1, total));
        return st;
    }
}
