package doppler.tone;

import doppler.audio.AudioSettings;
import doppler.audio.SmoothPath;
import doppler.audio.Spectrogram;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

/** Finds aircraft tones, counts Doppler passes, and spots places where the recording seems to have been cut. */
public final class ToneScanner {
    /** Brightness lost when the path jumps to an unrelated pitch, as when one aircraft fades and another takes over. */
    private static final float JUMP_COST = 14;
    /** Extra cost by the square of the movement, since real passes rarely exceed 2 bins per frame. */
    private static final float COST_PER_SQUARED_BIN = 0.08f;

    /** Average clarity above which a tone is present. */
    private static final double MIN_CLARITY = 2.6;
    /** Frames averaged to each side when judging whether a tone is present. */
    private static final int CLARITY_REACH = 10;
    private static final double SMALLEST_VARIANCE = 1e-9;

    /** Longest gap in a tone, in seconds, that may be bridged. */
    private static final double MAX_BRIDGED_GAP = 30;
    private static final int MIN_TONE_SECONDS = 20;

    /** Frames of steady tone needed on both sides of a jump in pitch before it counts as a cut. */
    private static final int STEADY_FRAMES = 12;
    private static final int MAX_STEADY_BIN_STEP = 4;
    /** Frames beside a jump in which both tones prove nothing, since an edit may fade one clip into the next. */
    private static final int CROSSFADE_FRAMES = 6 * Spectrogram.FRAMES_PER_SECOND;
    /** Frames after those in which both tones must be heard to show that the recording runs on. */
    private static final int OVERLAP_FRAMES = 5 * Spectrogram.FRAMES_PER_SECOND;
    /** Average clarity above which the weaker of two overlapping tones is heard. */
    private static final double MIN_OVERLAP_CLARITY = 1.9;
    private static final int MAX_OVERLAP_BIN_STEP = 2;
    /** Bins on each side of the path that its own tone brightens, where no second tone can be told apart from it. */
    private static final int TONE_REACH = 12;
    /** Clarity that keeps a tone from being followed through a bin. */
    private static final float FORBIDDEN = -1000;
    /** Cuts closer together than this many seconds are the same cut. */
    private static final double MIN_SECONDS_BETWEEN_CUTS = 4;

    private final float[] samples;
    private final Spectrogram spectrogram;
    private final int frames;
    /** The followed tone's bin in each frame, counted from the bottom of the propeller band. */
    private final int[] path;
    /** How many standard deviations the followed tone stands above the rest of the band in each frame. */
    private final double[] clarity;
    /** Mean and standard deviation of the brightness across the band in each frame. */
    private final double[] bandMean;
    private final double[] bandDeviation;
    private final boolean[] audible;

    private ToneScanner(float[] samples) {
        this.samples = samples;
        spectrogram = new Spectrogram(samples);
        frames = spectrogram.frames();
        path = followStrongestTones();
        bandMean = new double[frames];
        bandDeviation = new double[frames];
        measureBand();
        clarity = IntStream.range(0, frames).mapToDouble(frame -> clarityAt(frame, path[frame])).toArray();
        audible = findAudibleFrames();
        bridgeShortGaps();
    }

    public static ScanResult scan(float[] samples) {
        ToneScanner scanner = new ToneScanner(samples);
        List<Double> cuts = scanner.findCuts();
        return new ScanResult(samples.length / (double) AudioSettings.SAMPLE_RATE, scanner.findTones(cuts), cuts);
    }

    private float brightness(int frame, int bandBin) {
        return spectrogram.brightness(frame, PropellerBand.FIRST_BIN + bandBin);
    }

