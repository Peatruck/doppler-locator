package doppler;

import java.util.*;
import java.util.stream.*;

/**
 * Finds aircraft, listener position and start time together when the clock is only roughly known. It compares the
 * traced pitch curve with each flight's predicted curve; the unknown engine pitch drops out as a constant offset.
 */
final class CurveSearch {
    /** misfit: root-mean-square pitch difference as a fraction (0.01 is one per cent), with outliers capped. */
    record Hit(FlightTrack flight, double lat, double lon, double start, double misfit, double pitch) {}

    private static final double STEP = 1;
    /** How far into the audio the first value of a traced curve lies. */
    static final double FIRST_SECOND = 0.9;
    /** One second of misread pitch counts no more than an error of this fraction. */
    private static final double CAP = 0.02;
    private final double[] curve;
    private final double from, to;
    private final Terrain terrain;
    private final Doppler air;

    /** curve: natural log of pitch once per second; start time searched between from and to (unix s). */
    CurveSearch(double[] curve, double from, double to, Terrain terrain, Doppler air) {
        this.curve = curve;
        this.from = from;
        this.to = to;
        this.terrain = terrain;
        this.air = air;
    }

    /** Follows the strongest continuous tone, and returns ln(Hz) once per second from the first frame centre. */
    static double[] trace(Spectrum s, double minHz, double maxHz) {
        int b0 = (int) (Math.log(minHz / Spectrum.LOW) / Spectrum.LOG_STEP), n = (int) (Math.log(maxHz / minHz) / Spectrum.LOG_STEP);
        int reach = 6; // 4.8 % per second
        float[] best = new float[n];
        byte[][] back = new byte[s.frames][n];
        for (int k = 0; k < s.frames; k++) {
            float[] next = new float[n];
            for (int b = 0; b < n; b++) {
                float top = -1e30f;
                for (int d = -reach; d <= reach; d++) {
                    int p = b + d;
                    if (p < 0 || p >= n) continue;
                    float v = best[p] - 0.15f * Math.abs(d);
                    if (v > top) { top = v; back[k][b] = (byte) d; }
                }
                next[b] = top + s.s[k * Spectrum.BINS + b0 + b];
            }
            best = next;
        }
        int b = 0;
        for (int i = 1; i < n; i++) if (best[i] > best[b]) b = i;
        double[] all = new double[s.frames];
        for (int k = s.frames - 1; k >= 0; k--) {
            all[k] = Math.log(Spectrum.LOW) + (b0 + b) * Spectrum.LOG_STEP;
            b += back[k][b];
        }
        int per = (int) (STEP / Spectrum.HOP);
        return IntStream.range(0, (s.frames - per / 2) / per)
            .mapToDouble(i -> Arrays.stream(all, i * per, i * per + per).average().orElseThrow()).toArray();
    }

    List<Hit> search(List<FlightTrack> flights, double maxAltitude, double range, double grid, int count) {
        return flights.parallelStream().map(f -> best(f, maxAltitude, range, grid)).filter(Objects::nonNull)
            .sorted(Comparator.comparingDouble(Hit::misfit)).limit(count).toList();
    }

