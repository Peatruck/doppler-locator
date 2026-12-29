package doppler;

import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.stream.*;

/** Measures mains hum in a recording and matches its wandering frequency to the GB grid's published record. */
final class Hum {
    /** hz: mains frequency once per second (value i is centred at i + 8 s); harmonics: those that stood out. */
    record Track(double[] hz, List<Integer> harmonics, double strength, boolean audible) {}

    /** start: unix s of the first sample; rms and nextRms in Hz; offset: recorder clock error seen as Hz at 50 Hz. */
    record Match(double start, double rms, double nextRms, double offset, double variation) {
        /** A clear match fits closely, well ahead of every other time, on a grid that moved enough to be distinctive. */
        boolean clear() { return rms < 0.006 && nextRms > 1.6 * rms && variation > 2.5 * rms; }
    }

    static final int WIN = 16;
    private static final int LEN = WIN * Audio.RATE, FFT = 1 << 16, HALF = 200, REACH = 4;
    private static final double STEP = 0.002;
    /** False mains frequencies, used to learn how strong a chance track looks in this recording. */
    private static final double[] DECOYS = {45.7, 46.6, 47.3, 48.1, 48.8, 51.3, 52.1, 52.8, 53.6, 54.4};

    static Track measure(float[] x) {
        int frames = (x.length - LEN) / Audio.RATE + 1;
        if (frames < 30) return new Track(new double[0], List.of(), 0, false);
        float[][] p = new float[frames][];
        IntStream.range(0, frames).parallel().forEach(k -> {
            double[] re = new double[FFT], im = new double[FFT];
            for (int i = 0; i < LEN; i++) re[i] = x[k * Audio.RATE + i] * (0.5 - 0.5 * Math.cos(2 * Math.PI * i / LEN));
            Spectrum.fft(re, im);
            float[] row = new float[FFT / 2];
            for (int b = 0; b < row.length; b++) row[b] = (float) Math.log(re[b] * re[b] + im[b] * im[b] + 1e-20);
            p[k] = row;
        });
        List<Integer> good = new ArrayList<>();
        double[] weight = new double[9];
        double strongest = 0;
        for (int h = 1; h <= 8; h++) {
            int harmonic = h;
            double real = path(levels(p, 50, harmonic)).mean;
            double[] chance = Arrays.stream(DECOYS).parallel().map(c -> path(levels(p, c, harmonic)).mean).sorted().toArray();
            double mid = (chance[4] + chance[5]) / 2, spread = Math.max(0.12, (chance[7] - chance[2]) / 1.35);
            double z = (real - mid) / spread;
            if (z > 4 && real > chance[chance.length - 1] + 0.3) {
                good.add(h);
                weight[h] = real - mid;
            }
            strongest = Math.max(strongest, z);
        }
        if (good.isEmpty()) return new Track(new double[0], good, strongest, false);
        float[][] sum = new float[frames][2 * HALF + 1];
        for (int h : good) {
            float[][] one = levels(p, 50, h);
            for (int k = 0; k < frames; k++) for (int i = 0; i < sum[k].length; i++) sum[k][i] += (float) weight[h] * one[k][i];
        }
        int[] at = path(sum).at;
        double[] hz = new double[frames];
        for (int k = 0; k < frames; k++) {
            double f = 50 + (at[k] - HALF) * STEP, total = 0, w = 0;
            for (int h : good) {
                double q = h * f * FFT / Audio.RATE;
                int b = (int) Math.round(q);
                for (int i = 0; i < 6; i++) b += p[k][b + 1] > p[k][b] ? 1 : p[k][b - 1] > p[k][b] ? -1 : 0;
                double l = p[k][b - 1], c = p[k][b], r = p[k][b + 1], bend = l - 2 * c + r;
                double fine = (b + (bend < 0 ? Math.max(-0.5, Math.min(0.5, 0.5 * (l - r) / bend)) : 0)) * Audio.RATE / FFT / h;
                if (Math.abs(fine - f) > 0.02) continue;
                double v = weight[h] * h * h; // the same error in Hz matters less at a higher harmonic
                total += v * fine;
                w += v;
            }
            hz[k] = w > 0 ? total / w : Double.NaN;
        }
        double[] ok = Arrays.stream(hz).filter(v -> !Double.isNaN(v)).toArray();
        double mean = Arrays.stream(ok).average().orElse(0), sd = Math.sqrt(Arrays.stream(ok).map(v -> (v - mean) * (v - mean)).average().orElse(1));
        // One weak line is often a motor or a chance tone; mains hum shows several harmonics that agree.
        boolean audible = strongest > 8 && (good.size() > 1 || strongest > 15) && mean > 49.7 && mean < 50.3 && sd < 0.12;
        return new Track(hz, good, strongest, audible);
    }

