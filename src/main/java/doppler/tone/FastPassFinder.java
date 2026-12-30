package doppler.tone;

import doppler.audio.SmoothPath;
import doppler.audio.Spectrogram;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Finds aircraft that go by fast and close. Their pitch falls too steeply to be followed from frame to frame, so
 * this compares the spectrogram with the pitch curves that such passes make.
 */
final class FastPassFinder {
    /** Speeds of the aircraft to look for, as fractions of the speed of sound. */
    private static final double[] MACH_NUMBERS = {0.10, 0.14, 0.18, 0.22, 0.26, 0.30};
    /** Seconds that the aircraft would take to fly as far as its closest distance. */
    private static final double[] CLOSEST_DISTANCES = {0.7, 1, 1.5, 2.2, 3.2, 4.5};
    /** Smallest fall in log pitch per second to look for. Slower falls can be followed from frame to frame. */
    private static final double MIN_STEEPEST_FALL = 0.055;

    /** Range in Hz of the pitch at the closest point. */
    private static final double LOWEST_PITCH = 60;
    private static final double HIGHEST_PITCH = 180;
    private static final int PITCH_STEP = 2;
    private static final int FRAME_STEP = 1;

    /** Frames compared before and after the pass: 8 s each. */
    private static final int REACH = 8 * Spectrogram.FRAMES_PER_SECOND;
    /** Frames on each side of the closest point that make up the fall itself. */
    private static final int FALL_REACH = 2 * Spectrogram.FRAMES_PER_SECOND;
    /** Frames that must be heard on each side of the fall, for a pass near the start or end of a recording. */
    private static final int MIN_FRAMES_BESIDE_FALL = 2 * Spectrogram.FRAMES_PER_SECOND;

    /** Bins on each side whose average brightness a tone is compared with. A close pass is loud at every pitch. */
    private static final int NEIGHBOURS = 60;
    private static final float MIN_CONTRAST = -1.5f;
    private static final float MAX_CONTRAST = 3;
    /** Average contrast needed during the fall. */
    private static final double MIN_FALL_CONTRAST = 1.2;
    /** Average contrast needed both before and after the fall. */
    private static final double MIN_CONTRAST_BESIDE_FALL = 0.5;
    /** Contrast beside the fall above this adds nothing, so that a steady tone cannot stand in for a fall. */
    private static final double MAX_CONTRAST_BESIDE_FALL = 1.2;
    /** How much the contrast beside the fall counts, against 1 for the fall. */
    private static final double WEIGHT_BESIDE_FALL = 0.5;

    /** Bins on each side of the matched curve in which the real tone is then traced. */
    private static final int TRACE_REACH = 15;
    private static final int MAX_TRACE_STEP = 2;

    /** Limits and repetitions when solving for the time at which a sound was made. */
    private static final double SEARCH_LIMIT = 100;
    private static final int HALVINGS = 50;

    private final Spectrogram spectrogram;
    private final float[][] contrast;

    private FastPassFinder(Spectrogram spectrogram) {
        this.spectrogram = spectrogram;
        contrast = measureContrast();
    }

    /** The bins that a tone passes through, one per frame from the first. */
    record Trace(int firstFrame, int passFrame, int[] bins) {
        int endFrame() {
            return firstFrame + bins.length;
        }
    }

    /** A curve laid on the spectrogram so that the closest point is at the given frame and bin. */
    private record Match(int[] curve, int passFrame, int passBin, double score) {}

    /** Passes that do not overlap each other, in time order. */
    static List<Trace> find(Spectrogram spectrogram) {
        return new FastPassFinder(spectrogram).find();
    }

    private float[][] measureContrast() {
        int bins = Spectrogram.BINS;
        float[][] result = new float[spectrogram.frames()][bins];
        double[] runningTotal = new double[bins + 1];
        for (int frame = 0; frame < result.length; frame++) {
            for (int bin = 0; bin < bins; bin++) {
                runningTotal[bin + 1] = runningTotal[bin] + spectrogram.brightness(frame, bin);
            }
            for (int bin = 0; bin < bins; bin++) {
                int from = Math.max(0, bin - NEIGHBOURS);
                int to = Math.min(bins, bin + NEIGHBOURS + 1);
                double surroundings = (runningTotal[to] - runningTotal[from]) / (to - from);
                float difference = (float) (spectrogram.brightness(frame, bin) - surroundings);
                result[frame][bin] = Math.clamp(difference, MIN_CONTRAST, MAX_CONTRAST);
            }
        }
        return result;
    }

