package doppler.search;

/**
 * How well a heard pitch curve agrees with a predicted one.
 *
 * @param misfit   root-mean-square pitch difference as a fraction (0.01 is one per cent), with outliers capped
 * @param logPitch natural logarithm of the engine pitch, in Hz, that brings the two together
 */
public record CurveFit(double misfit, double logPitch) {
    /** One second of misread pitch counts no more than an error of this fraction. */
    private static final double MAX_ERROR = 0.02;
    /** Values further than this from the average are left out when finding the engine pitch. */
    private static final double OUTLIER_DISTANCE = 2 * MAX_ERROR;
    private static final int OUTLIER_PASSES = 3;
    /** Share of the values that must have a prediction. */
    private static final double MIN_PREDICTED_SHARE = 0.9;
    /** Curves that differ in shape by more than this are not worth comparing closely. */
    private static final double HOPELESS_SPREAD = 0.1;

    /** Compares every value of the curve with predictions that start at an index. */
    public static CurveFit compare(double[] heard, double[] predicted, int predictedStart) {
        return compare(heard, predicted, predictedStart, 1);
    }

    /**
     * Compares log pitch curves, or returns null when they cannot match. The engine pitch is unknown, so only the
     * shape counts: it drops out as a constant offset. Predictions may hold NaN where there is no flight data.
     *
     * @param stride compares only every stride-th value
     */
    public static CurveFit compare(double[] heard, double[] predicted, int predictedStart, int stride) {
        double sum = 0;
        double sumOfSquares = 0;
        int count = 0;
        for (int i = 0; i < heard.length; i += stride) {
            double difference = heard[i] - predicted[predictedStart + i];
            if (Double.isNaN(difference)) {
                continue;
            }
            sum += difference;
            sumOfSquares += difference * difference;
            count++;
        }
        if (count * stride < MIN_PREDICTED_SHARE * heard.length) {
            return null;
        }
        double mean = sum / count;
        if (Math.sqrt(Math.max(0, sumOfSquares / count - mean * mean)) > HOPELESS_SPREAD) {
            return null;
        }
        double offset = offsetWithoutOutliers(heard, predicted, predictedStart, stride, mean);
        double cost = 0;
        for (int i = 0; i < heard.length; i += stride) {
            double error = Math.abs(heard[i] - predicted[predictedStart + i] - offset);
            if (!Double.isNaN(error)) {
                cost += Math.min(error * error, MAX_ERROR * MAX_ERROR);
            }
        }
        return new CurveFit(Math.sqrt(cost / count), offset);
    }

    private static double offsetWithoutOutliers(double[] heard, double[] predicted, int predictedStart, int stride,
                                                double mean) {
        double offset = mean;
        for (int pass = 0; pass < OUTLIER_PASSES; pass++) {
            double sum = 0;
            int count = 0;
            for (int i = 0; i < heard.length; i += stride) {
                double difference = heard[i] - predicted[predictedStart + i];
                if (Math.abs(difference - offset) < OUTLIER_DISTANCE) {
                    sum += difference;
                    count++;
                }
            }
            if (count * stride < heard.length / 2) {
                break;
            }
            offset = sum / count;
        }
        return offset;
    }
}
