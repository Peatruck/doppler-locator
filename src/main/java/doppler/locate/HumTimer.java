package doppler.locate;

import static doppler.audio.AudioSettings.SAMPLE_RATE;

import doppler.hum.GridFrequency;
import doppler.hum.HumDetector;
import doppler.hum.HumMatch;
import doppler.hum.HumMatcher;
import doppler.hum.HumTrack;
import doppler.tone.ScanResult;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Uses mains hum, where it can be heard, to find when a recording was made. */
final class HumTimer {
    /** Seconds of grid data read beyond the search window at each end. */
    private static final int WINDOW_MARGIN = 60;
    /** Seconds by which the grid data must outlast the hum for a comparison to mean anything. */
    private static final int MIN_SPARE_SECONDS = 60;
    private static final int MATCHES_PER_MONTH = 5;

    private final DataFolder data;

    HumTimer(DataFolder data) {
        this.data = data;
    }

    HumTiming time(float[] samples, ScanResult scan, SearchWindow window) throws IOException {
        Stretch stretch = longestStretch(scan);
        HumTrack track = HumDetector.measure(
            Arrays.copyOfRange(samples, (int) (stretch.start * SAMPLE_RATE), (int) (stretch.end * SAMPLE_RATE)));
        List<HumMatch> matches = new ArrayList<>();
        float[] gridFrequency = null;
        if (track.audible()) {
            for (DataFolder.DatedFile month : data.gridMonths(window)) {
                GridFrequency grid = readGrid(month, window, scan.seconds(), track.frequency().length);
                if (grid == null) {
                    continue;
                }
                float[] smoothed = grid.smoothed();
                List<HumMatch> found = HumMatcher.match(track, grid.start(), smoothed, MATCHES_PER_MONTH);
                if (found.isEmpty()) {
                    continue;
                }
                HumMatch best = found.get(0);
                if (matches.stream().allMatch(match -> best.difference() < match.difference())) {
                    int offset = (int) (best.start() - grid.start());
                    gridFrequency = Arrays.copyOfRange(smoothed, offset, offset + track.frequency().length);
                }
                matches.addAll(found);
            }
        }
        return new HumTiming(track, stretch.start, bestOf(matches), gridFrequency);
    }

    /** A part of the recording without cuts, in seconds from its beginning. */
    private record Stretch(double start, double end) {
        double length() {
            return end - start;
        }
    }

    /** Hum is only continuous between cuts, so only the longest unbroken stretch is measured. */
    private static Stretch longestStretch(ScanResult scan) {
        List<Double> ends = new ArrayList<>(scan.cuts());
        ends.add(scan.seconds());
        Stretch longest = new Stretch(0, 0);
        double start = 0;
        for (double end : ends) {
            Stretch stretch = new Stretch(start, end);
            if (stretch.length() > longest.length()) {
                longest = stretch;
            }
            start = end;
        }
        return longest;
    }

    /** The part of a month that the recording could fall in, or null when it is too short to use. */
    private static GridFrequency readGrid(DataFolder.DatedFile month, SearchWindow window, double recordingSeconds,
                                          int humSeconds) throws IOException {
        long from = month.start();
        long to = month.end();
        if (window.isKnown()) {
            from = Math.max(from, (long) window.from() - WINDOW_MARGIN);
            to = Math.min(to, (long) (window.to() + recordingSeconds) + WINDOW_MARGIN);
        }
        return to - from < humSeconds + MIN_SPARE_SECONDS ? null : GridFrequency.read(month.path(), from, to);
    }

    private static HumMatch bestOf(List<HumMatch> matches) {
        List<HumMatch> bestFirst = matches.stream().sorted(Comparator.comparingDouble(HumMatch::difference)).toList();
        if (bestFirst.isEmpty()) {
            return null;
        }
        HumMatch best = bestFirst.get(0);
        if (bestFirst.size() == 1) {
            return best;
        }
        // The runner-up may lie in another month.
        return best.withNextDifference(Math.min(best.nextDifference(), bestFirst.get(1).difference()));
    }
}
