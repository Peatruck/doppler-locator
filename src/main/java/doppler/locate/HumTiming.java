package doppler.locate;

import doppler.hum.HumMatch;
import doppler.hum.HumTrack;

/**
 * What the mains hum says about when a recording was made.
 *
 * @param stretchStart  seconds into the recording at which the measured hum begins
 * @param bestMatch     the most similar time in the grid data, or null when there was no usable hum or no data
 * @param gridFrequency what the grid was doing at that time, in Hz once per second, or null
 */
public record HumTiming(HumTrack track, double stretchStart, HumMatch bestMatch, float[] gridFrequency) {
    /** Whether the hum settles when the recording was made. */
    public boolean isTimed() {
        return bestMatch != null && bestMatch.isClear();
    }

    /** Unix time of the recording's first sample. Only meaningful when there is a match. */
    public double recordingStart() {
        return bestMatch.start() - stretchStart;
    }
}
