package com.sonpro.app;

/** Real FFT of size 960 (mixed radix 2/3/5), forward and unnormalized inverse. */
final class Fft {
    final int n;
    private final double[] cos, sin;
    private final double[] bre, bim, tre, tim;

    Fft(int n) {
        this.n = n;
        cos = new double[n]; sin = new double[n];
        for (int i = 0; i < n; i++) { cos[i] = Math.cos(2 * Math.PI * i / n); sin[i] = Math.sin(2 * Math.PI * i / n); }
        bre = new double[n]; bim = new double[n]; tre = new double[n]; tim = new double[n];
    }

    /** Recursive decimation-in-time complex FFT with sign -1 (forward) or +1 (inverse). */
    private void fft(double[] re, double[] im, int off, int stride, int len, double[] ore, double[] oim, int ooff, int sign) {
        if (len == 1) { ore[ooff] = re[off]; oim[ooff] = im[off]; return; }
        int p = (len % 2 == 0) ? 2 : (len % 3 == 0) ? 3 : (len % 5 == 0) ? 5 : len;
        int m = len / p;
        if (p == len) { // naive DFT for leftover prime
            int step = n / len;
            for (int k = 0; k < len; k++) {
                double sr = 0, si = 0;
                for (int j = 0; j < len; j++) {
                    int t = (j * k % len) * step;
                    double c = cos[t], s = sign * sin[t];
                    double xr = re[off + j * stride], xi = im[off + j * stride];
                    sr += xr * c - xi * s; si += xr * s + xi * c;
                }
                ore[ooff + k] = sr; oim[ooff + k] = si;
            }
            return;
        }
        for (int q = 0; q < p; q++) fft(re, im, off + q * stride, stride * p, m, ore, oim, ooff + q * m, sign);
        int step = n / len;
        double[] ar = new double[p], ai = new double[p];
        for (int k = 0; k < m; k++) {
            for (int q = 0; q < p; q++) {
                int t = (q * k * step) % n;
                double c = cos[t], s = sign * sin[t];
                double xr = ore[ooff + q * m + k], xi = oim[ooff + q * m + k];
                ar[q] = xr * c - xi * s; ai[q] = xr * s + xi * c;
            }
            for (int r = 0; r < p; r++) {
                double sr = 0, si = 0;
                for (int q = 0; q < p; q++) {
                    int t = ((q * r * m) % len) * step;
                    double c = cos[t], s = sign * sin[t];
                    sr += ar[q] * c - ai[q] * s; si += ar[q] * s + ai[q] * c;
                }
                tre[r] = sr; tim[r] = si;
            }
            for (int r = 0; r < p; r++) { ore[ooff + r * m + k] = tre[r]; oim[ooff + r * m + k] = tim[r]; }
        }
    }

    /** x[n] -> re/im[n/2+1] */
    void forward(float[] x, float[] re, float[] im) {
        double[] ir = new double[n], ii = new double[n];
        for (int i = 0; i < n; i++) ir[i] = x[i];
        fft(ir, ii, 0, 1, n, bre, bim, 0, -1);
        for (int k = 0; k <= n / 2; k++) { re[k] = (float) bre[k]; im[k] = (float) bim[k]; }
    }

    /** re/im[n/2+1] -> x[n], unnormalized (like realfft inverse). */
    void inverse(float[] re, float[] im, float[] x) {
        double[] ir = new double[n], ii = new double[n];
        for (int k = 0; k <= n / 2; k++) { ir[k] = re[k]; ii[k] = im[k]; }
        ii[0] = 0; ii[n / 2] = 0;
        for (int k = n / 2 + 1; k < n; k++) { ir[k] = re[n - k]; ii[k] = -im[n - k]; }
        fft(ir, ii, 0, 1, n, bre, bim, 0, 1);
        for (int i = 0; i < n; i++) x[i] = (float) bre[i];
    }
}
