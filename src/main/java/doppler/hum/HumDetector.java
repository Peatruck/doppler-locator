package doppler.hum;

import static doppler.audio.AudioSettings.SAMPLE_RATE;

import doppler.audio.FourierTransform;
import doppler.audio.SmoothPath;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/** Decides whether mains hum can be heard in a recording, and measures its wandering frequency. */
public final class HumDetector {
    static final double NOMINAL_FREQUENCY = 50;

    private static final int WINDOW_LENGTH = HumTrack.WINDOW_SECONDS * SAMPLE_RATE;
    private static final int FFT_LENGTH = 1 << 16;
    private static final double BINS_PER_HERTZ = (double) FFT_LENGTH / SAMPLE_RATE;
    private static final double SMALLEST_POWER = 1e-20;
    /** Fewest windows, and so seconds beyond the first window, that are worth measuring. */
    private static final int MIN_FRAMES = 30;

    /** Trial frequencies are this many Hz apart, and reach this many steps to each side of the centre. */
    private static final double TRIAL_STEP = 0.002;
    private static final int TRIAL_REACH = 200;
    private static final int TRIALS = 2 * TRIAL_REACH + 1;
    private static final double TRIAL_REACH_HERTZ = TRIAL_REACH * TRIAL_STEP;
    /** Most steps that the mains frequency may move in a second. */
    private static final int MAX_TRIAL_STEPS_PER_SECOND = 4;
    private static final float COST_PER_TRIAL_STEP = 0.1f;

    /** Frequencies this many Hz beyond the trial range also count towards the background level. */
    private static final double BACKGROUND_MARGIN = 2.5;
    /** Limits on levels above background, as natural logarithms, so that no single frame dominates. */
    private static final float MIN_LEVEL = -1;
    private static final float MAX_LEVEL = 6;

    private static final int HIGHEST_HARMONIC = 8;
    /** False mains frequencies, used to learn how strong a chance track looks in this recording. */
    private static final double[] DECOY_FREQUENCIES = {45.7, 46.6, 47.3, 48.1, 48.8, 51.3, 52.1, 52.8, 53.6, 54.4};
    /** Positions of the quartiles among the ten sorted decoys. */
    private static final int LOWER_QUARTILE = 2;
    private static final int UPPER_QUARTILE = 7;
    /** Distance between the quartiles of a normal distribution, in standard deviations. */
    private static final double QUARTILE_RANGE_PER_DEVIATION = 1.35;
    private static final double MIN_DEVIATION = 0.12;

    /** A harmonic is present when it is this many deviations above a typical decoy, and this far above every decoy. */
    private static final double MIN_HARMONIC_SCORE = 4;
    private static final double MIN_LEAD_OVER_DECOYS = 0.3;
    /** Scores that the strongest harmonic needs for hum to be audible: with others present, and on its own. */
    private static final double MIN_SCORE_WITH_SUPPORT = 8;
    private static final double MIN_SCORE_ALONE = 15;
    /** The GB grid is kept well within these limits. */
    private static final double LOWEST_MEAN = 49.7;
    private static final double HIGHEST_MEAN = 50.3;
    private static final double MAX_VARIATION = 0.12;

    /** Bins to climb when looking for the exact peak near the followed path. */
    private static final int PEAK_SEARCH_STEPS = 6;
    /** Peaks further than this many Hz from the followed path belong to something else. */
    private static final double MAX_PEAK_DISTANCE = 0.02;

    /** One harmonic of the mains that stands out, and how far above a typical decoy it is. */
    private record Harmonic(int number, double weight) {}

    /** Natural logarithm of power, indexed by frame, then by FFT bin. One frame per second. */
    private final float[][] spectra;

    private HumDetector(float[][] spectra) {
        this.spectra = spectra;
    }

    public static HumTrack measure(float[] samples) {
        int frames = (samples.length - WINDOW_LENGTH) / SAMPLE_RATE + 1;
        return frames < MIN_FRAMES ? HumTrack.SILENT : new HumDetector(logSpectra(samples, frames)).measure();
    }

    private static float[][] logSpectra(float[] samples, int frames) {
        float[][] spectra = new float[frames][];
        IntStream.range(0, frames).parallel().forEach(frame -> {
            double[] real = new double[FFT_LENGTH];
            double[] imaginary = new double[FFT_LENGTH];
            for (int i = 0; i < WINDOW_LENGTH; i++) {
                real[i] = samples[frame * SAMPLE_RATE + i] * FourierTransform.hannWeight(i, WINDOW_LENGTH);
            }
            FourierTransform.transform(real, imaginary);
            float[] spectrum = new float[FFT_LENGTH / 2];
            for (int bin = 0; bin < spectrum.length; bin++) {
                spectrum[bin] = (float) Math.log(FourierTransform.power(real, imaginary, bin) + SMALLEST_POWER);
            }
            spectra[frame] = spectrum;
        });
        return spectra;
    }

    private HumTrack measure() {
        List<Harmonic> harmonics = new ArrayList<>();
        double strongestScore = 0;
        for (int number = 1; number <= HIGHEST_HARMONIC; number++) {
            double level = pathLevel(NOMINAL_FREQUENCY, number);
            double[] decoys = decoyLevels(number);
            double typicalDecoy = (decoys[decoys.length / 2 - 1] + decoys[decoys.length / 2]) / 2;
            double deviation = Math.max(MIN_DEVIATION,
                (decoys[UPPER_QUARTILE] - decoys[LOWER_QUARTILE]) / QUARTILE_RANGE_PER_DEVIATION);
            double score = (level - typicalDecoy) / deviation;
            if (score > MIN_HARMONIC_SCORE && level > decoys[decoys.length - 1] + MIN_LEAD_OVER_DECOYS) {
                harmonics.add(new Harmonic(number, level - typicalDecoy));
            }
            strongestScore = Math.max(strongestScore, score);
        }
        if (harmonics.isEmpty()) {
            return HumTrack.SILENT;
        }
        double[] frequency = followFrequency(harmonics);
        return new HumTrack(frequency, isMainsHum(frequency, harmonics.size(), strongestScore));
    }

