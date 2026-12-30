package doppler.locate;

import doppler.geo.GeoPoint;
import doppler.tone.Tone;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * Judges how well one place explains every tone at once. Within a stretch of the recording the clock is fixed.
 * Between stretches a cut can only have removed time.
 */
final class PlaceEvaluator {
    /** Misfit given to a tone that no known flight explains. */
    private static final double UNEXPLAINED_MISFIT = 0.013;

    /** Seconds between the values compared: normally, and when searching a long time for the first time. */
    private static final int FINE_STEP = 2;
    private static final int COARSE_STEP = 4;
    /** Seconds to look around a clock that is already known from this tone, or from another in the same stretch. */
    private static final int KNOWN_CLOCK_REACH = 6;
    private static final int SAME_STRETCH_REACH = 2;
    private static final int AFTER_COARSE_REACH = 4;
    /** Seconds by which clocks may disagree within a stretch, and by which a cut may seem to have added time. */
    private static final double MAX_CLOCK_DISAGREEMENT = 3;
    private static final double MAX_ADDED_TIME = 5;
    /** Seconds by which a search across a cut starts early. */
    private static final double SEARCH_OVERLAP = 4;

    private final List<Tone> tones;
    private final ToneFitter fitter;

    PlaceEvaluator(List<Tone> tones, ToneFitter fitter) {
        this.tones = tones;
        this.fitter = fitter;
    }

    /**
     * What is known about the clock when a tone is examined.
     *
     * @param clock       Unix time at which the audio began, judging by the tones already examined
     * @param isConfirmed whether a flight has already been found for one of those tones
     * @param acrossCut   whether a cut lies between them and this tone
     * @param isEarlier   whether this tone comes before the anchor's stretch
     */
    private record ClockEstimate(double clock, boolean isConfirmed, boolean acrossCut, boolean isEarlier) {
        boolean allows(double fittedClock) {
            double change = fittedClock - clock;
            if (acrossCut) {
                return (isEarlier ? -change : change) >= -MAX_ADDED_TIME;
            }
            return !isConfirmed || Math.abs(change) <= MAX_CLOCK_DISAGREEMENT;
        }
    }

    /**
     * Tests one place.
     *
     * @param anchor      index of the tone to start from
     * @param anchorClock Unix time at which the audio began, judging by the anchor's stretch
     * @param anchorReach seconds by which that may be wrong
     * @param knownClocks clocks found for tones at a place close by, by index, which save searching for them again
     * @param legsByTone  flight legs that may explain each tone
     */
    Trial evaluate(GeoPoint place, int anchor, double anchorClock, int anchorReach, Map<Integer, Double> knownClocks,
                   List<List<FlightLeg>> legsByTone) {
        HeardTone[] heard = new HeardTone[tones.size()];
        int homeStretch = tones.get(anchor).stretch();
        double homeClock = anchorClock;
        int stretch = homeStretch;
        double clock = anchorClock;
        boolean isConfirmed = false;
        double cost = 0;
        for (int index : outwardsFrom(anchor)) {
            Tone tone = tones.get(index);
            boolean isEarlier = tone.stretch() < homeStretch;
            if (isEarlier && stretch >= homeStretch) {
                // The later stretches are done, so go back to the anchor and work towards the beginning.
                stretch = homeStretch;
                clock = homeClock;
            }
            ClockEstimate estimate = new ClockEstimate(clock, isConfirmed, tone.stretch() != stretch, isEarlier);
            LegFit best = bestFit(tone, place, legsByTone.get(index), estimate, knownClocks.get(index), anchorReach);
            if (best != null && best.misfit() < UNEXPLAINED_MISFIT) {
                heard[index] = new HeardTone(index, best.leg().flight(), best.misfit(), best.clock());
                if (estimate.acrossCut || !isConfirmed) {
                    clock = best.clock();
                }
                stretch = tone.stretch();
                isConfirmed = true;
                if (stretch == homeStretch) {
                    homeClock = clock;
                }
            } else {
                heard[index] = new HeardTone(index, null, UNEXPLAINED_MISFIT, clock);
            }
            cost += heard[index].misfit() * heard[index].misfit() * tone.seconds();
        }
        double start = Arrays.stream(heard).filter(HeardTone::isExplained).mapToDouble(HeardTone::clock).findFirst()
            .orElse(homeClock);
        return new Trial(place, start, cost, List.of(heard), anchor, homeClock);
    }

    /**
     * Tone indexes in the order to examine them: the anchor's stretch, then later ones, then earlier ones, each time
     * moving away from the anchor. Within a stretch the longest tone, the surest guide, sets the clock.
     */
    private int[] outwardsFrom(int anchor) {
        int homeStretch = tones.get(anchor).stretch();
        Comparator<Integer> order = Comparator
            .<Integer, Boolean>comparing(index -> tones.get(index).stretch() < homeStretch)
            .thenComparing(index -> Math.abs(tones.get(index).stretch() - homeStretch))
            .thenComparing(index -> index != anchor)
            .thenComparing(index -> -tones.get(index).seconds());
        return IntStream.range(0, tones.size()).boxed().sorted(order).mapToInt(Integer::intValue).toArray();
    }

    private LegFit bestFit(Tone tone, GeoPoint place, List<FlightLeg> legs, ClockEstimate estimate, Double knownClock,
                           int anchorReach) {
        return legs.stream()
            .map(leg -> fit(leg, tone, place, estimate, knownClock, anchorReach))
            .filter(Objects::nonNull)
            .filter(fit -> estimate.allows(fit.clock()))
            .reduce(LegFit::better)
            .orElse(null);
    }

    private LegFit fit(FlightLeg leg, Tone tone, GeoPoint place, ClockEstimate estimate, Double knownClock,
                       int anchorReach) {
        if (knownClock != null) {
            return fitter.fit(leg, tone, place, knownClock, KNOWN_CLOCK_REACH, FINE_STEP);
        }
        double clock = estimate.clock;
        if (!estimate.acrossCut) {
            int reach = estimate.isConfirmed ? SAME_STRETCH_REACH : anchorReach;
            return fitter.fit(leg, tone, place, clock, reach, FINE_STEP);
        }
        return estimate.isEarlier
            ? fitBetween(leg, tone, place, clock - PlaceSearch.MAX_CUT_SECONDS, clock + SEARCH_OVERLAP)
            : fitBetween(leg, tone, place, clock - SEARCH_OVERLAP, clock + PlaceSearch.MAX_CUT_SECONDS);
    }

    /** Looks for the tone with the audio beginning at any time between two. */
    private LegFit fitBetween(FlightLeg leg, Tone tone, GeoPoint place, double earliest, double latest) {
        double from = Math.max(earliest, leg.from() - tone.end());
        double to = Math.min(latest, leg.to() - tone.start());
        if (to <= from) {
            return null;
        }
        int reach = (int) Math.ceil((to - from) / 2 / COARSE_STEP) * COARSE_STEP;
        LegFit rough = fitter.fit(leg, tone, place, (from + to) / 2, reach, COARSE_STEP);
        return rough == null ? null : fitter.fit(leg, tone, place, rough.clock(), AFTER_COARSE_REACH, FINE_STEP);
    }
}
