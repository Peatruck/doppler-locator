package doppler;

import java.util.*;
import java.util.stream.*;

/** Finds the ground points where a flight would have produced the recorded Doppler curve. */
final class Matcher {
    /** clipStart: unix s, e.g. from mains-hum matching; timeError: its one-sigma uncertainty in seconds. */
    record Config(double clipStart, double timeError, Doppler air, double minPitch, double maxPitch,
                  double range, double grid, boolean blocking) {
        static Config of(double clipStart, double timeError) {
            return new Config(clipStart, timeError, new Doppler(340, 0, 0), 70, 130, 8000, 200, true);
        }
    }

    /** score: relative evidence, higher is better; clockShift: correction applied to clipStart. */
    record Match(FlightTrack flight, double lat, double lon, double elevation, double score, double clockShift,
                 double pitch, double slantRange) {}

    private static final double EAR_HEIGHT = 1.5;
    /** Neighbouring frames and bins overlap, so they count as fewer independent observations. */
    private static final double OVERLAP = 1.8;

    private final Spectrum spec;
    private final Terrain terrain;
    private final Config cfg;
    private final int pad;

    Matcher(Spectrum spec, Terrain terrain, Config cfg) {
        this.spec = spec;
        this.terrain = terrain;
        this.cfg = cfg;
        pad = Math.max(2, (int) Math.ceil(3 * cfg.timeError / Spectrum.HOP));
    }

    private final class Scene {
        final FlightTrack flight;
        final LocalFrame frame;
        final FlightTrack.Path3 path;
        final double[] box = {1e18, -1e18, 1e18, -1e18};
        final List<double[]> along = new ArrayList<>();

        Scene(FlightTrack f) {
            flight = f;
            double from = cfg.clipStart - 25 - pad * Spectrum.HOP;
            double to = cfg.clipStart + (spec.frames + pad) * Spectrum.HOP;
            var inTime = f.fixes.stream().filter(x -> x.time() >= from - 30 && x.time() <= to + 30).toList();
            if (inTime.size() < 2) { frame = null; path = null; return; }
            var mid = inTime.get(inTime.size() / 2);
            frame = new LocalFrame(mid.lat(), mid.lon());
            path = new FlightTrack.Path3(f, frame);
            double[] p = new double[7];
            for (double t = from; t <= to; t += 1)
                if (path.at(t, p)) {
                    along.add(p.clone());
                    box[0] = Math.min(box[0], p[0]); box[1] = Math.max(box[1], p[0]);
                    box[2] = Math.min(box[2], p[1]); box[3] = Math.max(box[3], p[1]);
                }
        }

        boolean near(double e, double n) {
            for (double[] p : along) if (Math.hypot(p[0] - e, p[1] - n) < cfg.range) return true;
            return false;
        }
    }

    private record Point(Scene scene, double e, double n, Match match) {}

    /** Distinct locations, best first. */
    List<Match> locate(List<FlightTrack> flights, int count) {
        List<Point> coarse = new ArrayList<>();
        for (FlightTrack f : flights) {
            Scene sc = new Scene(f);
            if (sc.along.isEmpty()) continue;
            int nx = (int) ((sc.box[1] - sc.box[0] + 2 * cfg.range) / cfg.grid) + 1;
            int ny = (int) ((sc.box[3] - sc.box[2] + 2 * cfg.range) / cfg.grid) + 1;
            List<Point> pts = IntStream.range(0, nx * ny).parallel().mapToObj(i -> {
                double e = sc.box[0] - cfg.range + (i % nx) * cfg.grid, n = sc.box[2] - cfg.range + (i / nx) * cfg.grid;
                return sc.near(e, n) ? score(sc, e, n, true, null) : null;
            }).filter(Objects::nonNull).toList();
            coarse.addAll(spread(pts, 500, 4 * count));
        }
        List<Point> fine = spread(coarse, 0, 4 * count).parallelStream().map(this::refine).toList();
        return spread(fine, 300, count).stream().map(Point::match).toList();
    }

    /** Best score close to a suspected location, or null when the flight or terrain does not cover it. */
    Match scoreNear(FlightTrack flight, double lat, double lon) {
        Scene sc = new Scene(flight);
        if (sc.along.isEmpty()) return null;
        double[] p = sc.frame.toEnu(lat, lon, 0);
        Point at = score(sc, p[0], p[1], false, null);
        return at == null ? null : refine(at).match;
    }

    /** Best-scoring points no closer together than the given distance. */
    private static List<Point> spread(List<Point> pts, double apart, int count) {
        List<Point> kept = new ArrayList<>();
        for (Point p : pts.stream().sorted(Comparator.comparingDouble((Point q) -> -q.match.score)).toList()) {
            if (kept.stream().noneMatch(q -> q.scene == p.scene && Math.hypot(q.e - p.e, q.n - p.n) < apart)) kept.add(p);
            if (kept.size() == count) break;
        }
        return kept;
    }

