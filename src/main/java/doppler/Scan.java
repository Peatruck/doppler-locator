package doppler;

import java.util.*;

/** Finds aircraft tones, counts Doppler passes, and spots places where the recording seems to have been cut. */
final class Scan {
    /** One pass: the pitch falls by drop (a fraction) and falls fastest at time, by slope per second. */
    record Pass(double time, double drop, double slope) {}

    /** An unbroken stretch of tone. curve holds ln(Hz) once per second, starting start seconds into the audio. */
    record Tone(double start, double[] curve, int stretch, List<Pass> passes, double clarity) {
        double end() { return start + curve.length; }
    }

    /** cuts: seconds at which the recording appears to have been edited. */
    record Result(double seconds, List<Tone> tones, List<Double> cuts) {
        int passes() { return tones.stream().mapToInt(t -> t.passes.size()).sum(); }
        int stretchAt(double t) { return (int) cuts.stream().filter(c -> c <= t).count(); }
    }

    private static final double LO = 55, HI = 170, PRESENT = 2.6, JUMP = 14;

    static Result run(float[] x) {
        Spectrum s = new Spectrum(x);
        int b0 = (int) (Math.log(LO / Spectrum.LOW) / Spectrum.LOG_STEP), n = (int) (Math.log(HI / LO) / Spectrum.LOG_STEP), reach = 6;
        float[] best = new float[n];
        int[][] from = new int[s.frames][n];
        for (int k = 0; k < s.frames; k++) {
            int peak = 0;
            for (int b = 1; b < n; b++) if (best[b] > best[peak]) peak = b;
            float[] next = new float[n];
            for (int b = 0; b < n; b++) {
                float top = best[peak] - (float) JUMP;
                int src = peak;
                for (int d = Math.max(-reach, -b); d <= Math.min(reach, n - 1 - b); d++) {
                    float v = best[b + d] - 0.15f * Math.abs(d) - 0.08f * d * d; // real passes rarely exceed 2 bins
                    if (v > top) { top = v; src = b + d; }
                }
                from[k][b] = src;
                next[b] = top + s.s[k * Spectrum.BINS + b0 + b];
            }
            best = next;
        }
        int[] at = new int[s.frames];
        int b = 0;
        for (int i = 1; i < n; i++) if (best[i] > best[b]) b = i;
        for (int k = s.frames - 1; k >= 0; k--) { at[k] = b; b = from[k][b]; }

        double[] clear = new double[s.frames];
        for (int k = 0; k < s.frames; k++) {
            double m = 0, q = 0;
            for (int i = 0; i < n; i++) { double v = s.s[k * Spectrum.BINS + b0 + i]; m += v; q += v * v; }
            m /= n;
            clear[k] = (s.s[k * Spectrum.BINS + b0 + at[k]] - m) / Math.sqrt(q / n - m * m + 1e-9);
        }
        boolean[] on = new boolean[s.frames];
        for (int k = 0; k < s.frames; k++) {
            double m = 0;
            int c = 0;
            for (int i = Math.max(0, k - 10); i <= Math.min(s.frames - 1, k + 10); i++) { m += clear[i]; c++; }
            on[k] = m / c > PRESENT;
        }
        // A close pass is loud at every frequency, which hides the tone for a while. Bridge that if the path holds.
        for (int k = 1; k < s.frames; k++) {
            if (on[k] || !on[k - 1]) continue;
            int e = k;
            while (e < s.frames && !on[e] && Math.abs(at[e] - at[e - 1]) <= reach) e++;
            if (e < s.frames && on[e] && e - k <= 30 / Spectrum.HOP && Math.abs(at[e] - at[e - 1]) <= reach) Arrays.fill(on, k, e, true);
        }

        List<Double> cuts = new ArrayList<>(steps(x));
        boolean[] split = new boolean[s.frames];
        for (int k = 1; k < s.frames; k++) {
            if (Math.abs(at[k] - at[k - 1]) <= reach) continue;
            split[k] = true;
            // A clear tone that changes pitch instantly on both sides of one moment means missing time.
            if (k > 12 && k < s.frames - 12 && steady(at, on, clear, k - 12, k) && steady(at, on, clear, k, k + 12)) {
                double t = s.firstFrame + k * Spectrum.HOP;
                if (cuts.stream().noneMatch(c -> Math.abs(c - t) < 4)) cuts.add(t);
            }
        }
        Collections.sort(cuts);
        Result partial = new Result(x.length / (double) Audio.RATE, List.of(), cuts);

        List<Tone> tones = new ArrayList<>();
        int per = (int) (1 / Spectrum.HOP);
        for (int k = 0; k < s.frames; ) {
            if (!on[k]) { k++; continue; }
            int e = k + 1, stretch = partial.stretchAt(time(s, k));
            while (e < s.frames && on[e] && !split[e] && partial.stretchAt(time(s, e)) == stretch) e++;
            int secs = (e - k) / per;
            if (secs >= 20) {
                double[] c = new double[secs];
                double q = 0;
                for (int i = 0; i < secs; i++)
                    for (int j = 0; j < per; j++) {
                        c[i] += (Math.log(Spectrum.LOW) + (b0 + at[k + i * per + j]) * Spectrum.LOG_STEP) / per;
                        q += clear[k + i * per + j] / (secs * per);
                    }
                double start = time(s, k) + (per - 1) / 2.0 * Spectrum.HOP;
                tones.add(new Tone(start, c, stretch, passes(c, start), q));
            }
            k = e;
        }
        return new Result(partial.seconds, tones, cuts);
    }

