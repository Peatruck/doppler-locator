package doppler.hum;

import static doppler.flight.UnixTime.SECONDS_PER_HOUR;
import static doppler.flight.UnixTime.SECONDS_PER_MINUTE;

import doppler.flight.UnixTime;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * The GB grid's published frequency.
 *
 * @param start Unix time of the first value
 * @param hertz one value per second, NaN where missing
 */
public record GridFrequency(long start, float[] hertz) {
    /** Readings outside this range are faults in the data. */
    private static final float LOWEST_VALID = 48;
    private static final float HIGHEST_VALID = 52;

    /** Positions in a line such as "2026-01-31 12:34:56,50.012". */
    private static final int DATE_LENGTH = 10;
    private static final int HOUR = 11;
    private static final int MINUTE = 14;
    private static final int SECOND = 17;
    private static final int MIN_LINE_LENGTH = 21;

    /** Smallest total weight, out of 8, for an average to be trusted when values are missing. */
    private static final double MIN_AVERAGING_WEIGHT = 6;

    /** Reads part of a NESO monthly file, which has columns "dtm,f" and times in GMT. */
    public static GridFrequency read(Path file, long from, long to) throws IOException {
        float[] hertz = new float[Math.toIntExact(to - from)];
        Arrays.fill(hertz, Float.NaN);
        try (var reader = Files.newBufferedReader(file)) {
            String line;
            String date = null;
            long midnight = 0;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() || !Character.isDigit(line.charAt(0))) {
                    continue;
                }
                boolean dateOnly = line.indexOf(',') == DATE_LENGTH; // some files write midnight as just the date
                if (!dateOnly && line.length() < MIN_LINE_LENGTH) {
                    throw new IOException("Unexpected line in " + file + ": " + line);
                }
                if (date == null || !line.startsWith(date)) {
                    date = line.substring(0, DATE_LENGTH);
                    midnight = UnixTime.startOf(LocalDate.parse(date));
                }
                long time = dateOnly ? midnight : midnight + secondOfDay(line);
                if (time < from || time >= to) {
                    continue;
                }
                float value = Float.parseFloat(line.substring(line.indexOf(',') + 1).trim());
                if (value > LOWEST_VALID && value < HIGHEST_VALID) {
                    hertz[(int) (time - from)] = value;
                }
            }
        }
        return new GridFrequency(from, hertz);
    }

    private static int secondOfDay(String line) {
        return SECONDS_PER_HOUR * twoDigits(line, HOUR) + SECONDS_PER_MINUTE * twoDigits(line, MINUTE)
            + twoDigits(line, SECOND);
    }

    /** Much faster than parsing a date, which matters for the 2.6 million lines of a month. */
    private static int twoDigits(String line, int position) {
        return (line.charAt(position) - '0') * 10 + line.charAt(position + 1) - '0';
    }

    /** Averaged as the hum's measuring window averages, so the two series are alike. Values belong to window starts. */
    public float[] smoothed() {
        int window = HumTrack.WINDOW_SECONDS;
        double[] weights = new double[window + 1];
        for (int i = 0; i <= window; i++) {
            weights[i] = Math.pow(Math.sin(Math.PI * i / window), 2);
        }
        float[] smoothed = new float[hertz.length];
        IntStream.range(0, hertz.length).parallel().forEach(second -> {
            double sum = 0;
            double totalWeight = 0;
            for (int i = 0; i <= window && second + i < hertz.length; i++) {
                float value = hertz[second + i];
                if (!Float.isNaN(value)) {
                    sum += weights[i] * value;
                    totalWeight += weights[i];
                }
            }
            smoothed[second] = totalWeight > MIN_AVERAGING_WEIGHT ? (float) (sum / totalWeight) : Float.NaN;
        });
        return smoothed;
    }
}
