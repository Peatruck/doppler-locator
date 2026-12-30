package doppler.tone;

import doppler.audio.SmoothPath;
import doppler.audio.Spectrogram;
import java.util.Arrays;
import java.util.stream.IntStream;

/** Follows the single strongest tone through a clip that is known to have no cuts. */
public final class ToneTracer {
    /** How far into the audio, in seconds, the first value of a traced curve lies. */
    public static final double FIRST_VALUE_TIME = 0.9;

    private ToneTracer() {}

    /** Natural logarithm of the tone's pitch in Hz, once per second. */
    public static double[] trace(Spectrogram spectrogram) {
        float[][] levels = new float[spectrogram.frames()][];
        for (int frame = 0; frame < levels.length; frame++) {
            int start = frame * Spectrogram.BINS + PropellerBand.FIRST_BIN;
            levels[frame] = Arrays.copyOfRange(spectrogram.brightness(), start, start + PropellerBand.BINS);
        }
        int[] path = SmoothPath.strongest(levels, PropellerBand.MAX_BIN_STEP, PropellerBand.COST_PER_BIN).positions();
        double[] logPitchByFrame = Arrays.stream(path)
            .mapToDouble(bin -> Spectrogram.logFrequency(PropellerBand.FIRST_BIN + bin))
            .toArray();

        int perSecond = Spectrogram.FRAMES_PER_SECOND;
        int seconds = (levels.length - perSecond / 2) / perSecond;
        return IntStream.range(0, seconds)
            .mapToDouble(second -> Arrays.stream(logPitchByFrame, second * perSecond, (second + 1) * perSecond)
                .average().orElseThrow())
            .toArray();
    }
}
