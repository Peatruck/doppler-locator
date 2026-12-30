package doppler.tone;

import java.util.List;

/**
 * What was heard in a recording.
 *
 * @param seconds length of the recording
 * @param cuts    seconds at which the recording appears to have been edited, in order
 */
public record ScanResult(double seconds, List<Tone> tones, List<Double> cuts) {
    public int passCount() {
        return tones.stream().mapToInt(tone -> tone.passes().size()).sum();
    }
}
