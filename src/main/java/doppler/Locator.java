package doppler;

import java.util.*;
import java.util.stream.*;

/**
 * Finds where in the UK a recording was made from the aircraft tones in it. Points are laid either side of every
 * low flight at the distance the pitch curve implies, and kept if the flight would have produced that curve there.
 * Tones from two or more aircraft must then agree on one place, with the right gap between them.
 */
final class Locator {
    /** start: unix s of the first sample. misfit: over all tones, as a fraction. weight: share of the evidence, whose logarithm is evidence. */
    record Place(double lat, double lon, double start, double misfit, double weight, double evidence, List<Heard> heard, int silent) {}

    /** What the chosen flight should have sounded like (Hz, once per second of the tone) and its track (lat, lon). */
    record Explained(int tone, String flight, double[] hz, List<double[]> track) {}

    /** flight: "hex/type", or null when no flight explains the tone. start: when the tone's stretch puts second zero. */
    record Heard(int tone, String flight, double misfit, double pitch, double start) {}

    /** cells: {lat, lon, misfit} on a square grid around the best place. */
    record Answer(List<Place> places, List<double[]> cells, double cellMetres, int flights, long pointsTried) {}

    private static final double CORE = 600, MARGIN = 420, CEILING = 5000, EAR = 1.5;
    private static final double[] RANGES = {250, 350, 500, 700, 1000, 1400, 2000, 2800, 4000, 5600, 8000};
    /** The most time, in seconds, that a cut may have removed. */
    static final double GAP = 1800;
    /** Misfit given to a tone that no known flight explains. */
    private static final double UNEXPLAINED = 0.013;
    /** Typical misfit at the true place in real recordings, and how many seconds share one independent error. */
    private static final double SIGMA = 0.004, MEMORY = 8;
    private static final java.util.regex.Pattern JET = java.util.regex.Pattern.compile(
        "A3..|A2[0-9]N|B7..|B3.M|BCS.|E1[3479].|E2[89].|E[57]5.|CRJ.|C25.|C5[0-9].|C6[58].|C7[05].|GL..|GA[567].|F2TH|F9..|FA..|LJ..|H25.|HDJT|EA50|CL[36].|MD..|B46.|RJ..|EUFI|F35|HAWK|K35.|C17");

    /** Ten minutes of one flight, with its own flat frame so that directions stay accurate. */
    private record Leg(FlightTrack flight, LocalFrame frame, FlightTrack.Path3 path, double from, double to,
                       double e0, double n0, double e1, double n1) {}

    /** clock: unix s of the recording's second zero that this point implies. */
    private record Point(Leg leg, int tone, double e, double n, double lat, double lon, double clock, double misfit) {}

    private final List<Scan.Tone> tones;
    private final Terrain terrain;
    private final Doppler air;
    private final double from, to;
    private final List<Leg> legs = new ArrayList<>();
    private final java.util.concurrent.atomic.LongAdder tried = new java.util.concurrent.atomic.LongAdder();

    /** The recording's start is searched between from and to. */
    Locator(List<Scan.Tone> tones, List<FlightTrack> flights, Terrain terrain, Doppler air, double from, double to) {
        this.tones = tones;
        this.terrain = terrain;
        this.air = air;
        this.from = from;
        this.to = to;
        double end = to + GAP + tones.stream().mapToDouble(Scan.Tone::end).max().orElse(0) + 60;
        legs.addAll(flights.parallelStream().filter(f -> !JET.matcher(f.id.substring(f.id.indexOf('/') + 1)).matches())
            .flatMap(f -> split(f, from - 60, end).stream()).toList());
    }

