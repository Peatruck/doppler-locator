package doppler.tone;

import static doppler.audio.AudioSettings.SAMPLE_RATE;

import doppler.audio.FourierTransform;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Finds moments when the background changes level at once across most frequencies and stays changed, as at an edit. */
final class BackgroundStepDetector {
    private static final int FRAME_LENGTH = 512;
    /** Samples between frames: a quarter of a second. */
    private static final int HOP = 250;

    private static final int BANDS = 8;
    private static final int BINS_PER_BAND = 28;
    /** Skips the lowest frequencies, where wind and handling noise dominate. */
    private static final int FIRST_BIN = 12;
    /** Position of a band's background among its sorted bins. A low one ignores tones and voices. */
    private static final int BACKGROUND_RANK = BINS_PER_BAND / 3;
    private static final double SMALLEST_POWER = 1e-20;

    /** Frames compared on each side of a possible step. */
    private static final int SIDE = 24;
    /** Frames on each side used to test that a step is sudden. */
    private static final int NEAR_SIDE = 4;
    /** Bands that must change together. */
    private static final int MIN_AGREEING_BANDS = 5;
    /** Smallest change, as a natural logarithm of power. */
    private static final double MIN_CHANGE = 1;
    private static final double MIN_CHANGE_TO_NOISE = 2.5;
    private static final double MIN_NOISE = 0.25;
    /** Share of a change that must happen within the near frames. */
    private static final double MIN_SUDDEN_SHARE = 0.75;
    /** Only the strongest step within this many frames is kept. */
    private static final int MIN_FRAMES_APART = 12;

    /** Turns a median deviation into roughly one standard deviation. */
    private static final double DEVIATION_PER_MEDIAN_DEVIATION = 1.5;

    private BackgroundStepDetector() {}

    /** Seconds into the audio of each step. */
    static List<Double> find(float[] samples) {
        double[][] levels = bandLevels(samples);
        int frames = levels[0].length;
        double[] scores = new double[frames];
        for (int frame = SIDE; frame < frames - SIDE; frame++) {
            scores[frame] = stepScore(levels, frame);
        }
        List<Double> steps = new ArrayList<>();
        for (int frame = 0; frame < frames; frame++) {
            if (scores[frame] != 0 && isLocalPeak(scores, frame)) {
                steps.add((frame * HOP + FRAME_LENGTH / 2.0) / SAMPLE_RATE);
            }
        }
        return steps;
    }

    /** Logarithm of the background power, indexed by band, then by frame. */
    private static double[][] bandLevels(float[] samples) {
        int frames = (samples.length - FRAME_LENGTH) / HOP + 1;
        double[][] levels = new double[BANDS][frames];
        double[] real = new double[FRAME_LENGTH];
        double[] imaginary = new double[FRAME_LENGTH];
        for (int frame = 0; frame < frames; frame++) {
            Arrays.fill(imaginary, 0);
            for (int i = 0; i < FRAME_LENGTH; i++) {
                real[i] = samples[frame * HOP + i] * FourierTransform.hannWeight(i, FRAME_LENGTH);
            }
            FourierTransform.transform(real, imaginary);
            for (int band = 0; band < BANDS; band++) {
                double[] powers = new double[BINS_PER_BAND];
                for (int i = 0; i < BINS_PER_BAND; i++) {
                    powers[i] = FourierTransform.power(real, imaginary, FIRST_BIN + band * BINS_PER_BAND + i);
                }
                Arrays.sort(powers);
                levels[band][frame] = Math.log(powers[BACKGROUND_RANK] + SMALLEST_POWER);
            }
        }
        return levels;
    }

    /** How strongly the bands change at a frame, or 0 when too few of them agree. */
    private static double stepScore(double[][] levels, int frame) {
        // Frames next to the step hold sound from both sides of it, so they are left out.
        int beforeEnd = frame - 1;
        int afterStart = frame + 2;
        int agreeing = 0;
        double score = 0;
        for (double[] band : levels) {
            double change = median(band, afterStart, frame + SIDE) - median(band, frame - SIDE, beforeEnd);
            double suddenChange = median(band, afterStart, afterStart + NEAR_SIDE)
                - median(band, beforeEnd - NEAR_SIDE, beforeEnd);
            double noise = Math.max(MIN_NOISE,
                (deviation(band, frame - SIDE, beforeEnd) + deviation(band, afterStart, frame + SIDE)) / 2);
            boolean large = Math.abs(change) > MIN_CHANGE_TO_NOISE * noise && Math.abs(change) > MIN_CHANGE;
            boolean sudden = suddenChange * change > 0 && Math.abs(suddenChange) > MIN_SUDDEN_SHARE * Math.abs(change);
            if (large && sudden) {
                agreeing++;
            }
            score += Math.abs(change) / noise;
        }
        return agreeing >= MIN_AGREEING_BANDS ? score : 0;
    }

    private static boolean isLocalPeak(double[] scores, int frame) {
        int from = Math.max(0, frame - MIN_FRAMES_APART);
        int to = Math.min(scores.length - 1, frame + MIN_FRAMES_APART);
        for (int other = from; other <= to; other++) {
            if (scores[other] > scores[frame] || scores[other] == scores[frame] && other < frame) {
                return false;
            }
        }
        return true;
    }

    /** Median of the values from one index up to, but not including, another. */
    private static double median(double[] values, int from, int to) {
        double[] sorted = Arrays.copyOfRange(values, from, to);
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    private static double deviation(double[] values, int from, int to) {
        double median = median(values, from, to);
        double[] distances = Arrays.stream(values, from, to).map(value -> Math.abs(value - median)).toArray();
        return DEVIATION_PER_MEDIAN_DEVIATION * median(distances, 0, distances.length);
    }
}
