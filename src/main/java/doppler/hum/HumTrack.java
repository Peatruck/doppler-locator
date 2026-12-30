package doppler.hum;

import java.util.Arrays;

/**
 * The mains frequency heard in a recording.
 *
 * @param frequency Hz, once per second, NaN where it could not be read. Each value describes the window of
 *                  {@link #WINDOW_SECONDS} that starts at that second
 * @param audible   whether this really is mains hum
 */
public record HumTrack(double[] frequency, boolean audible) {
    /** Length of sound behind each value. Long windows are needed to see changes of a few thousandths of a hertz. */
    public static final int WINDOW_SECONDS = 16;

    static final HumTrack SILENT = new HumTrack(new double[0], false);

    double[] knownFrequencies() {
        return Arrays.stream(frequency).filter(value -> !Double.isNaN(value)).toArray();
    }
}
