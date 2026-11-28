package com.sonpro.app;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * DeepFilterNet3 speech enhancement (48 kHz mono), offline over a chunk.
 * Port of the reference pipeline from DeepFilterNet (libDF + df/enhance.py).
 */
public final class Enhancer implements AutoCloseable {
    static final int SR = 48000, N = 960, H = 480, F = N / 2 + 1, NE = 32, NDF = 96, ORD = 5, LA = 2;
    static final float ALPHA = 0.99f;

    private final OrtEnvironment env;
    private final OrtSession enc, erbDec, dfDec;
    private final int[] erb = erbFb();
    private final float[] win = new float[N];
    private final float wnorm = 1f / (N * N / (2f * H));
    private final Fft fft = new Fft(N);
    /** Residual noise level kept, so the result sounds natural rather than gated. */
    private final float attenLim;

    public Enhancer(byte[] encModel, byte[] erbModel, byte[] dfModel, float attenLimDb) throws Exception {
        env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())));
        o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        enc = env.createSession(encModel, o);
        erbDec = env.createSession(erbModel, o);
        dfDec = env.createSession(dfModel, o);
        for (int i = 0; i < N; i++) {
            double s = Math.sin(0.5 * Math.PI * (i + 0.5) / (N / 2));
            win[i] = (float) Math.sin(0.5 * Math.PI * s * s);
        }
        attenLim = attenLimDb >= 100 ? 0f : (float) Math.pow(10, -attenLimDb / 20.0);
    }

    static int[] erbFb() {
        double lo = 0, hi = 9.265 * Math.log1p((SR / 2.0) / (24.7 * 9.265));
        double step = (hi - lo) / NE, fw = (double) SR / N;
        int[] e = new int[NE];
        int prev = 0, over = 0;
        for (int i = 1; i <= NE; i++) {
            float f = (float) (24.7 * 9.265 * (Math.exp((float) (lo + i * step) / 9.265) - 1));
            int fb = Math.round(f / (float) fw);
            int nb = fb - prev - over;
            if (nb < 2) { over = 2 - nb; nb = 2; } else over = 0;
            e[i - 1] = nb; prev = fb;
        }
        e[NE - 1] += 1;
        int sum = 0; for (int v : e) sum += v;
        e[NE - 1] -= sum - F;
        return e;
    }

    /** Enhances x (48 kHz mono, any length). Output has the same length and alignment. */
    public float[] process(float[] x) throws Exception {
        int len = x.length;
        int T = (len + N) / H;
        float[] sr = new float[T * F], si = new float[T * F];
        // STFT (analysis), padded by N zeros at the end to compensate the delay
        float[] mem = new float[N - H], fr = new float[N], re = new float[F], im = new float[F];
        for (int t = 0; t < T; t++) {
            System.arraycopy(mem, 0, fr, 0, N - H);
            for (int i = 0; i < H; i++) { int idx = t * H + i; fr[N - H + i] = idx < len ? x[idx] : 0f; }
            System.arraycopy(fr, H, mem, 0, N - H);
            for (int i = 0; i < N; i++) fr[i] *= win[i];
            fft.forward(fr, re, im);
            for (int k = 0; k < F; k++) { sr[t * F + k] = re[k] * wnorm; si[t * F + k] = im[k] * wnorm; }
        }
        // Features
        float[] mn = new float[NE], un = new float[NDF];
        for (int i = 0; i < NE; i++) mn[i] = -60f + i * (-30f / (NE - 1));
        for (int i = 0; i < NDF; i++) un[i] = 0.001f + i * ((0.0001f - 0.001f) / (NDF - 1));
        float[] fe = new float[T * NE];           // [1,1,T,32], shifted by LA
        float[] fs = new float[2 * T * NDF];      // [1,2,T,96], shifted by LA
        for (int t = 0; t < T; t++) {
            int b = 0;
            int to = t - LA; // pad_feat: drop first LA frames, append LA zero frames
            for (int e = 0; e < NE; e++) {
                double p = 0;
                for (int j = 0; j < erb[e]; j++) { int k = t * F + b + j; p += sr[k] * sr[k] + si[k] * si[k]; }
                b += erb[e];
                float v = (float) (10 * Math.log10(p / erb[e] + 1e-10));
                mn[e] = v * (1 - ALPHA) + mn[e] * ALPHA;
                if (to >= 0) fe[to * NE + e] = (v - mn[e]) / 40f;
            }
            for (int k = 0; k < NDF; k++) {
                float a = sr[t * F + k], c = si[t * F + k];
                float mag = (float) Math.sqrt(a * a + c * c);
                un[k] = mag * (1 - ALPHA) + un[k] * ALPHA;
                float s = (float) Math.sqrt(un[k]);
                if (to >= 0) { fs[to * NDF + k] = a / s; fs[T * NDF + to * NDF + k] = c / s; }
            }
        }
        float[] mask, coefs;
        try (OnnxTensor tErb = OnnxTensor.createTensor(env, FloatBuffer.wrap(fe), new long[]{1, 1, T, NE});
             OnnxTensor tSpec = OnnxTensor.createTensor(env, FloatBuffer.wrap(fs), new long[]{1, 2, T, NDF})) {
            Map<String, OnnxTensor> in = new HashMap<>();
            in.put("feat_erb", tErb); in.put("feat_spec", tSpec);
            try (OrtSession.Result r = enc.run(in)) {
                Map<String, OnnxTensor> a = new HashMap<>();
                for (String k : new String[]{"emb", "e3", "e2", "e1", "e0"}) a.put(k, (OnnxTensor) r.get(k).get());
                try (OrtSession.Result rm = erbDec.run(a)) { mask = flat((OnnxTensor) rm.get(0)); }
                Map<String, OnnxTensor> d = new HashMap<>();
                d.put("emb", (OnnxTensor) r.get("emb").get()); d.put("c0", (OnnxTensor) r.get("c0").get());
                try (OrtSession.Result rd = dfDec.run(d)) { coefs = flat((OnnxTensor) rd.get(0)); }
            }
        }
        // Apply ERB mask + deep filter, then ISTFT
        float[] out = new float[T * H];
        float[] smem = new float[N - H], y = new float[N], er = new float[F], ei = new float[F];
        for (int t = 0; t < T; t++) {
            int b = 0;
            for (int e = 0; e < NE; e++) {
                float g = mask[t * NE + e];
                for (int j = 0; j < erb[e]; j++) { int k = b + j; er[k] = sr[t * F + k] * g; ei[k] = si[t * F + k] * g; }
                b += erb[e];
            }
            for (int k = 0; k < NDF; k++) {
                float ar = 0, ai = 0;
                for (int o = 0; o < ORD; o++) {
                    int ts = t - (ORD - 1 - LA) + o;
                    if (ts < 0 || ts >= T) continue;
                    float xr = sr[ts * F + k], xi = si[ts * F + k];
                    int ci = (t * NDF + k) * ORD * 2 + o * 2;
                    float cr = coefs[ci], cim = coefs[ci + 1];
                    ar += xr * cr - xi * cim; ai += xr * cim + xi * cr;
                }
                er[k] = ar; ei[k] = ai;
            }
            fft.inverse(er, ei, y);
            for (int i = 0; i < N; i++) y[i] *= win[i];
            for (int i = 0; i < H; i++) out[t * H + i] = y[i] + smem[i];
            for (int i = 0; i < N - H; i++) smem[i] = y[H + i]; // 50% overlap: N - H == H
        }
        float[] res = new float[len];
        int d = N - H;
        for (int i = 0; i < len; i++) {
            float v = i + d < out.length ? out[i + d] : 0f;
            res[i] = attenLim > 0 ? attenLim * x[i] + (1 - attenLim) * v : v;
        }
        return res;
    }

    private static float[] flat(OnnxTensor t) {
        FloatBuffer b = t.getFloatBuffer();
        float[] a = new float[b.remaining()];
        b.get(a);
        return a;
    }

    @Override public void close() throws Exception { enc.close(); erbDec.close(); dfDec.close(); }
}
