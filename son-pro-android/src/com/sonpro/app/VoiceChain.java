package com.sonpro.app;

/**
 * "Studio voice" polish applied after noise removal, streaming (state kept between calls):
 * rumble cut, slight mud cut, presence and air lift, then a smooth voice compressor.
 */
final class VoiceChain {
    private final Biquad[] eq;
    private double env = 0; // compressor envelope (power)
    private final double att, rel;

    VoiceChain(int sr) {
        eq = new Biquad[]{
                Biquad.highPass(sr, 75, 0.707),
                Biquad.highPass(sr, 75, 0.707),          // 24 dB/oct below 75 Hz: rumble, handling
                Biquad.lowShelf(sr, 150, 0.7, 2.5),      // warmth, "close to the mic"
                Biquad.peak(sr, 380, 1.2, -3.0),         // less boxy / room
                Biquad.peak(sr, 3200, 0.9, 3.0),         // presence, intelligibility
                Biquad.peak(sr, 6800, 3.0, -1.5),        // tame harsh "s"
                Biquad.highShelf(sr, 11000, 0.7, 2.5),   // air
        };
        att = Math.exp(-1.0 / (0.005 * sr));
        rel = Math.exp(-1.0 / (0.120 * sr));
    }

    void process(float[] x) {
        for (int i = 0; i < x.length; i++) {
            double v = x[i];
            for (Biquad b : eq) v = b.run(v);
            double p = v * v;
            env = p > env ? att * env + (1 - att) * p : rel * env + (1 - rel) * p;
            double db = 10 * Math.log10(env + 1e-12);
            // 3:1 above -26 dBFS, soft knee of 6 dB
            double over = db + 26, g = 0;
            if (over > 3) g = -(over - 0) * (1 - 1 / 3.0);
            else if (over > -3) g = -((over + 3) * (over + 3) / 12.0) * (1 - 1 / 3.0);
            x[i] = (float) (v * Math.pow(10, g / 20));
        }
    }

    static final class Biquad {
        final double b0, b1, b2, a1, a2; double z1, z2;
        Biquad(double b0, double b1, double b2, double a0, double a1, double a2) {
            this.b0 = b0 / a0; this.b1 = b1 / a0; this.b2 = b2 / a0; this.a1 = a1 / a0; this.a2 = a2 / a0;
        }
        double run(double x) { double y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y; }
        static Biquad highPass(int sr, double f, double q) {
            double w = 2 * Math.PI * f / sr, c = Math.cos(w), a = Math.sin(w) / (2 * q);
            return new Biquad((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + a, -2 * c, 1 - a);
        }
        static Biquad peak(int sr, double f, double q, double db) {
            double A = Math.pow(10, db / 40), w = 2 * Math.PI * f / sr, c = Math.cos(w), a = Math.sin(w) / (2 * q);
            return new Biquad(1 + a * A, -2 * c, 1 - a * A, 1 + a / A, -2 * c, 1 - a / A);
        }
        static Biquad lowShelf(int sr, double f, double q, double db) {
            double A = Math.pow(10, db / 40), w = 2 * Math.PI * f / sr, c = Math.cos(w), s = Math.sin(w), a = s / (2 * q), r = 2 * Math.sqrt(A) * a;
            return new Biquad(A * ((A + 1) - (A - 1) * c + r), 2 * A * ((A - 1) - (A + 1) * c), A * ((A + 1) - (A - 1) * c - r),
                    (A + 1) + (A - 1) * c + r, -2 * ((A - 1) + (A + 1) * c), (A + 1) + (A - 1) * c - r);
        }
        static Biquad highShelf(int sr, double f, double q, double db) {
            double A = Math.pow(10, db / 40), w = 2 * Math.PI * f / sr, c = Math.cos(w), s = Math.sin(w), a = s / (2 * q), r = 2 * Math.sqrt(A) * a;
            return new Biquad(A * ((A + 1) + (A - 1) * c + r), -2 * A * ((A - 1) + (A + 1) * c), A * ((A + 1) + (A - 1) * c - r),
                    (A + 1) - (A - 1) * c + r, 2 * ((A - 1) - (A + 1) * c), (A + 1) - (A - 1) * c - r);
        }
    }
}