    private static List<Leg> split(FlightTrack f, double from, double to) {
        List<Leg> out = new ArrayList<>();
        double first = Math.max(from, f.fixes.get(0).time()), last = Math.min(to, f.fixes.get(f.fixes.size() - 1).time());
        for (double t = first; t < last; t += CORE) {
            double a = t - MARGIN, b = t + CORE + MARGIN, core = t;
            var in = f.fixes.stream().filter(x -> x.time() >= a && x.time() <= b).toList();
            var main = in.stream().filter(x -> x.time() >= core && x.time() <= core + CORE && x.alt() < CEILING).toList();
            if (in.size() < 2 || main.isEmpty()) continue;
            var c = main.get(main.size() / 2);
            LocalFrame frame = new LocalFrame(c.lat(), c.lon());
            double[] box = {1e9, 1e9, -1e9, -1e9};
            for (var x : main) {
                double[] p = frame.toEnu(x.lat(), x.lon(), 0);
                box[0] = Math.min(box[0], p[0]); box[1] = Math.min(box[1], p[1]);
                box[2] = Math.max(box[2], p[0]); box[3] = Math.max(box[3], p[1]);
            }
            out.add(new Leg(f, frame, new FlightTrack.Path3(new FlightTrack(f.id, in), frame), t, Math.min(last, t + CORE),
                box[0], box[1], box[2], box[3]));
        }
        return out;
    }

    Answer solve(int count) {
        if (tones.isEmpty() || legs.isEmpty()) return new Answer(List.of(), List.of(), 0, flightCount(), 0);
        List<List<Point>> dense = new ArrayList<>();
        // Each tone has its own shortlist, or short tones, which many flights fit by chance, would crowd out long ones.
        List<double[]> starts = new ArrayList<>();
        for (int i = 0; i < tones.size(); i++) {
            int tone = i;
            List<Point> all = legs.parallelStream().flatMap(l -> points(l, tone).stream()).toList();
            dense.add(all);
            thin(all, 250).parallelStream().map(this::polish).filter(Objects::nonNull)
                .sorted(Comparator.comparingDouble(Point::misfit)).limit(250)
                .forEachOrdered(p -> starts.add(new double[] {p.lat, p.lon, p.clock, tone}));
        }
        for (int i = 0; i < tones.size(); i++)
            for (int j = i + 1; j < tones.size(); j++) starts.addAll(join(dense.get(i), dense.get(j)));
        List<Trial> trials = starts.parallelStream().map(s -> improve(s[0], s[1], s[2], (int) s[3])).filter(Objects::nonNull)
            .sorted(Comparator.comparingDouble(Trial::cost)).toList();
        List<Trial> kept = new ArrayList<>();
        for (Trial t : trials) {
            if (kept.stream().noneMatch(k -> metres(k.lat, k.lon, t.lat, t.lon) < 400)) kept.add(t);
            if (kept.size() == count) break;
        }
        if (kept.isEmpty()) return new Answer(List.of(), List.of(), 0, flightCount(), tried.sum());
        double[] ll = kept.stream().mapToDouble(this::evidence).toArray();
        double top = Arrays.stream(ll).max().orElse(0), total = Arrays.stream(ll).map(v -> Math.exp(v - top)).sum();
        List<Place> places = new ArrayList<>();
        for (int i = 0; i < kept.size(); i++) {
            Trial t = kept.get(i);
            places.add(new Place(t.lat, t.lon, t.clock, Math.sqrt(t.cost / seconds()), Math.exp(ll[i] - top) / total, ll[i], t.heard, silent(t)));
        }
        places.sort(Comparator.comparingDouble(p -> -p.weight));
        int top1 = IntStream.range(0, ll.length).boxed().max(Comparator.comparingDouble(i -> ll[i])).orElse(0);
        return new Answer(places, around(kept.get(top1)), 250, flightCount(), tried.sum());
    }

    private int flightCount() { return (int) legs.stream().map(l -> l.flight.id).distinct().count(); }

    private double seconds() { return tones.stream().mapToInt(t -> t.curve().length).sum(); }

    private double evidence(Trial t) {
        return -t.cost / (2 * SIGMA * SIGMA * MEMORY) - Math.min(4, silent(t));
    }