    private Hit best(FlightTrack f, double maxAltitude, double range, double grid) {
        var mid = f.fixes.get(f.fixes.size() / 2);
        LocalFrame frame = new LocalFrame(mid.lat(), mid.lon());
        var path = new FlightTrack.Path3(f, frame);
        Set<Long> cells = new HashSet<>();
        int r = (int) Math.ceil(range / grid);
        double[] p = new double[7];
        long lastCell = Long.MIN_VALUE;
        for (double t = from; t < to + curve.length; t += 5) {
            if (!path.at(t, p) || p[2] > maxAltitude) continue;
            int cx = (int) Math.round(p[0] / grid), cy = (int) Math.round(p[1] / grid);
            if (key(cx, cy) == lastCell) continue;
            lastCell = key(cx, cy);
            for (int i = -r; i <= r; i++) for (int j = -r; j <= r; j++) if (i * i + j * j <= r * r) cells.add(key(cx + i, cy + j));
        }
        List<double[]> all = new ArrayList<>(), top = new ArrayList<>(); // misfit, east, north, start
        for (long c : cells) {
            double[] h = slide(frame, path, (int) (c >> 32) * grid, (int) c * grid, from, to, 4);
            if (h != null) all.add(h);
        }
        // Refine from well-separated starting points, since the best coarse ones tend to sit side by side.
        all.sort(Comparator.comparingDouble(q -> q[0]));
        for (double[] h : all) {
            if (top.stream().noneMatch(q -> Math.hypot(q[1] - h[1], q[2] - h[2]) < 1.5 * grid)) top.add(h);
            if (top.size() == 16) break;
        }
        double[] win = null;
        for (double[] rough : top) {
            double[] h = slide(frame, path, rough[1], rough[2], rough[3] - 15, rough[3] + 15, 1);
            if (h == null) continue;
            for (double step = grid / 2; step > 5; step /= 2)
                for (int round = 0; round < 12; round++) {
                    double[] was = h;
                    for (int i = 0; i < 9; i++) {
                        if (i == 4) continue;
                        double[] q = slide(frame, path, was[1] + (i % 3 - 1) * step, was[2] + (i / 3 - 1) * step, was[3] - 15, was[3] + 15, 1);
                        if (q != null && q[0] < h[0]) h = q;
                    }
                    if (h == was) break;
                }
            if (win == null || h[0] < win[0]) win = h;
        }
        if (win == null) return null;
        double[] ll = frame.toLatLon(win[1], win[2]);
        return new Hit(f, ll[0], ll[1], win[3], win[0], Math.exp(win[4]));
    }

    private static long key(int x, int y) { return (long) x << 32 | y & 0xffffffffL; }

    /** Misfit and mean offset of the curve against predictions starting at index d, or null when they cannot match. */
    static double[] compare(double[] curve, double[] pred, int d, int skip) {
        double sum = 0, sq = 0;
        int m = 0;
        for (int k = 0; k < curve.length; k += skip) {
            double v = curve[k] - pred[d + k];
            if (Double.isNaN(v)) continue;
            sum += v;
            sq += v * v;
            m++;
        }
        if (m * skip < 0.9 * curve.length) return null;
        double mean = sum / m;
        if (Math.sqrt(Math.max(0, sq / m - mean * mean)) > 0.1) return null; // hopeless
        for (int pass = 0; pass < 3; pass++) {
            double s1 = 0;
            int in = 0;
            for (int k = 0; k < curve.length; k += skip) {
                double v = curve[k] - pred[d + k];
                if (Math.abs(v - mean) < 2 * CAP) { s1 += v; in++; }
            }
            if (in * skip < curve.length / 2) break;
            mean = s1 / in;
        }
        double cost = 0;
        for (int k = 0; k < curve.length; k += skip) {
            double v = Math.abs(curve[k] - pred[d + k] - mean);
            if (!Double.isNaN(v)) cost += Math.min(v * v, CAP * CAP);
        }
        return new double[] {Math.sqrt(cost / m), mean};
    }

    /** Best start time for one listener position: {misfit, east, north, start, ln pitch}. Compares every skip-th second. */
    private double[] slide(LocalFrame frame, FlightTrack.Path3 path, double e, double n, double lo, double hi, int skip) {
        lo = Math.max(lo, from);
        hi = Math.min(hi, to);
        double[] ll = frame.toLatLon(e, n), s = new double[7];
        double elev = terrain.elevation(ll[0], ll[1]);
        if (Double.isNaN(elev)) return null;
        double[] at = frame.toEnu(ll[0], ll[1], elev + 1.5);
        double[] pred = new double[(int) ((hi - lo) / STEP) + curve.length + 1];
        for (int i = 0; i < pred.length; i++) pred[i] = Math.log(air.ratio(path, at[0], at[1], at[2], lo + i * STEP, s));
        double best = 1e9, start = 0, pitch = 0;
        for (int d = 0; d + curve.length <= pred.length; d++) {
            double[] c = compare(curve, pred, d, skip);
            if (c != null && c[0] < best) { best = c[0]; start = lo + d * STEP; pitch = c[1]; }
        }
        return best == 1e9 ? null : new double[] {best, e, n, start, pitch};
    }
}