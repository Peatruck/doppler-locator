package doppler;

import java.util.*;
import java.util.stream.IntStream;

/** Runs many simulated recordings through the matcher and reports how often it finds the listener. */
final class Experiment {
    record Outcome(double error, double lead, boolean rightFlight, boolean rightSide) {}

    static final List<Simulator.Setup> SETUPS = List.of(
        //                    name                          turn wander accel hills snr  terr sec decoys blocking
        new Simulator.Setup("Perfectly straight, flat land",   0, 0,    0,    0,   -17, 0.5, 60, 0, true),
        new Simulator.Setup("Small variations, flat land",     0, 0.10, 0.05, 0,   -17, 0.5, 60, 0, true),
        new Simulator.Setup("Small variations, hills",         0, 0.10, 0.05, 100, -17, 0.5, 60, 0, true),
        new Simulator.Setup("  same, blocking ignored",        0, 0.10, 0.05, 100, -17, 0.5, 60, 0, false),
        new Simulator.Setup("Gentle turn 0.3 deg/s, hills",  0.3, 0.10, 0.05, 100, -17, 0.5, 60, 0, true),
        new Simulator.Setup("Turn 1 deg/s, hills",             1, 0.10, 0.05, 100, -17, 0.5, 60, 0, true),
        new Simulator.Setup("  same, 5 other flights",         1, 0.10, 0.05, 100, -17, 0.5, 60, 5, true),
        new Simulator.Setup("  same, time error 2 s",          1, 0.10, 0.05, 100, -17, 2,   60, 0, true),
        new Simulator.Setup("  same, time error 5 s",          1, 0.10, 0.05, 100, -17, 5,   60, 0, true),
        new Simulator.Setup("  same, 8 dB fainter",            1, 0.10, 0.05, 100, -25, 0.5, 60, 0, true),
        new Simulator.Setup("  same, 30 s clip",               1, 0.10, 0.05, 100, -17, 0.5, 30, 0, true),
        new Simulator.Setup("  same, 120 s clip",              1, 0.10, 0.05, 100, -17, 0.5, 120, 0, true));

    static Outcome trial(Simulator.Setup s, long seed) {
        var t = Simulator.make(s, seed);
        var base = Matcher.Config.of(t.claimedStart(), s.timeError());
        var cfg = new Matcher.Config(base.clipStart(), base.timeError(), base.air(), base.minPitch(), base.maxPitch(),
            base.range(), base.grid(), s.blocking());
        var m = new Matcher(new Spectrum(t.audio()), t.terrain(), cfg).locate(t.reported(), 3);
        if (m.isEmpty()) return new Outcome(1e9, 0, false, false);
        var best = m.get(0);
        double[] d = new LocalFrame(t.lat(), t.lon()).toEnu(best.lat(), best.lon(), 0);
        boolean flight = best.flight().id.equals("TARGET");
        boolean side = flight && side(t.actual(), t.lat(), t.lon()) == side(t.actual(), best.lat(), best.lon());
        return new Outcome(Math.hypot(d[0], d[1]), m.size() > 1 ? best.score() - m.get(1).score() : 1e9, flight, side);
    }

    /** +1 or -1: which side of the flight path a point is on, at the path's nearest fix. */
    private static double side(FlightTrack f, double lat, double lon) {
        LocalFrame at = new LocalFrame(lat, lon);
        double best = 1e18, sign = 0;
        for (var x : f.fixes) {
            double[] p = at.toEnu(x.lat(), x.lon(), 0);
            double d = Math.hypot(p[0], p[1]);
            if (d < best) { best = d; sign = Math.signum(p[0] * x.vn() - p[1] * x.ve()); }
        }
        return sign;
    }

    static void run(int n) {
        if (n < 1) throw new IllegalArgumentException("trials must be at least 1");
        System.out.printf("%d trials per row. 'Clear lead' = best score beats the runner-up by 10 or more.%n%n", n);
        System.out.printf("%-32s %8s %8s %8s %7s %7s %7s | %6s %8s%n", "", "within", "within", "median", "right", "right", "sec per", "clear", "of those");
        System.out.printf("%-32s %8s %8s %8s %7s %7s %7s | %6s %8s%n", "Scenario", "100 m", "250 m", "error m", "flight", "side", "trial", "lead", "<250 m");
        for (var s : SETUPS) {
            long t0 = System.nanoTime();
            List<Outcome> r = new ArrayList<>();
            r.addAll(IntStream.range(0, n).parallel().mapToObj(i -> trial(s, 1000L * (i + 1))).toList());
            double[] e = r.stream().mapToDouble(Outcome::error).sorted().toArray();
            var clear = r.stream().filter(o -> o.lead >= 10).toList();
            System.out.printf(Locale.ROOT, "%-32s %7.0f%% %7.0f%% %8.0f %6.0f%% %6.0f%% %7.2f | %5.0f%% %8s%n", s.name(),
                pct(r, 100), pct(r, 250), (e[(n - 1) / 2] + e[n / 2]) / 2,
                100.0 * r.stream().filter(Outcome::rightFlight).count() / n,
                100.0 * r.stream().filter(Outcome::rightSide).count() / n, (System.nanoTime() - t0) / 1e9 / n,
                100.0 * clear.size() / n, clear.isEmpty() ? "-" : String.format("%.0f%%", pct(clear, 250)));
        }
    }

    private static double pct(List<Outcome> r, double within) {
        return 100.0 * r.stream().filter(o -> o.error <= within).count() / r.size();
    }
}