    /** Points either side of one leg where the listener's distance fits how fast the pitch fell. */
    private List<Point> points(Leg leg, int tone) {
        Scan.Tone t = tones.get(tone);
        List<Point> out = new ArrayList<>();
        double[] s = new double[7], a = new double[7], b = new double[7];
        var passes = t.passes().stream().sorted(Comparator.comparingDouble(p -> -p.slope())).limit(2).toList();
        for (Scan.Pass pass : passes) {
            int mid = (int) (pass.time() - t.start()), k0 = Math.max(0, mid - 24), k1 = Math.min(t.curve().length - 1, mid + 24);
            double[] window = IntStream.rangeClosed(0, (k1 - k0) / 4).mapToDouble(i -> t.curve()[k0 + 4 * i]).toArray();
            double[] pred = new double[window.length + 4];
            for (double te = leg.from; te < leg.to; ) {
                if (!leg.path.at(te, s)) { te += 5; continue; }
                double v = Math.hypot(s[3], s[4]), now = te;
                te += 200 / Math.max(20, v);
                if (v < 15 || v > 190 || !leg.path.at(now - 2, a) || !leg.path.at(now + 2, b)) continue;
                double[] under = leg.frame.toLatLon(s[0], s[1]);
                double ground = terrain.elevation(under[0], under[1]);
                if (Double.isNaN(ground)) continue;
                double h = s[2] - leg.frame.toEnu(under[0], under[1], ground)[2];
                if (h > CEILING) continue;
                for (int side = -1; side <= 1; side += 2) {
                    double nx = side * s[4] / v, ny = -side * s[3] / v;
                    double pull = ((b[3] - a[3]) * nx + (b[4] - a[4]) * ny) / 4;
                    for (double r : RANGES) {
                        if (r < h) continue;
                        double slope = (v * v / r - pull * Math.sqrt(1 - h * h / (r * r))) / air.soundSpeed();
                        if (slope < 0.5 * pass.slope() || slope > 2 * pass.slope()) continue;
                        double d = Math.sqrt(r * r - Math.max(0, h) * Math.max(0, h)), e = s[0] + nx * d, n = s[1] + ny * d;
                        double clock = now + r / air.soundSpeed() - pass.time();
                        if (clock < from - 10 || clock > latest(tone) + 10) continue;
                        double[] ll = leg.frame.toLatLon(e, n);
                        double z = terrain.elevation(ll[0], ll[1]);
                        if (Double.isNaN(z)) continue;
                        tried.increment();
                        double[] at = leg.frame.toEnu(ll[0], ll[1], z + EAR);
                        double[] q = new double[7];
                        for (int i = 0; i < pred.length; i++)
                            pred[i] = Math.log(air.ratio(leg.path, at[0], at[1], at[2], clock + t.start() + k0 + 4 * (i - 2), q));
                        double best = 1, shift = 0;
                        for (int i = 0; i <= 4; i++) {
                            double[] c = CurveSearch.compare(window, pred, i, 1);
                            if (c != null && c[0] < best) { best = c[0]; shift = 4 * (i - 2); }
                        }
                        if (best > 0.016) continue;
                        // Rank on the whole tone: the steepest part is the loudest and the least reliably traced.
                        int step = Math.max(2, Math.min(8, t.curve().length / 12));
                        double[] whole = fit(leg, t, ll[0], ll[1], clock + shift, step, step);
                        if (whole != null && whole[0] < 0.017) out.add(new Point(leg, tone, e, n, ll[0], ll[1], whole[1], whole[0]));
                    }
                }
            }
        }
        return out;
    }

    /** The best point per flight, minute and side of the country's 2 km squares, so that one flight cannot fill the list. */
    private static List<Point> thin(List<Point> all, int count) {
        Map<String, Point> best = new HashMap<>();
        for (Point p : all)
            best.merge(p.leg.flight.id + "/" + (long) (p.clock / 60) + "/" + Math.round(p.lat * 55) + "/" + Math.round(p.lon * 33), p,
                (x, y) -> x.misfit <= y.misfit ? x : y);
        return best.values().stream().sorted(Comparator.comparingDouble(Point::misfit)).limit(12L * count).toList();
    }

    private double[] predict(Leg leg, Scan.Tone t, double lat, double lon, double clock, int count, int step) {
        double z = terrain.elevation(lat, lon);
        if (Double.isNaN(z)) return null;
        double[] at = leg.frame.toEnu(lat, lon, z + EAR), s = new double[7], pred = new double[count];
        for (int i = 0; i < count; i++) pred[i] = Math.log(air.ratio(leg.path, at[0], at[1], at[2], clock + t.start() + i * step, s));
        return pred;
    }

