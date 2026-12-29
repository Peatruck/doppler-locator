package doppler;

import java.io.IOException;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** Runs the whole job on one video: what can be heard, when it was recorded, and where in the UK that points to. */
final class Finder {
    enum Verdict { STRONG, SEVERAL, NONE, NOT_SEARCHED }

    /** humMatches: best first; empty when there was no usable hum or no grid data. grid: what the best one matched, Hz. */
    record Result(Path file, Scan.Result scan, Spectrum spectrum, Hum.Track hum, double humFrom, List<Hum.Match> humMatches, float[] grid,
                  double from, double to, Verdict verdict, List<Locator.Place> places, List<double[]> cells,
                  List<Locator.Explained> explained, int flights, long points, List<String> notes) {}

    /** Above this misfit no flight really explains the sound. */
    static final double GOOD = 0.0070;
    /**
     * A strong match must fit this well and beat every other place by this much evidence. Chosen from simulated clips:
     * when the aircraft was missing from the data, the best wrong place led by up to 13, but then its misfit was 0.67 %.
     */
    static final double SURE = 0.0050, LEAD = 10;
    private static final double BLOCK = 4 * 3600;

    private final Path data;
    private final UkTerrain terrain;
    private final Doppler air;

    Finder(Path data, UkTerrain terrain, Doppler air) {
        this.data = data;
        this.terrain = terrain;
        this.air = air;
    }

    /** from and to bound when the recording started; both NaN when nothing is known. */
    Result run(Path file, double from, double to) throws IOException {
        List<String> notes = new ArrayList<>();
        float[] x = Media.read(file);
        if (x.length < 25 * Audio.RATE) throw new IOException("The sound lasts only " + x.length / Audio.RATE + " s; at least 25 s is needed");
        Scan.Result scan = Scan.run(x);

        // Hum is only continuous between cuts, so measure the longest unbroken stretch.
        double a = 0, b = scan.seconds(), last = 0, longest = 0;
        List<Double> ends = new ArrayList<>(scan.cuts());
        ends.add(scan.seconds());
        for (double e : ends) {
            if (e - last > longest) { longest = e - last; a = last; b = e; }
            last = e;
        }
        Hum.Track hum = Hum.measure(Arrays.copyOfRange(x, (int) (a * Audio.RATE), (int) (b * Audio.RATE)));
        List<Hum.Match> matches = new ArrayList<>();
        float[] grid = null;
        if (hum.audible()) {
            for (Path f : gridFiles(from, to)) {
                YearMonth m = month(f);
                long g0 = start(m), g1 = start(m.plusMonths(1));
                if (!Double.isNaN(from)) { g0 = Math.max(g0, (long) from - 60); g1 = Math.min(g1, (long) (to + scan.seconds()) + 60); }
                if (g1 - g0 < hum.hz().length + 60) continue;
                var g = Hum.Grid.read(List.of(f), g0, g1);
                var found = Hum.match(hum, g, 5);
                if (found.isEmpty()) continue;
                if (matches.stream().allMatch(q -> found.get(0).rms() < q.rms())) {
                    int i = (int) (found.get(0).start() - g.start());
                    grid = Arrays.copyOfRange(g.smoothed(), i, i + hum.hz().length);
                }
                matches.addAll(found);
            }
            matches.sort(Comparator.comparingDouble(Hum.Match::rms));
            if (matches.size() > 1) { // the runner-up may lie in another month
                var q = matches.get(0);
                matches.set(0, new Hum.Match(q.start(), q.rms(), Math.min(q.nextRms(), matches.get(1).rms()), q.offset(), q.variation()));
            }
        }
        boolean timed = !matches.isEmpty() && matches.get(0).clear();
        if (timed) {
            double s = matches.get(0).start() - a;
            to = s + 15;
            from = s - 15 - (a > 0 ? Locator.GAP : 0);
        } else if (hum.audible()) notes.add(matches.isEmpty() ? "Mains hum was heard, but there is no grid data for that time in " + data.resolve("neso") + "."
            : "Mains hum was heard, but no time in the grid data clearly fits it.");

        Verdict verdict = Verdict.NOT_SEARCHED;
        List<Locator.Place> places = new ArrayList<>();
        List<double[]> cells = List.of();
        List<Locator.Explained> explained = List.of();
        int flights = 0;
        long points = 0;
        if (scan.passes() == 0) notes.add("No aircraft was heard going by, so there is nothing to place the recording with.");
        else {
            if (scan.passes() == 1 && !timed && (Double.isNaN(from) || to - from > 900))
                notes.add("Only one aircraft pass was heard and the time is not known closely, so several places will probably fit.");
            double top = Double.NEGATIVE_INFINITY;
            boolean any = false;
            for (Path f : flightFiles(from, to)) {
                double day = day(f), lo = Double.isNaN(from) ? day : Math.max(from, day), hi = Double.isNaN(from) ? day + 86400 : Math.min(to, day + 86400);
                FlightStore store = FlightStore.read(f);
                for (double s = lo; s < hi; s += BLOCK) {
                    double e = Math.min(hi, s + BLOCK);
                    var q = store.query(FlightStore.UK, s - 600, e + scan.seconds() + Locator.GAP + 600);
                    if (q.isEmpty()) continue;
                    any = true;
                    Locator l = new Locator(scan.tones(), q, terrain, air, s, e);
                    var r = l.solve(150);
                    flights = Math.max(flights, r.flights());
                    points += r.pointsTried();
                    places.addAll(r.places());
                    if (!r.places().isEmpty() && r.places().get(0).evidence() > top) {
                        top = r.places().get(0).evidence();
                        cells = r.cells();
                        explained = l.explain(r.places().get(0));
                    }
                }
            }
            if (!any) notes.add("There is no flight data for that time in " + data + ". Add a day with the import command.");
            else {
                places = weigh(places);
                verdict = judge(places);
            }
        }
        return new Result(file, scan, new Spectrum(x), hum, a, matches, grid, from, to, verdict, places, cells, explained, flights, points, notes);
    }

