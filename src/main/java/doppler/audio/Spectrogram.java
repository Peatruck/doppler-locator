package doppler.audio;

import static doppler.audio.AudioSettings.SAMPLE_RATE;

import java.util.Arrays;

/**
 * Spectrogram on a logarithmic frequency axis with the first three harmonics added together. A change of engine
 * pitch is then a plain shift, so trying many pitches needs no recalculation.
 */
public final class Spectrogram {
    /** Seconds between frames. */
    public static final double FRAME_INTERVAL = 0.25;
    /** Whole frames in one second. */
    public static final int FRAMES_PER_SECOND = (int) (1 / FRAME_INTERVAL);
    /** Difference between neighbouring bins in the natural logarithm of frequency, about 0.2 %. */
    public static final double LOG_FREQUENCY_STEP = 0.002;

    private static final double LOWEST_FREQUENCY = 20;
    private static final double HIGHEST_FREQUENCY = 480;
    /** Frequency bins in each frame. */
    public static final int BINS = (int) (Math.log(HIGHEST_FREQUENCY / LOWEST_FREQUENCY) / LOG_FREQUENCY_STEP);

    private static final int FFT_LENGTH = 2048;
    private static final int WINDOW_LENGTH = 1024;
    private static final int MIN_FRAMES = 40;
    private static final int HARMONICS = 3;
    /** Time in seconds of the centre of the first frame. */
    public static final double FIRST_FRAME_TIME = WINDOW_LENGTH / 2.0 / SAMPLE_RATE;

    /**
     * Fraction of frames quieter than a frequency's usual level. Below a half, since aircraft may fill much of a clip.
     */
    private static final double USUAL_LEVEL_QUANTILE = 0.4;
    /** Limits on each frequency's level relative to usual, as natural logarithms, so that no single bang dominates. */
    private static final double MIN_LEVEL = -1.5;
    private static final double MAX_LEVEL = 4;
    private static final double SMALLEST_POWER = 1e-20;
    private static final double SMALLEST_VARIANCE = 1e-12;

    private final int frames;
    private final float[] brightness;

    public Spectrogram(float[] samples) {
        int hop = (int) (FRAME_INTERVAL * SAMPLE_RATE);
        frames = (samples.length - WINDOW_LENGTH) / hop + 1;
        if (samples.length < WINDOW_LENGTH || frames < MIN_FRAMES) {
            throw new IllegalArgumentException("Need at least 11 seconds of audio");
        }
        double[][] levels = powerByFrequency(samples, hop);
        for (double[] frequency : levels) {
            compareWithUsualLevel(frequency);
        }
        brightness = standardisedHarmonicSums(levels);
    }

    /** Indexed by frequency, then by frame. */
    private double[][] powerByFrequency(float[] samples, int hop) {
        double[][] power = new double[FFT_LENGTH / 2][frames];
        double[] real = new double[FFT_LENGTH];
        double[] imaginary = new double[FFT_LENGTH];
        for (int frame = 0; frame < frames; frame++) {
            Arrays.fill(real, 0);
            Arrays.fill(imaginary, 0);
            for (int i = 0; i < WINDOW_LENGTH; i++) {
                real[i] = samples[frame * hop + i] * FourierTransform.hannWeight(i, WINDOW_LENGTH);
            }
            FourierTransform.transform(real, imaginary);
            for (int bin = 0; bin < FFT_LENGTH / 2; bin++) {
                power[bin][frame] = FourierTransform.power(real, imaginary, bin) + SMALLEST_POWER;
            }
        }
        return power;
    }

    /** Dividing by each frequency's usual level removes steady tones such as mains hum. */
    private void compareWithUsualLevel(double[] powerByFrame) {
        double[] sorted = powerByFrame.clone();
        Arrays.sort(sorted);
        double usual = sorted[(int) (USUAL_LEVEL_QUANTILE * frames)];
        for (int frame = 0; frame < frames; frame++) {
            powerByFrame[frame] = Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, Math.log(powerByFrame[frame] / usual)));
        }
    }

    /** Sums over the harmonics, shifted and scaled to a mean of 0 and a standard deviation of 1. */
    private float[] standardisedHarmonicSums(double[][] levels) {
        float[] values = new float[frames * BINS];
        double total = 0;
        double totalOfSquares = 0;
        for (int frame = 0; frame < frames; frame++) {
            for (int bin = 0; bin < BINS; bin++) {
                double sum = harmonicSum(levels, frame, frequency(bin));
                values[frame * BINS + bin] = (float) sum;
                total += sum;
                totalOfSquares += sum * sum;
            }
        }
        double mean = total / values.length;
        double deviation = Math.sqrt(Math.max(SMALLEST_VARIANCE, totalOfSquares / values.length - mean * mean));
        for (int i = 0; i < values.length; i++) {
            values[i] = (float) ((values[i] - mean) / deviation);
        }
        return values;
    }

    private static double harmonicSum(double[][] levels, int frame, double fundamental) {
        double sum = 0;
        for (int harmonic = 1; harmonic <= HARMONICS; harmonic++) {
            double position = harmonic * fundamental * FFT_LENGTH / SAMPLE_RATE;
            int below = (int) position;
            if (harmonic * fundamental < HIGHEST_FREQUENCY && below + 1 < FFT_LENGTH / 2) {
                double level = levels[below][frame];
                sum += level + (position - below) * (levels[below + 1][frame] - level);
            }
        }
        return sum;
    }

    public int frames() {
        return frames;
    }

    /**
     * Standardised brightness, indexed [frame * BINS + bin]. Shared, not copied, because searches read it constantly.
     */
    public float[] brightness() {
        return brightness;
    }

    public float brightness(int frame, int bin) {
        return brightness[frame * BINS + bin];
    }

    /** Seconds from the start of the audio to the centre of a frame. */
    public static double frameTime(int frame) {
        return FIRST_FRAME_TIME + frame * FRAME_INTERVAL;
    }

    /** Position of a frequency in Hz on the bin axis, including the fraction between bins. */
    public static double binPosition(double frequency) {
        return Math.log(frequency / LOWEST_FREQUENCY) / LOG_FREQUENCY_STEP;
    }

    /** Number of whole bins between two frequencies. */
    public static int binsBetween(double low, double high) {
        return (int) (Math.log(high / low) / LOG_FREQUENCY_STEP);
    }

    public static double frequency(int bin) {
        return LOWEST_FREQUENCY * Math.exp(bin * LOG_FREQUENCY_STEP);
    }

    /** Natural logarithm of a bin's frequency in Hz. */
    public static double logFrequency(int bin) {
        return Math.log(LOWEST_FREQUENCY) + bin * LOG_FREQUENCY_STEP;
    }
}
