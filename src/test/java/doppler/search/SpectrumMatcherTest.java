package doppler.search;

import static doppler.TestRunner.assertTrue;

import doppler.TestRunner;
import doppler.audio.Spectrogram;
import doppler.audio.WavFile;
import doppler.simulation.Scenario;
import doppler.simulation.SimulatedRecording;
import doppler.simulation.Simulator;
import java.nio.file.Path;
import java.util.List;

public final class SpectrumMatcherTest {
    private static final long FIRST_SEED = 4242;
    private static final int RECORDINGS = 8;
    private static final double MAX_ERROR = 100;

    private SpectrumMatcherTest() {}

    public static void addTo(TestRunner runner) {
        runner.testWithFiles("turning flights are located closely when air, time and track are known", folder -> {
            Scenario scenario = Scenario.STRAIGHT_AND_FLAT.withTurnRate(1).withWander(0.1, 0.05).withRelief(100)
                .withSignalToNoiseDb(-10).withTimeError(0);
            for (long seed = FIRST_SEED; seed < FIRST_SEED + RECORDINGS; seed++) {
                SimulatedRecording recording = Simulator.create(scenario, seed);
                Path wav = folder.resolve("recording.wav");
                WavFile.write(wav, recording.samples());

                var config = SpectrumMatcher.Config.withDefaults(recording.claimedStart(), 0)
                    .withDoppler(recording.doppler());
                var matcher = new SpectrumMatcher(new Spectrogram(WavFile.read(wav)), recording.terrain(), config);
                SpectrumMatcher.Match best = matcher.locate(List.of(recording.actualFlight()), 3).get(0);
                double error = best.place().distanceTo(recording.listener());
                System.out.printf("        seed %d: %.0f m%n", seed, error);
                assertTrue(error <= MAX_ERROR, "seed " + seed + " is off by " + error + " m");
            }
        });
    }
}
