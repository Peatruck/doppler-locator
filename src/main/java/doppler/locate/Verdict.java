package doppler.locate;

import java.util.List;

/** How far the places found can be trusted. */
public enum Verdict {
    STRONG, SEVERAL, NONE, NOT_SEARCHED;

    /** Above this misfit no flight really explains the sound. */
    private static final double MAX_USABLE_MISFIT = 0.0070;
    /**
     * A strong match must fit this well and beat every other place by this much evidence. Chosen from simulated clips:
     * when the aircraft was missing from the data, the best wrong place led by up to 13, but then its misfit
     * was 0.67%.
     */
    public static final double MAX_STRONG_MISFIT = 0.0050;
    private static final double MIN_STRONG_LEAD = 10;
    /**
     * Places closer than this many metres are the same answer. A strong match can be wrong by this much. In simulated
     * clips, equally good places were found from about 1000 m apart.
     */
    private static final double SAME_ANSWER_DISTANCE = 800;

    /** Judges the places, given best first. */
    public static Verdict of(List<Place> places) {
        if (places.isEmpty() || places.get(0).misfit() > MAX_USABLE_MISFIT) {
            return NONE;
        }
        boolean fitsWell = places.get(0).misfit() <= MAX_STRONG_MISFIT;
        return fitsWell && lead(places) >= MIN_STRONG_LEAD ? STRONG : SEVERAL;
    }

    /** How far the evidence for the best place is ahead of the next, counting its neighbours as the same answer. */
    private static double lead(List<Place> places) {
        Place best = places.get(0);
        double next = places.stream()
            .filter(place -> place.point().distanceTo(best.point()) > SAME_ANSWER_DISTANCE)
            .mapToDouble(Place::evidence)
            .max().orElse(Double.NEGATIVE_INFINITY);
        return best.evidence() - next;
    }
}
