package doppler.hum;

/**
 * A time at which the grid's frequency resembled the hum in a recording. All but the start are in Hz.
 *
 * @param start          Unix time of the first sample of the hum
 * @param difference     typical difference between hum and grid
 * @param nextDifference the same for the next best time
 * @param clockOffset    steady difference, caused by an error in the recorder's clock
 * @param variation      how much the frequency changed during the recording
 */
public record HumMatch(double start, double difference, double nextDifference, double clockOffset, double variation) {
    private static final double MAX_DIFFERENCE = 0.006;
    private static final double MIN_LEAD_RATIO = 1.6;
    private static final double MIN_VARIATION_RATIO = 2.5;

    /** A clear match fits closely, well ahead of every other time, on a grid that moved enough to be distinctive. */
    public boolean isClear() {
        return difference < MAX_DIFFERENCE
            && nextDifference > MIN_LEAD_RATIO * difference
            && variation > MIN_VARIATION_RATIO * difference;
    }

    public HumMatch withNextDifference(double newNextDifference) {
        return new HumMatch(start, difference, newNextDifference, clockOffset, variation);
    }
}
