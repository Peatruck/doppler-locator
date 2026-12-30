package doppler.hum;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/** Slides the hum's frequency along the grid's record to find when the recording was made. */
public final class HumMatcher {
    /** Only every second value is compared, since neighbouring windows overlap heavily. */
    private static final int STRIDE = 2;
    /** Share of the values that must be known in both series. */
    private static final double MIN_KNOWN_SHARE = 0.8;
    /** Differences that vary by more than this many Hz cannot be a match. */
    private static final double MAX_SPREAD = 0.05;
    /** 300 parts per million at 50 Hz: no working recorder's clock is that far out. */
    private static final double MAX_CLOCK_OFFSET = 0.015;
    /** Share of the values that count. The rest are where a voice or a bang has disturbed the hum. */
    private static final double KEPT_SHARE = 0.9;
    /** Seconds between matches that count as different times. */
    private static final int MIN_SECONDS_APART = 30;

    /** Difference recorded where nothing matches: far larger than any real one. */
    private static final double NO_MATCH = 1e9;

    /** How well one start time fits. */
    private record Comparison(double difference, double clockOffset) {}

    private HumMatcher() {}

    /** Tries every start time, and returns the best few that differ from each other, best first. */
    public static List<HumMatch> match(HumTrack track, GridFrequency grid, int count) {
        return match(track, grid.start(), grid.smoothed(), count);
    }

    /** As above, for a grid record that has already been smoothed. */
    public static List<HumMatch> match(HumTrack track, long gridStart, float[] smoothedGrid, int count) {
        double[] heard = track.frequency();
        int startTimes = smoothedGrid.length - heard.length;
        if (heard.length == 0 || startTimes < 1) {
            return List.of();
        }
        double[] differences = new double[startTimes];
        double[] offsets = new double[startTimes];
        IntStream.range(0, startTimes).parallel().forEach(start -> {
            Comparison comparison = compare(heard, smoothedGrid, start);
            differences[start] = comparison == null ? NO_MATCH : comparison.difference;
            offsets[start] = comparison == null ? 0 : comparison.clockOffset;
        });

        // One more than asked for, so that the last match also knows its runner-up.
        List<Integer> best = bestStarts(differences, count + 1);
        double variation = Statistics.of(track.knownFrequencies(), HumDetector.NOMINAL_FREQUENCY, 0).deviation();
        List<HumMatch> matches = new ArrayList<>();
        for (int i = 0; i < Math.min(count, best.size()); i++) {
            int start = best.get(i);
            double nextDifference = i + 1 < best.size() ? differences[best.get(i + 1)] : NO_MATCH;
            matches.add(new HumMatch(gridStart + start, differences[start], nextDifference, offsets[start], variation));
        }
        return matches;
    }

    /** Compares the hum with the grid from one start time, or returns null when they cannot match. */
    private static Comparison compare(double[] heard, float[] grid, int start) {
        double[] differences = new double[(heard.length + STRIDE - 1) / STRIDE];
        int known = 0;
        double sum = 0;
        double sumOfSquares = 0;
        for (int i = 0; i < heard.length; i += STRIDE) {
            double difference = heard[i] - grid[start + i];
            if (Double.isNaN(difference)) {
                continue;
            }
            differences[known++] = difference;
            sum += difference;
            sumOfSquares += difference * difference;
        }
        if (known < MIN_KNOWN_SHARE * differences.length) {
            return null;
        }
        double mean = sum / known;
        if (Math.sqrt(Math.max(0, sumOfSquares / known - mean * mean)) > MAX_SPREAD) {
            return null;
        }
        double[] sorted = Arrays.copyOf(differences, known);
        Arrays.sort(sorted);
        double clockOffset = sorted[known / 2];
        if (Math.abs(clockOffset) > MAX_CLOCK_OFFSET) {
            return null;
        }
        double[] errors = Arrays.stream(differences, 0, known)
            .map(value -> Math.abs(value - clockOffset)).sorted().toArray();
        int kept = (int) Math.ceil(KEPT_SHARE * known);
        double keptSumOfSquares = 0;
        for (int i = 0; i < kept; i++) {
            keptSumOfSquares += errors[i] * errors[i];
        }
        return new Comparison(Math.sqrt(keptSumOfSquares / kept), clockOffset);
    }

    private static List<Integer> bestStarts(double[] differences, int count) {
        List<Integer> chosen = new ArrayList<>();
        while (chosen.size() < count) {
            int best = -1;
            for (int start = 0; start < differences.length; start++) {
                double bestSoFar = best < 0 ? NO_MATCH : differences[best];
                if (differences[start] < bestSoFar && isApartFrom(chosen, start)) {
                    best = start;
                }
            }
            if (best < 0) {
                break;
            }
            chosen.add(best);
        }
        return chosen;
    }

    private static boolean isApartFrom(List<Integer> chosen, int start) {
        return chosen.stream().noneMatch(other -> Math.abs(other - start) < MIN_SECONDS_APART);
    }
}
