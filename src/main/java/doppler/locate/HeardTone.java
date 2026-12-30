package doppler.locate;

/**
 * How one tone is explained at a possible place.
 *
 * @param tone   index of the tone
 * @param flight name of the flight that explains it, or null when none does
 * @param misfit pitch difference as a fraction
 * @param clock  Unix time at which the audio would have begun, judging by this tone. Later stretches imply later
 *               times, because cuts have removed part of the recording before them
 */
public record HeardTone(int tone, String flight, double misfit, double clock) {
    public boolean isExplained() {
        return flight != null;
    }
}
