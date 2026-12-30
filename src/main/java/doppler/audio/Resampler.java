package doppler.audio;

import static doppler.audio.AudioSettings.SAMPLE_RATE;

import java.util.stream.IntStream;

/**
 * Reduces sound to the working sample rate with a windowed-sinc low-pass filter, so high frequencies do not fold back.
 */
public final class Resampler {
    /** Cut-off as a fraction of the highest frequency that the new rate can carry. */
    private static final double CUTOFF = 0.9;
    /** The filter reaches this many output samples to each side. */
    private static final double FILTER_HALF_WIDTH = 24;

    private Resampler() {}

    public static float[] toWorkingRate(float[] samples, double sampleRate) {
        if (sampleRate == SAMPLE_RATE) {
            return samples;
        }
        double step = sampleRate / SAMPLE_RATE;
        double cutoff = CUTOFF / step;
        double halfWidth = FILTER_HALF_WIDTH * step;
        // Common rates (8, 48 kHz) divide exactly, so every output sample shares one set of filter weights.
        float[] sharedWeights = step == Math.rint(step) ? wholeStepWeights(cutoff, halfWidth) : null;

        float[] output = new float[(int) (samples.length / step)];
        IntStream.range(0, output.length).parallel().forEach(i -> {
            double centre = i * step;
            int filterStart = (int) Math.ceil(centre - halfWidth);
            int end = (int) Math.min(samples.length - 1, centre + halfWidth);
            double sum = 0;
            for (int k = Math.max(0, filterStart); k <= end; k++) {
                sum += samples[k] * (sharedWeights != null ? sharedWeights[k - filterStart]
                    : weight(k - centre, cutoff, halfWidth));
            }
            output[i] = (float) sum;
        });
        return output;
    }

    private static float[] wholeStepWeights(double cutoff, double halfWidth) {
        float[] weights = new float[2 * (int) halfWidth + 1];
        for (int i = 0; i < weights.length; i++) {
            weights[i] = (float) weight(i - halfWidth, cutoff, halfWidth);
        }
        return weights;
    }

    private static double weight(double distance, double cutoff, double halfWidth) {
        double angle = Math.PI * distance * cutoff;
        double sinc = distance == 0 ? 1 : Math.sin(angle) / angle;
        double taper = 0.5 + 0.5 * Math.cos(Math.PI * distance / halfWidth);
        return cutoff * sinc * taper;
    }
}
