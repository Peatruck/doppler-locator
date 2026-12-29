package doppler;

import java.util.Arrays;

/**
 * Spectrogram on a logarithmic frequency axis with the first three harmonics added together. A change of engine
 * pitch is then a plain shift, so trying many pitches needs no recalculation.
 */
final class Spectrum {
    static final double HOP = 0.25, LOG_STEP = 0.002, LOW = 20, HIGH = 480;
    private static final int N = 2048, WIN = 1024;
    static final int BINS = (int) (Math.log(HIGH / LOW) / LOG_STEP);
    final int frames;
    /** Standardised brightness, indexed [frame * BINS + bin]. Frame k is centred at firstFrame + k * HOP. */
    final float[] s;
    final double firstFrame = WIN / 2.0 / Audio.RATE;

    Spectrum(float[] x) {
        int hop = (int) (HOP * Audio.RATE);
        frames = (x.length - WIN) / hop + 1;
        if (x.length < WIN || frames < 40) throw new IllegalArgumentException("Need at least 11 seconds of audio");
        double[][] p = new double[N / 2][frames];
        double[] re = new double[N], im = new double[N];
        for (int k = 0; k < frames; k++) {
            Arrays.fill(re, 0);
            Arrays.fill(im, 0);
            for (int i = 0; i < WIN; i++) re[i] = x[k * hop + i] * (0.5 - 0.5 * Math.cos(2 * Math.PI * i / WIN));
            fft(re, im);
            for (int b = 0; b < N / 2; b++) p[b][k] = re[b] * re[b] + im[b] * im[b] + 1e-20;
        }
        // Dividing by each frequency's usual level removes steady tones such as mains hum.
        for (double[] row : p) {
            double[] sorted = row.clone();
            Arrays.sort(sorted);
            double floor = sorted[(int) (0.4 * frames)];
            for (int k = 0; k < frames; k++) row[k] = Math.max(-1.5, Math.min(4, Math.log(row[k] / floor)));
        }
        s = new float[frames * BINS];
        double sum = 0, sq = 0;
        for (int k = 0; k < frames; k++)
            for (int b = 0; b < BINS; b++) {
                double f = LOW * Math.exp(b * LOG_STEP), v = 0;
                for (int h = 1; h <= 3; h++) {
                    double q = h * f * N / Audio.RATE;
                    int i = (int) q;
                    if (h * f < HIGH && i + 1 < N / 2) v += p[i][k] + (q - i) * (p[i + 1][k] - p[i][k]);
                }
                s[k * BINS + b] = (float) v;
                sum += v;
                sq += v * v;
            }
        double mean = sum / s.length, sd = Math.sqrt(Math.max(1e-12, sq / s.length - mean * mean));
        for (int i = 0; i < s.length; i++) s[i] = (float) ((s[i] - mean) / sd);
    }

    static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double a = re[i]; re[i] = re[j]; re[j] = a;
                a = im[i]; im[i] = im[j]; im[j] = a;
            }
        }
        for (int len = 2; len <= n; len <<= 1)
            for (int k = 0; k < len / 2; k++) {
                double c = Math.cos(2 * Math.PI * k / len), d = -Math.sin(2 * Math.PI * k / len);
                for (int i = k; i < n; i += len) {
                    int j = i + len / 2;
                    double a = re[j] * c - im[j] * d, b = re[j] * d + im[j] * c;
                    re[j] = re[i] - a; im[j] = im[i] - b;
                    re[i] += a; im[i] += b;
                }
            }
    }
}