    /** Like {@link SmoothPath}, but the path may also jump anywhere at a price. */
    private int[] followStrongestTones() {
        int bins = PropellerBand.BINS;
        float[] bestTotals = new float[bins];
        int[][] previousBin = new int[frames][bins];
        for (int frame = 0; frame < frames; frame++) {
            int strongest = SmoothPath.indexOfMaximum(bestTotals);
            float[] totals = new float[bins];
            for (int bin = 0; bin < bins; bin++) {
                float bestTotal = bestTotals[strongest] - JUMP_COST;
                int bestSource = strongest;
                int lowestStep = Math.max(-PropellerBand.MAX_BIN_STEP, -bin);
                int highestStep = Math.min(PropellerBand.MAX_BIN_STEP, bins - 1 - bin);
                for (int step = lowestStep; step <= highestStep; step++) {
                    float total = bestTotals[bin + step]
                        - PropellerBand.COST_PER_BIN * Math.abs(step) - COST_PER_SQUARED_BIN * step * step;
                    if (total > bestTotal) {
                        bestTotal = total;
                        bestSource = bin + step;
                    }
                }
                previousBin[frame][bin] = bestSource;
                totals[bin] = bestTotal + brightness(frame, bin);
            }
            bestTotals = totals;
        }
        int[] followed = new int[frames];
        int bin = SmoothPath.indexOfMaximum(bestTotals);
        for (int frame = frames - 1; frame >= 0; frame--) {
            followed[frame] = bin;
            bin = previousBin[frame][bin];
        }
        return followed;
    }

    private void measureBand() {
        for (int frame = 0; frame < frames; frame++) {
            double sum = 0;
            double sumOfSquares = 0;
            for (int bin = 0; bin < PropellerBand.BINS; bin++) {
                double value = brightness(frame, bin);
                sum += value;
                sumOfSquares += value * value;
            }
            double mean = sum / PropellerBand.BINS;
            bandMean[frame] = mean;
            bandDeviation[frame] = Math.sqrt(sumOfSquares / PropellerBand.BINS - mean * mean + SMALLEST_VARIANCE);
        }
    }

    private double clarityAt(int frame, int bandBin) {
        return (brightness(frame, bandBin) - bandMean[frame]) / bandDeviation[frame];
    }

    private boolean[] findAudibleFrames() {
        boolean[] result = new boolean[frames];
        for (int frame = 0; frame < frames; frame++) {
            int from = Math.max(0, frame - CLARITY_REACH);
            int to = Math.min(frames - 1, frame + CLARITY_REACH);
            double sum = 0;
            for (int i = from; i <= to; i++) {
                sum += clarity[i];
            }
            result[frame] = sum / (to - from + 1) > MIN_CLARITY;
        }
        return result;
    }

    /** A close pass is loud at every frequency, which hides the tone for a while. Bridges that if the path holds. */
    private void bridgeShortGaps() {
        for (int frame = 1; frame < frames; frame++) {
            if (audible[frame] || !audible[frame - 1]) {
                continue;
            }
            int end = frame;
            while (end < frames && !audible[end] && !jumpsAt(end)) {
                end++;
            }
            boolean toneReturns = end < frames && audible[end] && !jumpsAt(end);
            if (toneReturns && end - frame <= MAX_BRIDGED_GAP / Spectrogram.FRAME_INTERVAL) {
                Arrays.fill(audible, frame, end, true);
            }
        }
    }

    /** Whether the path leaves its previous pitch for an unrelated one at this frame. */
    private boolean jumpsAt(int frame) {
        return binStep(frame) > PropellerBand.MAX_BIN_STEP;
    }

    private int binStep(int frame) {
        return Math.abs(path[frame] - path[frame - 1]);
    }

    private List<Double> findCuts() {
        List<Double> cuts = new ArrayList<>(BackgroundStepDetector.find(samples));
        for (int frame = STEADY_FRAMES + 1; frame < frames - STEADY_FRAMES; frame++) {
            // A clear tone that changes pitch instantly on both sides of one moment means missing time, unless both
            // tones are heard long before and after it. Then the path has only moved to another aircraft.
            if (jumpsAt(frame) && isSteady(frame - STEADY_FRAMES, frame) && isSteady(frame, frame + STEADY_FRAMES)
                && !isSwitchOfAircraft(frame)) {
                double time = Spectrogram.frameTime(frame);
                if (cuts.stream().noneMatch(cut -> Math.abs(cut - time) < MIN_SECONDS_BETWEEN_CUTS)) {
                    cuts.add(time);
                }
            }
        }
        Collections.sort(cuts);
        return cuts;
    }