    private static double time(Spectrum s, int k) { return s.firstFrame + k * Spectrum.HOP; }

    private static boolean steady(int[] at, boolean[] on, double[] clear, int a, int b) {
        double m = 0;
        for (int k = a; k < b; k++) {
            if (!on[k] || k > a && Math.abs(at[k] - at[k - 1]) > 4) return false;
            m += clear[k] / (b - a);
        }
        return m > PRESENT;
    }

    /** Steep, sustained falls in pitch: at least 6 % overall, as an aircraft goes by. */
    static List<Pass> passes(double[] c, double start) {
        int n = c.length;
        double[] f = new double[n];
        for (int i = 0; i < n; i++) {
            int a = Math.max(0, i - 2), b = Math.min(n - 1, i + 2);
            for (int j = a; j <= b; j++) f[i] += c[j] / (b - a + 1);
        }
        List<Pass> out = new ArrayList<>();
        boolean[] used = new boolean[n];
        while (true) {
            int m = -1;
            for (int i = 1; i < n - 1; i++) if (!used[i] && (m < 0 || f[i + 1] - f[i - 1] < f[m + 1] - f[m - 1])) m = i;
            if (m < 0 || f[m + 1] - f[m - 1] > -0.003) break;
            int a = m, b = m;
            while (a > 0 && !used[a - 1] && (f[a - 1] > f[a] - 0.0002 || a > 3 && f[a - 3] > f[a])) a--;
            while (b < n - 1 && !used[b + 1] && (f[b + 1] < f[b] + 0.0002 || b < n - 4 && f[b + 3] < f[b])) b++;
            for (int i = a; i <= b; i++) used[i] = true;
            double drop = 1 - Math.exp(f[b] - f[a]);
            if (drop >= 0.06 && b - a >= 6) out.add(new Pass(start + m, drop, (f[m - 1] - f[m + 1]) / 2));
        }
        out.sort(Comparator.comparingDouble(Pass::time));
        return out;
    }

    /** Moments when the background changes level at once across most frequencies and stays changed. */
    static List<Double> steps(float[] x) {
        int n = 512, hop = 250, k = (x.length - n) / hop + 1, bands = 8;
        double[][] p = new double[bands][k];
        double[] re = new double[n], im = new double[n];
        for (int i = 0; i < k; i++) {
            Arrays.fill(im, 0);
            for (int j = 0; j < n; j++) re[j] = x[i * hop + j] * (0.5 - 0.5 * Math.cos(2 * Math.PI * j / n));
            Spectrum.fft(re, im);
            for (int b = 0; b < bands; b++) {
                double[] v = new double[28];
                for (int j = 0; j < v.length; j++) { int q = 12 + b * 28 + j; v[j] = re[q] * re[q] + im[q] * im[q]; }
                Arrays.sort(v);
                p[b][i] = Math.log(v[v.length / 3] + 1e-20); // a low percentile ignores tones and voices
            }
        }
        int side = 24, near = 4;
        double[] score = new double[k];
        for (int i = side; i < k - side; i++) {
            int agree = 0;
            double sum = 0;
            for (int b = 0; b < bands; b++) {
                double before = median(p[b], i - side, i - 1), after = median(p[b], i + 2, i + side), d = after - before;
                double sharp = median(p[b], i + 2, i + 2 + near) - median(p[b], i - 1 - near, i - 1);
                double noise = Math.max(0.25, (spread(p[b], i - side, i - 1) + spread(p[b], i + 2, i + side)) / 2);
                if (Math.abs(d) > 2.5 * noise && Math.abs(d) > 1 && sharp * d > 0 && Math.abs(sharp) > 0.75 * Math.abs(d)) agree++;
                sum += Math.abs(d) / noise;
            }
            if (agree >= 5) score[i] = sum;
        }
        List<Double> out = new ArrayList<>();
        for (int i = 0; i < k; i++) {
            if (score[i] == 0) continue;
            boolean top = true;
            for (int j = Math.max(0, i - 12); j <= Math.min(k - 1, i + 12); j++) if (score[j] > score[i] || score[j] == score[i] && j < i) top = false;
            if (top) out.add((i * hop + n / 2.0) / Audio.RATE);
        }
        return out;
    }

    private static double median(double[] v, int a, int b) {
        double[] s = Arrays.copyOfRange(v, a, b);
        Arrays.sort(s);
        return s[s.length / 2];
    }

    private static double spread(double[] v, int a, int b) {
        double m = median(v, a, b);
        return 1.5 * median(Arrays.stream(v, a, b).map(q -> Math.abs(q - m)).toArray(), 0, b - a);
    }
}