    private List<Trace> find() {
        List<Match> matches = new ArrayList<>();
        for (double machNumber : MACH_NUMBERS) {
            for (double closestDistance : CLOSEST_DISTANCES) {
                if (machNumber / closestDistance >= MIN_STEEPEST_FALL) {
                    addMatches(pitchCurve(machNumber, closestDistance), matches);
                }
            }
        }
        matches.sort(Comparator.comparingDouble(Match::score).reversed());
        List<Trace> traces = new ArrayList<>();
        for (Match match : matches) {
            if (traces.stream().noneMatch(trace -> Math.abs(trace.passFrame() - match.passFrame()) <= 2 * REACH)) {
                traces.add(trace(match));
            }
        }
        traces.sort(Comparator.comparingInt(Trace::firstFrame));
        return traces;
    }

    /**
     * Bins above or below the pitch at the closest point, for each frame within reach of the pass.
     *
     * @param closestDistance in seconds of the aircraft's flight
     */
    private static int[] pitchCurve(double machNumber, double closestDistance) {
        int[] curve = new int[2 * REACH + 1];
        double heardAtClosest = machNumber * closestDistance;
        for (int i = 0; i < curve.length; i++) {
            double heard = heardAtClosest + (i - REACH) * Spectrogram.FRAME_INTERVAL;
            double made = timeMade(heard, machNumber, closestDistance);
            double recedingMachNumber = machNumber * made / Math.hypot(made, closestDistance);
            curve[i] = (int) Math.round(-Math.log(1 + recedingMachNumber) / Spectrogram.LOG_FREQUENCY_STEP);
        }
        return curve;
    }

    /** When the sound heard at a given time left the aircraft. Both are in seconds after it was closest. */
    private static double timeMade(double heard, double machNumber, double closestDistance) {
        double low = -SEARCH_LIMIT;
        double high = SEARCH_LIMIT;
        for (int i = 0; i < HALVINGS; i++) {
            double middle = (low + high) / 2;
            if (middle + machNumber * Math.hypot(middle, closestDistance) < heard) {
                low = middle;
            } else {
                high = middle;
            }
        }
        return low;
    }

    private void addMatches(int[] curve, List<Match> matches) {
        int lowestBin = (int) Spectrogram.binPosition(LOWEST_PITCH);
        int highestBin = (int) Spectrogram.binPosition(HIGHEST_PITCH);
        int margin = FALL_REACH + MIN_FRAMES_BESIDE_FALL;
        for (int passFrame = margin; passFrame < contrast.length - margin; passFrame += FRAME_STEP) {
            for (int passBin = lowestBin; passBin <= highestBin; passBin += PITCH_STEP) {
                double during = meanContrast(curve, passFrame, passBin, -FALL_REACH, FALL_REACH);
                if (during < MIN_FALL_CONTRAST) {
                    continue;
                }
                double beside = Math.min(
                    meanContrast(curve, passFrame, passBin, -REACH, -FALL_REACH - 1),
                    meanContrast(curve, passFrame, passBin, FALL_REACH + 1, REACH));
                if (beside >= MIN_CONTRAST_BESIDE_FALL) {
                    double score = during + WEIGHT_BESIDE_FALL * Math.min(beside, MAX_CONTRAST_BESIDE_FALL);
                    matches.add(new Match(curve, passFrame, passBin, score));
                }
            }
        }
    }

    /** Average along part of a curve, given in frames after the pass, leaving out what is beyond the recording. */
    private double meanContrast(int[] curve, int passFrame, int passBin, int from, int to) {
        int first = Math.max(from, -passFrame);
        int last = Math.min(to, contrast.length - 1 - passFrame);
        double sum = 0;
        for (int offset = first; offset <= last; offset++) {
            sum += contrast[passFrame + offset][passBin + curve[REACH + offset]];
        }
        return sum / (last - first + 1);
    }

    /** Follows the real tone near the matched curve, so that the pitch is measured and not assumed. */
    private Trace trace(Match match) {
        int firstFrame = Math.max(0, match.passFrame() - REACH);
        int endFrame = Math.min(contrast.length, match.passFrame() + REACH + 1);
        float[][] nearCurve = new float[endFrame - firstFrame][2 * TRACE_REACH + 1];
        int[] bins = new int[nearCurve.length];
        for (int i = 0; i < bins.length; i++) {
            int frame = firstFrame + i;
            bins[i] = match.passBin() + match.curve()[REACH + frame - match.passFrame()] - TRACE_REACH;
            System.arraycopy(contrast[frame], bins[i], nearCurve[i], 0, nearCurve[i].length);
        }
        int[] positions = SmoothPath.strongest(nearCurve, MAX_TRACE_STEP, PropellerBand.COST_PER_BIN).positions();
        for (int i = 0; i < bins.length; i++) {
            bins[i] += positions[i];
        }
        return new Trace(firstFrame, match.passFrame(), bins);
    }
}
