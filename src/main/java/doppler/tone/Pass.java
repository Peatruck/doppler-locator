package doppler.tone;

/**
 * One aircraft going by.
 *
 * @param time  seconds into the audio at which the pitch falls fastest
 * @param drop  total fall in pitch, as a fraction
 * @param slope fall in the logarithm of pitch per second at that time
 */
public record Pass(double time, double drop, double slope) {}
