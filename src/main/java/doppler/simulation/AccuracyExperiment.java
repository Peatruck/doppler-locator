package doppler.simulation;

import doppler.audio.Spectrogram;
import doppler.flight.AircraftFix;
import doppler.flight.FlightTrack;
import doppler.geo.EnuPoint;
import doppler.geo.GeoPoint;
import doppler.geo.LocalFrame;
import doppler.search.SpectrumMatcher;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

/** Runs many simulated recordings through the matcher and reports how often it finds the listener. */
public final class AccuracyExperiment {
    public static final int DEFAULT_TRIALS = 40;

    /** Errors, in metres, that count as a close and as a fair answer. */
    private static final double CLOSE_ERROR = 100;
    private static final double FAIR_ERROR = 250;
    /** Lead in score over the runner-up that makes an answer clear. */
    private static final double CLEAR_LEAD = 10;
    private static final int MATCHES_WANTED = 3;
    /** Stands for the error, or the lead, when there is no answer or no runner-up. */
    private static final double UNLIMITED = 1e9;
    /** Trials use seeds that are this far apart, since each trial also uses the seeds just after its own. */
    private static final long SEED_SPACING = 1000;

    private static final String HEADER_FORMAT = "%-32s %8s %8s %8s %7s %7s %7s | %6s %8s%n";
    private static final String ROW_FORMAT = "%-32s %7.0f%% %7.0f%% %8.0f %6.0f%% %6.0f%% %7.2f | %5.0f%% %8s%n";

    private static final List<Scenario> SCENARIOS = scenarios();

    private static List<Scenario> scenarios() {
        Scenario straight = Scenario.STRAIGHT_AND_FLAT;
        Scenario varied = straight.withWander(0.10, 0.05);
        Scenario variedOverHills = varied.withRelief(100);
        Scenario turning = variedOverHills.withTurnRate(1);
        return List.of(
            straight,
            varied.named("Small variations, flat land"),
            variedOverHills.named("Small variations, hills"),
            variedOverHills.withoutMatcherBlocking().named("  same, blocking ignored"),
            variedOverHills.withTurnRate(0.3).named("Gentle turn 0.3 deg/s, hills"),
            turning.named("Turn 1 deg/s, hills"),
            turning.withOtherFlights(5).named("  same, 5 other flights"),
            turning.withTimeError(2).named("  same, time error 2 s"),
            turning.withTimeError(5).named("  same, time error 5 s"),
            turning.withSignalToNoiseDb(-25).named("  same, 8 dB fainter"),
            turning.withSeconds(30).named("  same, 30 s clip"),
            turning.withSeconds(120).named("  same, 120 s clip"));
    }

    /**
     * How one trial went.
     *
     * @param error distance in metres from the listener to the best match
     * @param lead  how far its score beat the runner-up's
     */
    private record Outcome(double error, double lead, boolean isRightFlight, boolean isRightSide) {}

    private AccuracyExperiment() {}

    public static void run(int trials) {
        if (trials < 1) {
            throw new IllegalArgumentException("trials must be at least 1");
        }
        System.out.printf("%d trials per row. 'Clear lead' = best score beats the runner-up by 10 or more.%n%n",
            trials);
        System.out.printf(HEADER_FORMAT, "", "within", "within", "median", "right", "right", "sec per", "clear",
            "of those");
        System.out.printf(HEADER_FORMAT, "Scenario", "100 m", "250 m", "error m", "flight", "side", "trial", "lead",
            "<250 m");
        for (Scenario scenario : SCENARIOS) {
            long startNanos = System.nanoTime();
            List<Outcome> outcomes = IntStream.rangeClosed(1, trials).parallel()
                .mapToObj(trial -> runTrial(scenario, SEED_SPACING * trial)).toList();
            printRow(scenario, outcomes, (System.nanoTime() - startNanos) / 1e9 / trials);
        }
    }

    private static Outcome runTrial(Scenario scenario, long seed) {
        SimulatedRecording recording = Simulator.create(scenario, seed);
        var config = SpectrumMatcher.Config.withDefaults(recording.claimedStart(), scenario.timeError())
            .withBlocking(scenario.matcherUsesBlocking());
        List<SpectrumMatcher.Match> matches =
            new SpectrumMatcher(new Spectrogram(recording.samples()), recording.terrain(), config)
                .locate(recording.reportedFlights(), MATCHES_WANTED);
        if (matches.isEmpty()) {
            return new Outcome(UNLIMITED, 0, false, false);
        }
        SpectrumMatcher.Match best = matches.get(0);
        GeoPoint listener = recording.listener();
        boolean isRightFlight = best.flight().id().equals(Simulator.HEARD_FLIGHT);
        boolean isRightSide = isRightFlight
            && sideOf(recording.actualFlight(), listener) == sideOf(recording.actualFlight(), best.place());
        return new Outcome(
            new LocalFrame(listener).toEnu(best.place(), 0).horizontalDistance(),
            matches.size() > 1 ? best.score() - matches.get(1).score() : UNLIMITED,
            isRightFlight, isRightSide);
    }

    /** +1 or -1: which side of the flight path a point is on, at the path's nearest fix. */
    private static double sideOf(FlightTrack flight, GeoPoint point) {
        LocalFrame frame = new LocalFrame(point);
        double nearest = Double.POSITIVE_INFINITY;
        double side = 0;
        for (AircraftFix fix : flight.fixes()) {
            EnuPoint aircraft = frame.toEnu(fix.latitude(), fix.longitude(), 0);
            double distance = aircraft.horizontalDistance();
            if (distance < nearest) {
                nearest = distance;
                side = Math.signum(aircraft.east() * fix.velocityNorth() - aircraft.north() * fix.velocityEast());
            }
        }
        return side;
    }

    private static void printRow(Scenario scenario, List<Outcome> outcomes, double secondsPerTrial) {
        List<Outcome> clear = outcomes.stream().filter(outcome -> outcome.lead >= CLEAR_LEAD).toList();
        int trials = outcomes.size();
        System.out.printf(Locale.ROOT, ROW_FORMAT, scenario.name(),
            percentWithin(outcomes, CLOSE_ERROR), percentWithin(outcomes, FAIR_ERROR), medianError(outcomes),
            percent(outcomes.stream().filter(Outcome::isRightFlight).count(), trials),
            percent(outcomes.stream().filter(Outcome::isRightSide).count(), trials),
            secondsPerTrial, percent(clear.size(), trials),
            clear.isEmpty() ? "-" : String.format(Locale.ROOT, "%.0f%%", percentWithin(clear, FAIR_ERROR)));
    }

    private static double medianError(List<Outcome> outcomes) {
        double[] errors = outcomes.stream().mapToDouble(Outcome::error).toArray();
        Arrays.sort(errors);
        return (errors[(errors.length - 1) / 2] + errors[errors.length / 2]) / 2;
    }

    private static double percentWithin(List<Outcome> outcomes, double error) {
        return percent(outcomes.stream().filter(outcome -> outcome.error <= error).count(), outcomes.size());
    }

    private static double percent(long count, int total) {
        return 100.0 * count / total;
    }
}