    /** {misfit, clock, ln pitch} of the best start within reach seconds of clock, or null. */
    private double[] fit(Leg leg, Scan.Tone t, double lat, double lon, double clock, int reach, int step) {
        int m = (t.curve().length + step - 1) / step, extra = 2 * reach / step;
        double[] curve = step == 1 ? t.curve() : IntStream.range(0, m).mapToDouble(i -> t.curve()[i * step]).toArray();
        double[] pred = predict(leg, t, lat, lon, clock - reach, m + extra, step), best = null;
        if (pred == null) return null;
        for (int d = 0; d <= extra; d++) {
            double[] c = CurveSearch.compare(curve, pred, d, 1);
            if (c != null && (best == null || c[0] < best[0])) best = new double[] {c[0], clock - reach + d * step, c[1]};
        }
        return best;
    }

    private Point polish(Point p) {
        Scan.Tone t = tones.get(p.tone);
        double[] f = fit(p.leg, t, p.lat, p.lon, p.clock, 12, 4);
        if (f == null || f[0] > 0.017) return null;
        Point best = new Point(p.leg, p.tone, p.e, p.n, p.lat, p.lon, f[1], f[0]);
        for (double step = 400; step >= 50; step /= 2)
            for (int round = 0; round < 6; round++) {
                Point was = best;
                for (int i = 0; i < 9; i++) {
                    if (i == 4) continue;
                    double e = was.e + (i % 3 - 1) * step, n = was.n + (i / 3 - 1) * step;
                    double[] ll = p.leg.frame.toLatLon(e, n), g = fit(p.leg, t, ll[0], ll[1], was.clock, 8, 4);
                    if (g != null && g[0] < best.misfit) best = new Point(p.leg, p.tone, e, n, ll[0], ll[1], g[1], g[0]);
                }
                if (best == was) break;
            }
        return best.clock < from - 5 || best.clock > latest(p.tone) + 5 ? null : best;
    }

    private double latest(int tone) { return tones.get(tone).stretch() == tones.get(0).stretch() ? to : to + GAP; }

