package doppler.locate;

import doppler.geo.GeoPoint;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One place tested against every tone.
 *
 * @param start       Unix time of the recording's first sample
 * @param cost        sum over all seconds of tone of the squared misfit
 * @param tones       how each tone is explained, by index
 * @param anchor      index of the tone from which all the others are timed
 * @param anchorClock Unix time at which the audio would have begun, judging by the anchor's stretch
 */
record Trial(GeoPoint place, double start, double cost, List<HeardTone> tones, int anchor, double anchorClock) {
    /** The clock of every explained tone, by index. */
    Map<Integer, Double> knownClocks() {
        Map<Integer, Double> clocks = new HashMap<>();
        for (HeardTone tone : tones) {
            if (tone.isExplained()) {
                clocks.put(tone.tone(), tone.clock());
            }
        }
        return clocks;
    }
}