    private double pathLevel(double centreFrequency, int harmonic) {
        return strongestPath(levels(centreFrequency, harmonic)).meanLevel();
    }

    /** What chance alone gives near each decoy, sorted. */
    private double[] decoyLevels(int harmonic) {
        return Arrays.stream(DECOY_FREQUENCIES).parallel().map(decoy -> pathLevel(decoy, harmonic)).sorted().toArray();
    }

    private static SmoothPath strongestPath(float[][] levels) {
        return SmoothPath.strongest(levels, MAX_TRIAL_STEPS_PER_SECOND, COST_PER_TRIAL_STEP);
    }

    /** Level above the local background near one harmonic, for trial mains frequencies around the given centre. */
    private float[][] levels(double centreFrequency, int harmonic) {
        double margin = BACKGROUND_MARGIN * BINS_PER_HERTZ;
        int from = (int) (harmonic * (centreFrequency - TRIAL_REACH_HERTZ) * BINS_PER_HERTZ - margin);
        int to = (int) (harmonic * (centreFrequency + TRIAL_REACH_HERTZ) * BINS_PER_HERTZ + margin);
        float[][] levels = new float[spectra.length][TRIALS];
        for (int frame = 0; frame < spectra.length; frame++) {
            float[] spectrum = spectra[frame];
            float[] surroundings = Arrays.copyOfRange(spectrum, Math.max(1, from), Math.min(spectrum.length, to));
            Arrays.sort(surroundings);
            float background = surroundings[surroundings.length / 2];
            for (int trial = 0; trial < TRIALS; trial++) {
                double position = harmonic * trialFrequency(centreFrequency, trial) * BINS_PER_HERTZ;
                int below = (int) position;
                float level = below + 1 < spectrum.length
                    ? spectrum[below] + (float) (position - below) * (spectrum[below + 1] - spectrum[below])
                    : background;
                levels[frame][trial] = Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, level - background));
            }
        }
        return levels;
    }

    private static double trialFrequency(double centreFrequency, int trial) {
        return centreFrequency + (trial - TRIAL_REACH) * TRIAL_STEP;
    }

    /** Follows all the harmonics together, then reads the frequency exactly from the peaks beside the path. */
    private double[] followFrequency(List<Harmonic> harmonics) {
        float[][] combined = new float[spectra.length][TRIALS];
        for (Harmonic harmonic : harmonics) {
            float[][] levels = levels(NOMINAL_FREQUENCY, harmonic.number);
            for (int frame = 0; frame < combined.length; frame++) {
                for (int trial = 0; trial < TRIALS; trial++) {
                    combined[frame][trial] += (float) harmonic.weight * levels[frame][trial];
                }
            }
        }
        int[] path = strongestPath(combined).positions();
        double[] frequency = new double[spectra.length];
        for (int frame = 0; frame < frequency.length; frame++) {
            frequency[frame] = exactFrequency(spectra[frame], trialFrequency(NOMINAL_FREQUENCY, path[frame]),
                harmonics);
        }
        return frequency;
    }

    /** Weighted average of what each harmonic's peak implies, or NaN when none has a peak close to the estimate. */
    private static double exactFrequency(float[] spectrum, double estimate, List<Harmonic> harmonics) {
        double weightedSum = 0;
        double totalWeight = 0;
        for (Harmonic harmonic : harmonics) {
            double peak = peakNear(spectrum, harmonic.number * estimate * FFT_LENGTH / SAMPLE_RATE);
            double implied = peak * SAMPLE_RATE / FFT_LENGTH / harmonic.number;
            if (Math.abs(implied - estimate) > MAX_PEAK_DISTANCE) {
                continue;
            }
            // The same error in Hz matters less at a higher harmonic.
            double weight = harmonic.weight * harmonic.number * harmonic.number;
            weightedSum += weight * implied;
            totalWeight += weight;
        }
        return totalWeight > 0 ? weightedSum / totalWeight : Double.NaN;
    }

    /** Position of the peak closest uphill, found between bins by fitting a parabola to the three highest. */
    private static double peakNear(float[] spectrum, double position) {
        int bin = (int) Math.round(position);
        for (int i = 0; i < PEAK_SEARCH_STEPS; i++) {
            if (spectrum[bin + 1] > spectrum[bin]) {
                bin++;
            } else if (spectrum[bin - 1] > spectrum[bin]) {
                bin--;
            }
        }
        double left = spectrum[bin - 1];
        double centre = spectrum[bin];
        double right = spectrum[bin + 1];
        double curvature = left - 2 * centre + right;
        double offset = curvature < 0 ? Math.max(-0.5, Math.min(0.5, 0.5 * (left - right) / curvature)) : 0;
        return bin + offset;
    }

    /** One weak line is often a motor or a chance tone; mains hum shows several harmonics that agree. */
    private static boolean isMainsHum(double[] frequency, int harmonicCount, double strongestScore) {
        double[] known = Arrays.stream(frequency).filter(value -> !Double.isNaN(value)).toArray();
        Statistics statistics = Statistics.of(known, 0, 1);
        return strongestScore > MIN_SCORE_WITH_SUPPORT
            && (harmonicCount > 1 || strongestScore > MIN_SCORE_ALONE)
            && statistics.mean() > LOWEST_MEAN && statistics.mean() < HIGHEST_MEAN
            && statistics.deviation() < MAX_VARIATION;
    }
}
