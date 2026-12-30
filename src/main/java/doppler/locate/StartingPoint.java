package doppler.locate;

/**
 * Where to start looking for a place that explains every tone.
 *
 * @param candidate a place that fits one tone
 * @param partner   a place close by that fits another tone, or null when the candidate was found from one tone alone
 */
record StartingPoint(Candidate candidate, Candidate partner) {
    static StartingPoint alone(Candidate candidate) {
        return new StartingPoint(candidate, null);
    }

    /** Whether the partner's flight was paired with the candidate to explain a tone. */
    boolean suggests(FlightLeg leg, int tone) {
        return partner != null && partner.tone() == tone && partner.leg().flight().equals(leg.flight());
    }
}
