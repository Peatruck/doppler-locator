package doppler.hum;

import static doppler.TestRunner.assertNear;
import static doppler.TestRunner.assertTrue;
import static doppler.audio.AudioSettings.SAMPLE_RATE;

import doppler.TestRunner;
import doppler.flight.UnixTime;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Random;

public final class HumTest {
    private static final int RECORDING_SECONDS = 150;
    private static final int GRID_SECONDS = 2 * UnixTime.SECONDS_PER_HOUR;
    /** Where in the grid data the recording begins. */
    private static final int RECORDING_OFFSET = 4000;
    /** The recorder's clock runs slow by this fraction, which makes 50 Hz seem 0.0025 Hz higher. */
    private static final double CLOCK_ERROR = 0.00005;

    private HumTest() {}

    public static void addTo(TestRunner runner) {
        runner.testWithFiles("mains hum is matched to the right second, and noise is not called hum", folder -> {
            Random random = new Random(5);
            // Starts an hour before midnight, which the file writes as just a date.
            long gridStart = UnixTime.startOf(LocalDate.of(2026, 1, 2)) - UnixTime.SECONDS_PER_HOUR;
            double[] gridFrequency = wanderingFrequency(random);
            Path file = folder.resolve("grid.csv");
            Files.writeString(file, toCsv(gridFrequency, gridStart));

            float[] noise = new float[RECORDING_SECONDS * SAMPLE_RATE];
            float[] recording = new float[noise.length];
            double phase = 0;
            for (int i = 0; i < noise.length; i++) {
                double frequency = gridFrequency[RECORDING_OFFSET + i / SAMPLE_RATE] * (1 + CLOCK_ERROR);
                phase += 2 * Math.PI * frequency / SAMPLE_RATE;
                noise[i] = (float) random.nextGaussian();
                recording[i] = noise[i]
                    + (float) (0.3 * Math.sin(2 * phase) + 0.2 * Math.sin(4 * phase) + 0.2 * Math.sin(6 * phase));
            }

            assertTrue(!HumDetector.measure(noise).audible(), "noise was called hum");
            HumTrack track = HumDetector.measure(recording);
            assertTrue(track.audible(), "hum was missed");
            GridFrequency grid = GridFrequency.read(file, gridStart, gridStart + GRID_SECONDS);
            HumMatch best = HumMatcher.match(track, grid, 3).get(0);
            assertNear(gridStart + RECORDING_OFFSET, best.start(), 2);
            assertNear(50 * CLOCK_ERROR, best.clockOffset(), 0.001);
            assertTrue(best.isClear(), "should be a clear match");
        });
    }

    private static double[] wanderingFrequency(Random random) {
        double[] frequency = new double[GRID_SECONDS];
        double deviation = 0;
        for (int i = 0; i < frequency.length; i++) {
            deviation = 0.995 * deviation + 0.004 * random.nextGaussian();
            frequency[i] = 50 + deviation;
        }
        return frequency;
    }

    private static String toCsv(double[] frequency, long start) {
        DateTimeFormatter format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
        StringBuilder csv = new StringBuilder("dtm,f\n");
        for (int i = 0; i < frequency.length; i++) {
            String time = format.format(Instant.ofEpochSecond(start + i)).replace(" 00:00:00", "");
            csv.append(time).append(',').append(String.format(Locale.ROOT, "%.3f", frequency[i])).append('\n');
        }
        return csv.toString();
    }
}