    /** Shares out the weight again across places found in separate blocks of time. */
    static List<Locator.Place> weigh(List<Locator.Place> in) {
        double top = in.stream().mapToDouble(Locator.Place::evidence).max().orElse(0);
        double total = in.stream().mapToDouble(p -> Math.exp(p.evidence() - top)).sum();
        return in.stream().map(p -> new Locator.Place(p.lat(), p.lon(), p.start(), p.misfit(), Math.exp(p.evidence() - top) / total, p.evidence(), p.heard(), p.silent()))
            .sorted(Comparator.comparingDouble(p -> -p.evidence())).toList();
    }

    static Verdict judge(List<Locator.Place> places) {
        if (places.isEmpty() || places.get(0).misfit() > GOOD) return Verdict.NONE;
        return places.get(0).misfit() <= SURE && lead(places) >= LEAD ? Verdict.STRONG : Verdict.SEVERAL;
    }

    /** How far the best place is ahead of the next, counting its neighbours as the same answer. */
    static double lead(List<Locator.Place> places) {
        var best = places.get(0);
        return best.evidence() - places.stream().filter(p -> Locator.metres(p.lat(), p.lon(), best.lat(), best.lon()) > 1500)
            .mapToDouble(Locator.Place::evidence).max().orElse(Double.NEGATIVE_INFINITY);
    }

    private List<Path> flightFiles(double from, double to) throws IOException {
        try (var s = Files.list(data)) {
            return s.filter(p -> p.getFileName().toString().matches("uk-\\d{4}-\\d\\d-\\d\\d[.]flights"))
                .filter(p -> Double.isNaN(from) || day(p) < to && day(p) + 86400 > from).sorted().toList();
        }
    }

    private List<Path> gridFiles(double from, double to) throws IOException {
        Path dir = data.resolve("neso");
        if (!Files.isDirectory(dir)) return List.of();
        try (var s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().matches("fnew-\\d{4}-\\d+[.]csv"))
                .filter(p -> Double.isNaN(from) || start(month(p)) < to && start(month(p).plusMonths(1)) > from).sorted().toList();
        }
    }

    private static double day(Path p) { return LocalDate.parse(p.getFileName().toString().substring(3, 13)).toEpochDay() * 86400.0; }

    private static YearMonth month(Path p) {
        String[] q = p.getFileName().toString().replace(".csv", "").split("-");
        return YearMonth.of(Integer.parseInt(q[1]), Integer.parseInt(q[2]));
    }

    private static long start(YearMonth m) { return m.atDay(1).toEpochDay() * 86400; }
}
