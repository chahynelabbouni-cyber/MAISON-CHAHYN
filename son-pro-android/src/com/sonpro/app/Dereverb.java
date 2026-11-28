package com.sonpro.app;

/**
 * Room-echo removal by Weighted Prediction Error (WPE, Nakatani/Yoshioka): in each frequency band the
 * late reverberation is predicted from the past frames and subtracted, which removes the "far away,
 * in a room" sound while keeping the direct voice. Offline over a chunk, 48 kHz mono.
 */
final class Dereverb {
    static final int N = 1536, H = 384, F = N / 2 + 1;
    private final int taps, delay, iters;
    private final float[] win = new float[N];
    private final Fft fft = new Fft(N);
    private final float strength;

    /** strength 0..1: how much of the predicted reverberation is removed. */
    float rt60 = 0.5f, gMinDb = -15f, beta = 1f;
    Dereverb(float strength) { this(strength, 12, 3, 3); }
    Dereverb(float strength, int taps, int delay, int iters) {
        this.taps = taps; this.delay = delay; this.iters = iters; this.strength = strength;
        for (int i = 0; i < N; i++) win[i] = (float) Math.sqrt(0.5 - 0.5 * Math.cos(2 * Math.PI * i / N));
    }

    float[] process(float[] x) {
        if (strength <= 0) return x;
        int len = x.length, T = (len + N) / H + 1;
        float[] yr = new float[T * F], yi = new float[T * F];
        float[] fr = new float[N], re = new float[F], im = new float[F];
        for (int t = 0; t < T; t++) {
            int s0 = t * H - (N - H);
            for (int i = 0; i < N; i++) { int k = s0 + i; fr[i] = (k >= 0 && k < len ? x[k] : 0f) * win[i]; }
            fft.forward(fr, re, im);
            System.arraycopy(re, 0, yr, t * F, F); System.arraycopy(im, 0, yi, t * F, F);
        }
        float[] dr = new float[T * F], di = new float[T * F];
        final float[] fyr = yr, fyi = yi, fdr = dr, fdi = di; final int fT = T;
        int nt = Math.max(1, Math.min(6, Runtime.getRuntime().availableProcessors()));
        Thread[] th = new Thread[nt];
        for (int k = 0; k < nt; k++) {
            final int f0 = k * F / nt, f1 = (k + 1) * F / nt;
            th[k] = new Thread(new Runnable() { @Override public void run() { wpeBins(f0, f1, fyr, fyi, fdr, fdi, fT); } });
            th[k].start();
        }
        for (Thread t : th) { try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
        // late-reverb spectral suppression (Lebart / Habets): reverb energy now ~ decayed energy of 50 ms ago
        if (rt60 > 0) {
            int nd = Math.max(1, Math.round(0.05f * 48000 / H));
            double decay = Math.exp(-2 * 3 * Math.log(10) / rt60 * nd * H / 48000.0);
            double gmin = Math.pow(10, gMinDb / 20.0), a = 0.6;
            double[] p = new double[T];
            double[] gPrev = new double[F];
            java.util.Arrays.fill(gPrev, 1);
            for (int f = 0; f < F; f++) {
                double sm = 0;
                for (int t = 0; t < T; t++) { double r0 = dr[t * F + f], i0 = di[t * F + f]; sm = a * sm + (1 - a) * (r0 * r0 + i0 * i0); p[t] = sm; }
                double g1 = 1;
                for (int t = 0; t < T; t++) {
                    double late = t >= nd ? decay * p[t - nd] : 0;
                    double cur = p[t] + 1e-12;
                    double g = Math.max(gmin, 1 - beta * strength * late / cur);
                    g = 0.5 * g + 0.5 * g1; g1 = g; // smooth over time against musical noise
                    dr[t * F + f] *= g; di[t * F + f] *= g;
                }
            }
        }
        float[] out = new float[len + N + H];
        float[] y = new float[N];
        for (int t = 0; t < T; t++) {
            System.arraycopy(dr, t * F, re, 0, F); System.arraycopy(di, t * F, im, 0, F);
            fft.inverse(re, im, y);
            int s0 = t * H - (N - H);
            for (int i = 0; i < N; i++) { int k = s0 + i; if (k >= 0 && k < out.length) out[k] += y[i] * win[i] / (N * 2f); }
        }
        float[] r = new float[len];
        System.arraycopy(out, 0, r, 0, len);
        return r;
    }

    private void wpeBins(int f0, int f1, float[] yr, float[] yi, float[] dr, float[] di, int T) {
        int K = taps;
        double[] Rr = new double[K * K], Ri = new double[K * K], Pr = new double[K], Pi = new double[K];
        double[] gr = new double[K], gi = new double[K];
        double[] lam = new double[T];
        for (int f = f0; f < f1; f++) {
            for (int t = 0; t < T; t++) { dr[t * F + f] = yr[t * F + f]; di[t * F + f] = yi[t * F + f]; }
            if (f < 3) continue; // below ~90 Hz: nothing useful, keep as is
            for (int it = 0; it < iters; it++) {
                double mean = 0;
                for (int t = 0; t < T; t++) {
                    // power of the current estimate, lightly smoothed over neighbouring frames
                    double p = 0; int c = 0;
                    for (int u = Math.max(0, t - 1); u <= Math.min(T - 1, t + 1); u++) { double a = dr[u * F + f], b = di[u * F + f]; p += a * a + b * b; c++; }
                    lam[t] = p / c; mean += lam[t];
                }
                mean /= T;
                double floor = Math.max(1e-10, mean * 1e-3);
                java.util.Arrays.fill(Rr, 0); java.util.Arrays.fill(Ri, 0); java.util.Arrays.fill(Pr, 0); java.util.Arrays.fill(Pi, 0);
                for (int t = delay + K - 1; t < T; t++) {
                    double w = 1.0 / Math.max(lam[t], floor);
                    for (int a = 0; a < K; a++) {
                        int ta = (t - delay - a) * F + f;
                        double ar = yr[ta], ai = yi[ta];
                        // P += ytilde * conj(y_t) * w
                        double cr = yr[t * F + f], ci = yi[t * F + f];
                        Pr[a] += (ar * cr + ai * ci) * w; Pi[a] += (ai * cr - ar * ci) * w;
                        for (int b = a; b < K; b++) {
                            int tb = (t - delay - b) * F + f;
                            double br = yr[tb], bi = yi[tb];
                            // R[a][b] += ya * conj(yb) * w
                            Rr[a * K + b] += (ar * br + ai * bi) * w; Ri[a * K + b] += (ai * br - ar * bi) * w;
                        }
                    }
                }
                double tr = 0;
                for (int a = 0; a < K; a++) {
                    for (int b = 0; b < a; b++) { Rr[a * K + b] = Rr[b * K + a]; Ri[a * K + b] = -Ri[b * K + a]; }
                    tr += Rr[a * K + a];
                }
                double reg = 1e-3 * tr / K + 1e-12;
                for (int a = 0; a < K; a++) Rr[a * K + a] += reg;
                if (!solve(Rr, Ri, Pr, Pi, gr, gi, K)) break;
                // d_t = y_t - s * g^H ytilde
                for (int t = 0; t < T; t++) {
                    double er = 0, ei = 0;
                    for (int a = 0; a < K; a++) {
                        int ta = t - delay - a; if (ta < 0) break;
                        double ar = yr[ta * F + f], ai = yi[ta * F + f];
                        // conj(g) * y
                        er += gr[a] * ar + gi[a] * ai; ei += gr[a] * ai - gi[a] * ar;
                    }
                    dr[t * F + f] = (float) (yr[t * F + f] - strength * er);
                    di[t * F + f] = (float) (yi[t * F + f] - strength * ei);
                }
            }
        }
    }

    /** Complex Gaussian elimination with partial pivoting: (Rr + i Ri) g = (Pr + i Pi). */
    private static boolean solve(double[] Ar0, double[] Ai0, double[] br0, double[] bi0, double[] xr, double[] xi, int n) {
        double[] Ar = Ar0.clone(), Ai = Ai0.clone(), br = br0.clone(), bi = bi0.clone();
        for (int c = 0; c < n; c++) {
            int piv = c; double best = -1;
            for (int r = c; r < n; r++) { double m = Ar[r * n + c] * Ar[r * n + c] + Ai[r * n + c] * Ai[r * n + c]; if (m > best) { best = m; piv = r; } }
            if (best <= 1e-30) return false;
            if (piv != c) {
                for (int k = 0; k < n; k++) {
                    double t = Ar[c * n + k]; Ar[c * n + k] = Ar[piv * n + k]; Ar[piv * n + k] = t;
                    t = Ai[c * n + k]; Ai[c * n + k] = Ai[piv * n + k]; Ai[piv * n + k] = t;
                }
                double t = br[c]; br[c] = br[piv]; br[piv] = t; t = bi[c]; bi[c] = bi[piv]; bi[piv] = t;
            }
            double pr = Ar[c * n + c], pi = Ai[c * n + c], pm = pr * pr + pi * pi;
            for (int r = c + 1; r < n; r++) {
                double ar = Ar[r * n + c], ai = Ai[r * n + c];
                double fr = (ar * pr + ai * pi) / pm, fi = (ai * pr - ar * pi) / pm; // a / p
                for (int k = c; k < n; k++) {
                    double cr = Ar[c * n + k], ci = Ai[c * n + k];
                    Ar[r * n + k] -= fr * cr - fi * ci; Ai[r * n + k] -= fr * ci + fi * cr;
                }
                br[r] -= fr * br[c] - fi * bi[c]; bi[r] -= fr * bi[c] + fi * br[c];
            }
        }
        for (int r = n - 1; r >= 0; r--) {
            double sr = br[r], si = bi[r];
            for (int k = r + 1; k < n; k++) { double ar = Ar[r * n + k], ai = Ai[r * n + k]; sr -= ar * xr[k] - ai * xi[k]; si -= ar * xi[k] + ai * xr[k]; }
            double pr = Ar[r * n + r], pi = Ai[r * n + r], pm = pr * pr + pi * pi;
            xr[r] = (sr * pr + si * pi) / pm; xi[r] = (si * pr - sr * pi) / pm;
        }
        return true;
    }
}