    /** Level above the local background near one harmonic, for mains frequencies around the given centre. */
    private static float[][] levels(float[][] p, double centre, int h) {
        float[][] out = new float[p.length][2 * HALF + 1];
        double perHz = (double) FFT / Audio.RATE;
        int from = (int) (h * (centre - 0.4) * perHz - 2.5 * perHz), to = (int) (h * (centre + 0.4) * perHz + 2.5 * perHz);
        for (int k = 0; k < p.length; k++) {
            float[] around = Arrays.copyOfRange(p[k], Math.max(1, from), Math.min(p[k].length, to));
            Arrays.sort(around);
            float floor = around[around.length / 2];
            for (int i = 0; i < out[k].length; i++) {
                double q = h * (centre + (i - HALF) * STEP) * perHz;
                int b = (int) q;
                float v = b + 1 < p[k].length ? p[k][b] + (float) (q - b) * (p[k][b + 1] - p[k][b]) : floor;
                out[k][i] = Math.max(-1, Math.min(6, v - floor));
            }
        }
        return out;
    }

    private record Path1(int[] at, double mean) {}

    /** Strongest smoothly varying path through the levels. */
    private static Path1 path(float[][] v) {
        int n = v[0].length;
        float[] best = v[0].clone();
        byte[][] back = new byte[v.length][n];
        for (int k = 1; k < v.length; k++) {
            float[] next = new float[n];
            for (int i = 0; i < n; i++) {
                float top = -1e30f;
                for (int d = -REACH; d <= REACH; d++) {
                    if (i + d < 0 || i + d >= n) continue;
                    float c = best[i + d] - 0.1f * Math.abs(d);
                    if (c > top) { top = c; back[k][i] = (byte) d; }
                }
                next[i] = top + v[k][i];
            }
            best = next;
        }
        int i = 0;
        for (int j = 1; j < n; j++) if (best[j] > best[i]) i = j;
        int[] at = new int[v.length];
        double sum = 0;
        for (int k = v.length - 1; k >= 0; k--) {
            at[k] = i;
            sum += v[k][i];
            i += back[k][i];
        }
        return new Path1(at, sum / v.length);
    }

    /** The grid's frequency once per second, from NESO monthly files ("dtm,f", in GMT). Missing seconds are NaN. */
    record Grid(long start, float[] hz) {
        static Grid read(List<Path> files, long from, long to) throws IOException {
            float[] hz = new float[Math.toIntExact(to - from)];
            Arrays.fill(hz, Float.NaN);
            for (Path file : files)
                try (var r = Files.newBufferedReader(file)) {
                    String line, day = "";
                    long midnight = 0;
                    while ((line = r.readLine()) != null) {
                        if (line.isEmpty() || !Character.isDigit(line.charAt(0))) continue;
                        boolean dateOnly = line.indexOf(',') == 10; // some files write midnight as just the date
                        if (!dateOnly && line.length() < 21) throw new IOException("Unexpected line in " + file + ": " + line);
                        if (!line.startsWith(day) || day.isEmpty()) {
                            day = line.substring(0, 10);
                            midnight = LocalDate.parse(day).toEpochDay() * 86400;
                        }
                        long t = dateOnly ? midnight : midnight + 3600L * two(line, 11) + 60L * two(line, 14) + two(line, 17);
                        if (t < from || t >= to) continue;
                        float f = Float.parseFloat(line.substring(line.indexOf(',') + 1).trim());
                        if (f > 48 && f < 52) hz[(int) (t - from)] = f;
                    }
                }
            return new Grid(from, hz);
        }

