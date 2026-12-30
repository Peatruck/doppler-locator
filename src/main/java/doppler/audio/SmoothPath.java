package doppler.audio;

/**
 * The strongest path through a sequence of frames that never changes position quickly.
 *
 * @param positions the path's position in each frame
 * @param meanLevel average level along the path
 */
public record SmoothPath(int[] positions, double meanLevel) {
    /**
     * Finds the path with the greatest total level, less a cost for moving (the Viterbi algorithm).
     *
     * @param levels      indexed by frame, then by position
     * @param maxStep     furthest the path may move between frames
     * @param costPerStep level lost for each position moved
     */
    public static SmoothPath strongest(float[][] levels, int maxStep, float costPerStep) {
        int width = levels[0].length;
        float[] bestTotals = levels[0].clone();
        byte[][] stepsBack = new byte[levels.length][width];
        for (int frame = 1; frame < levels.length; frame++) {
            float[] totals = new float[width];
            for (int position = 0; position < width; position++) {
                float bestTotal = Float.NEGATIVE_INFINITY;
                for (int step = -maxStep; step <= maxStep; step++) {
                    if (position + step < 0 || position + step >= width) {
                        continue;
                    }
                    float total = bestTotals[position + step] - costPerStep * Math.abs(step);
                    if (total > bestTotal) {
                        bestTotal = total;
                        stepsBack[frame][position] = (byte) step;
                    }
                }
                totals[position] = bestTotal + levels[frame][position];
            }
            bestTotals = totals;
        }

        int position = indexOfMaximum(bestTotals);
        int[] positions = new int[levels.length];
        double sum = 0;
        for (int frame = levels.length - 1; frame >= 0; frame--) {
            positions[frame] = position;
            sum += levels[frame][position];
            position += stepsBack[frame][position];
        }
        return new SmoothPath(positions, sum / levels.length);
    }

    /** Index of the greatest value, or of the first of them when several are equal. */
    public static int indexOfMaximum(float[] values) {
        int best = 0;
        for (int i = 1; i < values.length; i++) {
            if (values[i] > values[best]) {
                best = i;
            }
        }
        return best;
    }
}
