package doppler.audio;

/** Fast Fourier transform, and the window that goes with it. */
public final class FourierTransform {
    private FourierTransform() {}

    /** Hann window: rises from 0 at the start of a frame to 1 in the middle and back. */
    public static double hannWeight(int index, int length) {
        return 0.5 - 0.5 * Math.cos(2 * Math.PI * index / length);
    }

    /** Power in one frequency bin of a transformed frame. */
    public static double power(double[] real, double[] imaginary, int bin) {
        return real[bin] * real[bin] + imaginary[bin] * imaginary[bin];
    }

    /** Transforms in place. The length must be a power of two. */
    public static void transform(double[] real, double[] imaginary) {
        reorder(real, imaginary);
        int length = real.length;
        for (int size = 2; size <= length; size <<= 1) {
            int half = size / 2;
            for (int k = 0; k < half; k++) {
                double cos = Math.cos(2 * Math.PI * k / size);
                double sin = -Math.sin(2 * Math.PI * k / size);
                for (int upper = k; upper < length; upper += size) {
                    int lower = upper + half;
                    double turnedReal = real[lower] * cos - imaginary[lower] * sin;
                    double turnedImaginary = real[lower] * sin + imaginary[lower] * cos;
                    real[lower] = real[upper] - turnedReal;
                    imaginary[lower] = imaginary[upper] - turnedImaginary;
                    real[upper] += turnedReal;
                    imaginary[upper] += turnedImaginary;
                }
            }
        }
    }

    /** Moves every value to the index whose binary digits are reversed, as the transform needs. */
    private static void reorder(double[] real, double[] imaginary) {
        int length = real.length;
        for (int i = 1, reversed = 0; i < length; i++) {
            int bit = length >> 1;
            for (; (reversed & bit) != 0; bit >>= 1) {
                reversed ^= bit;
            }
            reversed ^= bit;
            if (i < reversed) {
                swap(real, i, reversed);
                swap(imaginary, i, reversed);
            }
        }
    }

    private static void swap(double[] values, int first, int second) {
        double kept = values[first];
        values[first] = values[second];
        values[second] = kept;
    }
}