        private static int two(String s, int i) { return (s.charAt(i) - '0') * 10 + s.charAt(i + 1) - '0'; }

        /** Averaged as the measurement window averages, so the two series are alike. */
        float[] smoothed() {
            double[] w = new double[WIN + 1];
            for (int i = 0; i <= WIN; i++) w[i] = Math.pow(Math.sin(Math.PI * i / WIN), 2);
            float[] out = new float[hz.length];
            IntStream.range(0, hz.length).parallel().forEach(t -> {
                double s = 0, n = 0;
                for (int i = 0; i <= WIN; i++) if (t + i < hz.length && !Float.isNaN(hz[t + i])) { s += w[i] * hz[t + i]; n += w[i]; }
                out[t] = n > 6 ? (float) (s / n) : Float.NaN; // out[t] is centred at t + WIN / 2
            });
            return out;
        }
    }

    /** Every start time is tried. Returns the best few that are at least 30 s apart. */
    static List<Match> match(Track track, Grid grid, int count) {
        float[] g = grid.smoothed();
        double[] o = track.hz;
        int n = o.length, last = g.length - n;
        if (n == 0 || last < 1) return List.of();
        double[] cost = new double[last], shift = new double[last];
        IntStream.range(0, last).parallel().forEach(t -> {
            double[] d = new double[(n + 1) / 2];
            int m = 0;
            double s = 0, q = 0;
            for (int i = 0; i < n; i += 2) {
                double v = o[i] - g[t + i];
                if (Double.isNaN(v)) continue;
                d[m++] = v;
                s += v;
                q += v * v;
            }
            cost[t] = 1e9;
            if (m < 0.8 * d.length) return;
            double mean = s / m;
            if (Math.sqrt(Math.max(0, q / m - mean * mean)) > 0.05) return;
            // Ignore the worst tenth, where a voice or a bang has disturbed the hum.
            double[] a = new double[m];
            double c = Arrays.stream(d, 0, m).sorted().skip(m / 2).findFirst().orElse(mean);
            for (int i = 0; i < m; i++) a[i] = Math.abs(d[i] - c);
            Arrays.sort(a);
            int keep = (int) Math.ceil(0.9 * m);
            double sum = 0;
            for (int i = 0; i < keep; i++) sum += a[i] * a[i];
            if (Math.abs(c) > 0.015) return; // 300 parts per million: no working recorder is that far out
            cost[t] = Math.sqrt(sum / keep);
            shift[t] = c;
        });
        List<Integer> top = new ArrayList<>();
        for (int c = 0; c < count + 1; c++) {
            int best = -1;
            for (int t = 0; t < last; t++) {
                if (cost[t] >= 1e9 || best >= 0 && cost[t] >= cost[best]) continue;
                int at = t;
                if (top.stream().noneMatch(u -> Math.abs(u - at) < 30)) best = t;
            }
            if (best < 0) break;
            top.add(best);
        }
        double mean = Arrays.stream(o).filter(v -> !Double.isNaN(v)).average().orElse(50);
        double sd = Math.sqrt(Arrays.stream(o).filter(v -> !Double.isNaN(v)).map(v -> (v - mean) * (v - mean)).average().orElse(0));
        List<Match> out = new ArrayList<>();
        for (int i = 0; i < Math.min(count, top.size()); i++) {
            int t = top.get(i);
            double next = i + 1 < top.size() ? cost[top.get(i + 1)] : 1e9;
            out.add(new Match(grid.start + t, cost[t], next, shift[t], sd));
        }
        return out;
    }
}