    /** Places where both tones fit at once. A cut can only remove time, so a later stretch may start later than it seems. */
    private List<double[]> join(List<Point> first, List<Point> second) {
        if (first.isEmpty() || second.isEmpty()) return List.of();
        boolean cut = tones.get(first.get(0).tone).stretch() != tones.get(second.get(0).tone).stretch();
        Map<Long, List<Point>> cells = new HashMap<>();
        for (Point p : second) cells.computeIfAbsent(cell(p.lat, p.lon, 0, 0), k -> new ArrayList<>()).add(p);
        record Pair(Point a, double sum) {}
        Map<String, Pair> best = new java.util.concurrent.ConcurrentHashMap<>();
        first.parallelStream().forEach(a -> {
            for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++)
                for (Point b : cells.getOrDefault(cell(a.lat, a.lon, i, j), List.of())) {
                    double late = b.clock - a.clock;
                    if (late < -8 || late > (cut ? GAP : 8)) continue;
                    // Along a straight track every point fits equally well, so agreement on place and clock decides.
                    double gap = cut ? 0 : late / 1000, apart = metres(a.lat, a.lon, b.lat, b.lon) / 100_000;
                    double sum = a.misfit * a.misfit + b.misfit * b.misfit + gap * gap + apart * apart;
                    best.merge(a.leg.flight.id + b.leg.flight.id + (long) (a.clock / 60), new Pair(a, sum), (x, y) -> x.sum <= y.sum ? x : y);
                }
        });
        return best.values().stream().sorted(Comparator.comparingDouble(Pair::sum)).limit(300)
            .map(p -> new double[] {p.a.lat, p.a.lon, p.a.clock, p.a.tone}).toList();
    }

    private static long cell(double lat, double lon, int i, int j) {
        return (long) (Math.floor(lat * 222) + i) << 32 | (long) (Math.floor(lon * 134) + j) & 0xffffffffL;
    }

    /** clock: of the first stretch heard. base: of the anchor, the tone that everything else is timed from. */
    private record Trial(double lat, double lon, double clock, double cost, List<Heard> heard, int anchor, double base) {}

    private List<Leg> near(double lat, double lon, double a, double b) {
        return legs.stream().filter(l -> {
            if (l.to < a || l.from > b) return false;
            double[] p = l.frame.toEnu(lat, lon, 0);
            return p[0] > l.e0 - 9000 && p[0] < l.e1 + 9000 && p[1] > l.n0 - 9000 && p[1] < l.n1 + 9000;
        }).toList();
    }

    /** How well one place explains every tone, given when the anchor tone's stretch began. */
    private Trial judge(double lat, double lon, double base, int anchor, int reach, Map<Integer, double[]> hints, List<List<Leg>> close) {
        Heard[] heard = new Heard[tones.size()];
        double cost = 0, at = base;
        boolean found = false;
        int home = tones.get(anchor).stretch();
        // Outwards from the anchor's stretch. Within a stretch the longest tone, the surest guide, sets the clock.
        Comparator<Integer> order = Comparator.<Integer>comparingInt(i -> tones.get(i).stretch() < home ? 1 : 0)
            .thenComparingInt(i -> Math.abs(tones.get(i).stretch() - home))
            .thenComparingInt(i -> i == anchor ? 0 : 1).thenComparingInt(i -> -tones.get(i).curve().length);
        int stretch = home;
        double last = base;
        for (int i : IntStream.range(0, heard.length).boxed().sorted(order).toList()) {
            Scan.Tone t = tones.get(i);
            int way = t.stretch() < home ? -1 : 1;
            if (way < 0 && stretch >= home) { stretch = home; last = at; }
            // Within a stretch the clock is fixed. A cut can only have removed time.
            boolean free = t.stretch() != stretch;
            double[] best = null, hint = hints.get(i);
            Leg who = null;
            for (Leg l : close.get(i)) {
                double[] f = hint != null ? fit(l, t, lat, lon, hint[0], 6, 2)
                    : free ? sweep(l, t, lat, lon, way > 0 ? last - 4 : last - GAP, way > 0 ? last + GAP : last + 4)
                    : fit(l, t, lat, lon, last, found ? 2 : reach, 2);
                if (f == null || free && way * (f[1] - last) < -5 || !free && found && Math.abs(f[1] - last) > 3) continue;
                if (best == null || f[0] < best[0]) { best = f; who = l; }
            }
            if (best != null && best[0] < UNEXPLAINED) {
                heard[i] = new Heard(i, who.flight.id, best[0], Math.exp(best[2]), best[1]);
                cost += best[0] * best[0] * t.curve().length;
                if (free || !found) last = best[1];
                stretch = t.stretch();
                found = true;
                if (stretch == home) at = last;
            } else {
                heard[i] = new Heard(i, null, UNEXPLAINED, 0, last);
                cost += UNEXPLAINED * UNEXPLAINED * t.curve().length;
            }
        }        double first = Arrays.stream(heard).filter(h -> h.flight != null).mapToDouble(Heard::start).findFirst().orElse(at);
        return new Trial(lat, lon, first, cost, List.of(heard), anchor, at);
    }

    /** Looks for the tone with its stretch beginning at any time from a to b. */
    private double[] sweep(Leg l, Scan.Tone t, double lat, double lon, double a, double b) {
        a = Math.max(a, l.from - t.end());
        b = Math.min(b, l.to - t.start());
        if (b <= a) return null;
        double[] f = fit(l, t, lat, lon, (a + b) / 2, (int) Math.ceil((b - a) / 2 / 4) * 4, 4);
        return f == null ? null : fit(l, t, lat, lon, f[1], 4, 2);
    }

    private Trial improve(double lat, double lon, double clock, int anchor) {
        List<List<Leg>> close = new ArrayList<>();
        int here = tones.get(anchor).stretch();
        for (Scan.Tone t : tones)
            close.add(near(lat, lon, clock + t.start() - 30 - (t.stretch() < here ? GAP : 0), clock + t.end() + 30 + (t.stretch() > here ? GAP : 0)));
        Trial best = judge(lat, lon, clock, anchor, 10, Map.of(), close);
        // Refine only against the flights already chosen.
        List<List<Leg>> chosen = new ArrayList<>();
        for (Heard h : best.heard) chosen.add(h.flight == null ? List.of() : close.get(h.tone).stream().filter(l -> l.flight.id.equals(h.flight)).toList());
        if (chosen.stream().allMatch(List::isEmpty)) return null;
        LocalFrame f = new LocalFrame(lat, lon);
        double e = 0, n = 0;
        for (double step = 400; step >= 25; step /= 2)
            for (int round = 0; round < 5; round++) {
                Trial was = best;
                double e0 = e, n0 = n;
                Map<Integer, double[]> hints = hints(was);
                for (int i = 0; i < 9; i++) {
                    if (i == 4) continue;
                    double x = e0 + (i % 3 - 1) * step, y = n0 + (i / 3 - 1) * step;
                    double[] ll = f.toLatLon(x, y);
                    Trial t = judge(ll[0], ll[1], was.base, anchor, 6, hints, chosen);
                    if (t.cost < best.cost - 1e-9) { best = t; e = x; n = y; }
                }
                if (best == was) break;
            }
        return best.clock < from - 5 || best.clock > to + 5 ? null : best;
    }

    private static Map<Integer, double[]> hints(Trial t) {
        Map<Integer, double[]> out = new HashMap<>();
        for (Heard h : t.heard) if (h.flight != null) out.put(h.tone, new double[] {h.start});
        return out;
    }

    /** Low aircraft that should have been heard nearby while the recording ran, but match no tone. */
    private int silent(Trial t) {
        double end = t.heard.get(t.heard.size() - 1).start + tones.get(tones.size() - 1).end();
        Set<String> known = t.heard.stream().map(Heard::flight).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<String> missed = new HashSet<>();
        double z = terrain.elevation(t.lat, t.lon);
        double[] s = new double[7];
        for (Leg l : near(t.lat, t.lon, t.clock, end)) {
            if (known.contains(l.flight.id) || missed.contains(l.flight.id)) continue;
            double[] at = l.frame.toEnu(t.lat, t.lon, z);
            for (double q = Math.max(l.from, t.clock + 10); q < Math.min(l.to, end - 10); q += 4)
                if (l.path.at(q, s) && Math.sqrt(sq(s[0] - at[0]) + sq(s[1] - at[1]) + sq(s[2] - at[2])) < 1500) { missed.add(l.flight.id); break; }
        }
        return missed.size();
    }

    /** Misfit on a grid around the best place, for the close-up map. */
    private List<double[]> around(Trial p) {
        LocalFrame f = new LocalFrame(p.lat, p.lon);
        Map<Integer, double[]> hints = hints(p);
        List<List<Leg>> chosen = new ArrayList<>();
        for (Heard h : p.heard) {
            chosen.add(h.flight == null ? List.of() : near(p.lat, p.lon, h.start + tones.get(h.tone).start(), h.start + tones.get(h.tone).end())
                .stream().filter(l -> l.flight.id.equals(h.flight)).toList());
        }
        int n = 20;
        return IntStream.range(0, (2 * n + 1) * (2 * n + 1)).parallel().mapToObj(i -> {
            double[] ll = f.toLatLon((i % (2 * n + 1) - n) * 250.0, (i / (2 * n + 1) - n) * 250.0);
            return new double[] {ll[0], ll[1], Math.sqrt(judge(ll[0], ll[1], p.base, p.anchor, 6, hints, chosen).cost / seconds())};
        }).toList();
    }

    List<Explained> explain(Place p) {
        List<Explained> out = new ArrayList<>();
        for (Heard h : p.heard) {
            if (h.flight == null) continue;
            Scan.Tone t = tones.get(h.tone);
            double[] best = null;
            Leg who = null;
            for (Leg l : near(p.lat, p.lon, h.start + t.start(), h.start + t.end())) {
                double[] f = l.flight.id.equals(h.flight) ? fit(l, t, p.lat, p.lon, h.start, 2, 1) : null;
                if (f != null && (best == null || f[0] < best[0])) { best = f; who = l; }
            }
            if (best == null) continue;
            double[] hz = predict(who, t, p.lat, p.lon, best[1], t.curve().length, 1), s = new double[7];
            for (int i = 0; i < hz.length; i++) hz[i] = Math.exp(hz[i] + best[2]);
            List<double[]> track = new ArrayList<>();
            for (double q = h.start + t.start() - 20; q < h.start + t.end(); q += 3) if (who.path.at(q, s)) track.add(who.frame.toLatLon(s[0], s[1]));
            out.add(new Explained(h.tone, h.flight, hz, track));
        }
        return out;
    }

    static double metres(double lat, double lon, double lat2, double lon2) {
        return Math.hypot((lat - lat2) * 111_250, (lon - lon2) * 111_320 * Math.cos(Math.toRadians((lat + lat2) / 2)));
    }

    private static double sq(double v) { return v * v; }
}