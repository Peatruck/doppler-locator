package doppler.locate;

/**
 * The best agreement found between a tone and one flight leg at one place.
 *
 * @param misfit   pitch difference as a fraction
 * @param clock    Unix time at which the audio would have begun
 * @param logPitch natural logarithm of the engine pitch in Hz
 */
record LegFit(FlightLeg leg, double misfit, double clock, double logPitch) {
    static LegFit better(LegFit first, LegFit second) {
        if (first == null || second == null) {
            return first == null ? second : first;
        }
        return second.misfit < first.misfit ? second : first;
    }
}
