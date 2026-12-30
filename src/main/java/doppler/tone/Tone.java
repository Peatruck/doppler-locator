package doppler.tone;

import java.util.List;

/**
 * An unbroken stretch of aircraft tone.
 *
 * @param start    seconds into the audio of the curve's first value
 * @param logPitch natural logarithm of the pitch in Hz, once per second
 * @param stretch  which part of the recording it is in, counting from 0 at the start and adding one at every cut
 */
public record Tone(double start, double[] logPitch, int stretch, List<Pass> passes) {
    public double end() {
        return start + logPitch.length;
    }

    /** Length in whole seconds, which is also the number of values in the curve. */
    public int seconds() {
        return logPitch.length;
    }
}
