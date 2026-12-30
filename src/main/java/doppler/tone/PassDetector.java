package doppler.tone;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Finds steep, sustained falls in pitch, as an aircraft makes when it goes by. */
public final class PassDetector {
    /** Smallest fall, as a fraction of the pitch, that counts as a pass. */
    private static final double MIN_DROP = 0.06;
    /** Shortest fall, in seconds, that counts as a pass. */
    private static final int MIN_SECONDS = 6;
    /** Smallest fall in log pitch over two seconds that is worth examining. */
    private static final double MIN_FALL_OVER_TWO_SECONDS = 0.003;
    /** Values averaged to each side when smoothing the curve. */
    private static final int SMOOTHING_REACH = 2;
    /** Rise in log pitch from one second to the next that may be only noise within a fall. */
    private static final double TOLERATED_RISE = 0.0002;
    /** Seconds to look ahead when deciding whether a rise only interrupts a fall. */
    private static final int LOOK_AHEAD = 3;

    private final double[] logPitch;
    /** Seconds that already belong to a fall. */
    private final boolean[] used;

    private PassDetector(double[] logPitch) {
        this.logPitch = logPitch;
        used = new boolean[logPitch.length];
    }

    /**
     * Passes in time order.
     *
     * @param logPitch natural logarithm of pitch, once per second
     * @param start    seconds into the audio of the first value
     */
    public static List<Pass> find(double[] logPitch, double start) {
        return new PassDetector(smooth(logPitch)).find(start);
    }

    private static double[] smooth(double[] values) {
        double[] smoothed = new double[values.length];
        for (int i = 0; i < values.length; i++) {
            int from = Math.max(0, i - SMOOTHING_REACH);
            int to = Math.min(values.length - 1, i + SMOOTHING_REACH);
            for (int j = from; j <= to; j++) {
                smoothed[i] += values[j] / (to - from + 1);
            }
        }
        return smoothed;
    }

    private List<Pass> find(double start) {
        List<Pass> passes = new ArrayList<>();
        int steepest = steepestUnused();
        while (steepest >= 0 && changeAround(steepest) <= -MIN_FALL_OVER_TWO_SECONDS) {
            int from = startOfFall(steepest);
            int to = endOfFall(steepest);
            for (int i = from; i <= to; i++) {
                used[i] = true;
            }
            double drop = 1 - Math.exp(logPitch[to] - logPitch[from]);
            if (drop >= MIN_DROP && to - from >= MIN_SECONDS) {
                passes.add(new Pass(start + steepest, drop, -changeAround(steepest) / 2));
            }
            steepest = steepestUnused();
        }
        passes.sort(Comparator.comparingDouble(Pass::time));
        return passes;
    }

    /** The second, not yet part of a fall, at which pitch falls fastest, or -1 when none are left. */
    private int steepestUnused() {
        int steepest = -1;
        for (int i = 1; i < logPitch.length - 1; i++) {
            if (!used[i] && (steepest < 0 || changeAround(i) < changeAround(steepest))) {
                steepest = i;
            }
        }
        return steepest;
    }

    /** Change over the two seconds centred on an index. */
    private double changeAround(int index) {
        return logPitch[index + 1] - logPitch[index - 1];
    }

    private int startOfFall(int index) {
        while (index > 0 && !used[index - 1]
            && (logPitch[index - 1] > logPitch[index] - TOLERATED_RISE
                || index > LOOK_AHEAD && logPitch[index - LOOK_AHEAD] > logPitch[index])) {
            index--;
        }
        return index;
    }

    private int endOfFall(int index) {
        int last = logPitch.length - 1;
        while (index < last && !used[index + 1]
            && (logPitch[index + 1] < logPitch[index] + TOLERATED_RISE
                || index < last - LOOK_AHEAD && logPitch[index + LOOK_AHEAD] < logPitch[index])) {
            index++;
        }
        return index;
    }
}