    private Point refine(Point start) {
        Point best = score(start.scene, start.e, start.n, false, null);
        if (best == null) return start;
        for (double step = cfg.grid / 2; step >= 10; step /= 2)
            for (int round = 0; round < 6; round++) {
                Point from = best;
                for (int i = 0; i < 9; i++) {
                    if (i == 4) continue;
                    Point p = score(start.scene, from.e + (i % 3 - 1) * step, from.n + (i / 3 - 1) * step, false, from.match);
                    if (p != null && p.match.score > best.match.score) best = p;
                }
                if (best == from) break;
            }
        return best;
    }

    /** hint: a match a short distance away, which limits the pitches and clock shifts worth trying. */
    private Point score(Scene sc, double e, double n, boolean fast, Match hint) {
        double[] ll = sc.frame.toLatLon(e, n);
        double elev = terrain.elevation(ll[0], ll[1]);
        if (Double.isNaN(elev)) return null;
        double[] at = sc.frame.toEnu(ll[0], ll[1], elev + EAR_HEIGHT);
        int stride = fast ? 2 : 1, len = spec.frames + 2 * pad;
        double[] weight = new double[len];
        int[] shift = new int[len];
        double[] st = new double[7];
        double nearest = Double.MAX_VALUE, loudest = 0, loss = 0, nextLoss = -1;
        for (int j = 0; j < len; j += stride) {
            double t = cfg.clipStart + spec.firstFrame + (j - pad) * Spectrum.HOP;
            double r = cfg.air.ratio(sc.path, at[0], at[1], at[2], t, st);
            if (!(r > 0)) continue;
            if (cfg.blocking && j >= nextLoss) {
                double[] src = sc.frame.toLatLon(st[0], st[1]);
                double[] flat = sc.frame.toEnu(src[0], src[1], 0);
                loss = Terrain.blockingDb(terrain, ll[0], ll[1], elev + EAR_HEIGHT, src[0], src[1], st[2] - flat[2],
                    Math.max(1, Math.hypot(st[0] - at[0], st[1] - at[1])));
                nextLoss = j + (fast ? 16 : 8);
            }
            double dist = Math.sqrt(sq(st[0] - at[0]) + sq(st[1] - at[1]) + sq(st[2] - at[2]));
            nearest = Math.min(nearest, dist);
            // Trust the parts expected to be loudest, but only partly: wind and weather change loudness.
            weight[j] = Math.sqrt(Math.pow(10, -loss / 20) / dist);
            shift[j] = (int) Math.round(Math.log(r) / Spectrum.LOG_STEP);
            loudest = Math.max(loudest, weight[j]);
        }
        if (loudest == 0) return null;

        int b0 = bin(cfg.minPitch), b1 = bin(cfg.maxPitch), bStep = fast ? 3 : 1, dStep = fast ? 2 : 1;
        int d0 = 0, d1 = 2 * pad;
        if (hint != null) {
            int b = bin(hint.pitch), d = pad + (int) Math.round(hint.clockShift / Spectrum.HOP);
            b0 = Math.max(b0, b - 15); b1 = Math.min(b1, b + 15);
            d0 = Math.max(d0, d - 6); d1 = Math.min(d1, d + 6);
        }
        double best = -1e18, bestShift = 0, bestPitch = 0;
        int[] base = new int[spec.frames];
        float[] w = new float[spec.frames];
        for (int d = d0; d <= d1; d += dStep) {
            int m = 0;
            double ww = 0;
            for (int k = (stride - d % stride) % stride; k < spec.frames; k += stride) {
                if (weight[k + d] == 0) continue;
                w[m] = (float) (weight[k + d] / loudest);
                ww += w[m] * w[m];
                int off = Math.max(-b0, Math.min(Spectrum.BINS - 1 - b1, shift[k + d]));
                base[m++] = k * Spectrum.BINS + off;
            }
            if (m * stride < spec.frames / 2) continue; // too little flight data to judge
            double late = (d - pad) * Spectrum.HOP, prior = sq(late / Math.max(0.25, cfg.timeError)) / 2;
            double norm = Math.sqrt(stride / ww) / OVERLAP;
            for (int b = b0; b <= b1; b += bStep) {
                float sum = 0;
                for (int i = 0; i < m; i++) sum += w[i] * spec.s[base[i] + b];
                double z = sum * norm, v = Math.signum(z) * z * z / 2 - prior;
                if (v > best) { best = v; bestShift = late; bestPitch = Spectrum.LOW * Math.exp(b * Spectrum.LOG_STEP); }
            }
        }
        if (best == -1e18) return null;
        return new Point(sc, e, n, new Match(sc.flight, ll[0], ll[1], elev, best, bestShift, bestPitch, nearest));
    }

    private static int bin(double f) { return (int) Math.round(Math.log(f / Spectrum.LOW) / Spectrum.LOG_STEP); }
    private static double sq(double v) { return v * v; }
}