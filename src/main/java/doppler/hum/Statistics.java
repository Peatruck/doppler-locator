package doppler.hum;

import java.util.Arrays;

/** Mean and standard deviation of a set of values. */
record Statistics(double mean, double deviation) {
    static Statistics of(double[] values, double meanIfEmpty, double varianceIfEmpty) {
        double mean = Arrays.stream(values).average().orElse(meanIfEmpty);
        double variance = Arrays.stream(values).map(value -> (value - mean) * (value - mean)).average()
            .orElse(varianceIfEmpty);
        return new Statistics(mean, Math.sqrt(variance));
    }
}