    /** Whether one clear tone lasts from a frame up to, but not including, another. */
    private boolean isSteady(int from, int to) {
        double meanClarity = 0;
        for (int frame = from; frame < to; frame++) {
            if (!audible[frame] || frame > from && binStep(frame) > MAX_STEADY_BIN_STEP) {
                return false;
            }
            meanClarity += clarity[frame] / (to - from);
        }
        return meanClarity > MIN_CLARITY;
    }

    /**
     * Whether the tones on both sides of a jump go on beyond it. Both must, because overlooking a real cut rules out
     * the right place, while a false cut only lets in more wrong ones.
     */
    private boolean isSwitchOfAircraft(int jump) {
        return clarityBeyondJump(jump - 1, 1) > MIN_OVERLAP_CLARITY
            && clarityBeyondJump(jump, -1) > MIN_OVERLAP_CLARITY;
    }

    /**
     * Follows a tone past a jump, where the path has left it, and gives its average clarity there.
     *
     * @param lastFrame the path's last frame on the tone, right beside the jump
     * @param direction 1 to follow the tone forwards in time, or -1 for backwards
     * @return the clarity, or 0 when the recording ends too soon to tell
     */
    private double clarityBeyondJump(int lastFrame, int direction) {
        int length = CROSSFADE_FRAMES + OVERLAP_FRAMES;
        int farthestFrame = lastFrame + direction * length;
        if (farthestFrame < 0 || farthestFrame >= frames) {
            return 0;
        }
        float[][] levels = new float[length][PropellerBand.BINS];
        for (int i = 0; i < length; i++) {
            int distance = i + 1;
            int frame = lastFrame + direction * distance;
            for (int bin = 0; bin < PropellerBand.BINS; bin++) {
                boolean isReachable = Math.abs(bin - path[lastFrame]) <= MAX_OVERLAP_BIN_STEP * distance;
                boolean isOnPath = Math.abs(bin - path[frame]) <= TONE_REACH;
                levels[i][bin] = isReachable && !isOnPath ? (float) clarityAt(frame, bin) : FORBIDDEN;
            }
        }
        int[] tone = SmoothPath.strongest(levels, MAX_OVERLAP_BIN_STEP, PropellerBand.COST_PER_BIN).positions();
        return IntStream.range(CROSSFADE_FRAMES, length).mapToDouble(i -> levels[i][tone[i]]).average().orElseThrow();
    }

    private List<Tone> findTones(List<Double> cuts) {
        List<Tone> tones = new ArrayList<>();
        int frame = 0;
        while (frame < frames) {
            if (!audible[frame]) {
                frame++;
                continue;
            }
            int stretch = stretchAt(frame, cuts);
            int end = frame + 1;
            while (end < frames && audible[end] && !jumpsAt(end) && stretchAt(end, cuts) == stretch) {
                end++;
            }
            int seconds = (end - frame) / Spectrogram.FRAMES_PER_SECOND;
            if (seconds >= MIN_TONE_SECONDS) {
                tones.add(toTone(frame, seconds, stretch));
            }
            frame = end;
        }
        return tones;
    }

    private static int stretchAt(int frame, List<Double> cuts) {
        double time = Spectrogram.frameTime(frame);
        return (int) cuts.stream().filter(cut -> cut <= time).count();
    }

    private Tone toTone(int firstFrame, int seconds, int stretch) {
        int perSecond = Spectrogram.FRAMES_PER_SECOND;
        double[] logPitch = new double[seconds];
        for (int i = 0; i < seconds * perSecond; i++) {
            int bin = PropellerBand.FIRST_BIN + path[firstFrame + i];
            logPitch[i / perSecond] += Spectrogram.logFrequency(bin) / perSecond;
        }
        // Each value averages one second of frames, so it belongs to the middle of them.
        double start = Spectrogram.frameTime(firstFrame) + (perSecond - 1) / 2.0 * Spectrogram.FRAME_INTERVAL;
        return new Tone(start, logPitch, stretch, PassDetector.find(logPitch, start));
    }
}
