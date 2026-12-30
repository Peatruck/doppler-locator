package doppler.search;

import static doppler.TestRunner.assertNear;
import static doppler.TestRunner.assertTrue;

import doppler.TestRunner;
import doppler.audio.Spectrogram;
import doppler.simulation.Scenario;
import doppler.simulation.SimulatedRecording;
import doppler.simulation.Simulator;
import doppler.tone.ToneTracer;

public final class CurveSearchTest {
    /** Seconds by which the recording's start is unknown, either way. */
    private static final double TIME_UNCERTAINTY = 60;

    private CurveSearchTest() {}

    public static void addTo(TestRunner runner) {
        runner.test("aircraft, place and start time are found together when the clock is minutes out", () -> {
            // A varied flight: on a perfect circle, a later start is the same as standing further round it.
            Scenario scenario = Scenario.STRAIGHT_AND_FLAT.withTurnRate(0.3).withWander(0.8, 0.3)
                .withSignalToNoiseDb(-5).withTimeError(0).withSeconds(120).withOtherFlights(2);
            for (long seed : new long[] {99, 109, 110}) {
                SimulatedRecording recording = Simulator.create(scenario, seed);
                double[] curve = ToneTracer.trace(new Spectrogram(recording.samples()));
                var search = new CurveSearch(curve, Simulator.START - TIME_UNCERTAINTY,
                    Simulator.START + TIME_UNCERTAINTY, recording.terrain(), recording.doppler());
                CurveSearch.Hit best = search.search(recording.reportedFlights(),
                    new CurveSearch.Extent(5000, 6000, 500), 3).get(0);
                double error = best.place().distanceTo(recording.listener());
                double timeError = best.start() - Simulator.START;
                System.out.printf("        seed %d: off by %.0f m and %.1f s%n", seed, error, timeError);
                assertTrue(best.flight().id().equals(Simulator.HEARD_FLIGHT), "wrong aircraft");
                assertNear(0, error, 200);
                assertNear(0, timeError, 4);
            }
        });
    }
}
