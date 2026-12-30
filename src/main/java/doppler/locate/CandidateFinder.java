package doppler.locate;

import doppler.flight.AircraftState;
import doppler.geo.EnuPoint;
import doppler.geo.GeoPoint;
import doppler.geo.Terrain;
import doppler.search.CurveFit;
import doppler.search.GridStep;
import doppler.tone.Pass;
import doppler.tone.Tone;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.IntStream;

/**
 * Lays points either side of a flight at the distances that fit how fast the pitch fell, and keeps those where the
 * flight would have made the whole tone.
 */
final class CandidateFinder {
    /** Only the steepest passes of a tone are used to place points. */
    private static final int PASSES_USED = 2;

    /** Metres flown between points, and the slowest speed assumed when working out how long that takes. */
    private static final double POINT_SPACING = 200;
    private static final double MIN_SPEED_FOR_SPACING = 20;
    /** Seconds to skip ahead where there is no flight data. */
    private static final double DATA_GAP_STEP = 5;
    /** Ground speeds, in metres per second, of aircraft that make propeller tones in flight. */
    private static final double MIN_SPEED = 15;
    private static final double MAX_SPEED = 190;
    /** Slant ranges tried, in metres, each about 1.4 times the last. */
    private static final double[] SLANT_RANGES = {250, 350, 500, 700, 1000, 1400, 2000, 2800, 4000, 5600, 8000};
    /** The predicted slope must be within this factor of the heard one, either way. */
    private static final double MAX_SLOPE_RATIO = 2;
    /** The aircraft's turn is measured from this many seconds before a point to the same after it. */
    private static final double TURN_REACH = 2;

    /** Seconds of tone compared to each side of the pass, and between the values used. */
    private static final int EXCERPT_REACH = 24;
    private static final int EXCERPT_STEP = 4;
    /** The excerpt may move by this many of its steps, either way. */
    private static final int EXCERPT_SHIFTS = 2;
    private static final double MAX_EXCERPT_MISFIT = 0.016;
    private static final double MAX_TONE_MISFIT = 0.017;
    /** The whole tone is compared at about this many places along it, no closer or further apart than the limits. */
    private static final int WHOLE_TONE_VALUES = 12;
    private static final int MIN_WHOLE_TONE_STEP = 2;
    private static final int MAX_WHOLE_TONE_STEP = 8;

    /** Seconds outside the search window allowed for rough points, and for polished ones. */
    private static final double ROUGH_CLOCK_MARGIN = 10;
    static final double CLOCK_MARGIN = 5;

    private static final int POLISH_STEP = 4;
    private static final int FIRST_POLISH_REACH = 12;
    private static final int POLISH_REACH = 8;
    private static final double LARGEST_POLISH_MOVE = 400;
    private static final double SMALLEST_POLISH_MOVE = 50;
    private static final int MAX_MOVES_PER_STEP = 6;

    /** Squares used by {@link #distinct}: about 2 km. */
    private static final double SQUARES_PER_DEGREE_LATITUDE = 55;
    private static final double SQUARES_PER_DEGREE_LONGITUDE = 33;

    private final List<Tone> tones;
    private final ToneFitter fitter;
    private final SearchWindow window;
    private final LongAdder pointsTried = new LongAdder();

    CandidateFinder(List<Tone> tones, ToneFitter fitter, SearchWindow window) {
        this.tones = tones;
        this.fitter = fitter;
        this.window = window;
    }

    long pointsTried() {
        return pointsTried.sum();
    }

    /** All the points beside one leg that could explain one tone. */
    List<Candidate> find(FlightLeg leg, int toneIndex) {
        List<Candidate> candidates = new ArrayList<>();
        tones.get(toneIndex).passes().stream()
            .sorted(Comparator.comparingDouble(Pass::slope).reversed())
            .limit(PASSES_USED)
            .forEach(pass -> new PassSearch(leg, toneIndex, pass, candidates).run());
        return candidates;
    }

    /**
     * The latest time at which the audio could have begun, judging by one tone. Cuts make later stretches seem later.
     */
    private double latestClock(int tone) {
        boolean inFirstStretch = tones.get(tone).stretch() == tones.get(0).stretch();
        return inFirstStretch ? window.to() : window.to() + PlaceSearch.MAX_CUT_SECONDS;
    }

    private boolean isClockPossible(double clock, int tone, double margin) {
        return clock >= window.from() - margin && clock <= latestClock(tone) + margin;
    }

    /** Lays points along one leg for one pass. */
    private final class PassSearch {
        private final FlightLeg leg;
        private final int toneIndex;
        private final Tone tone;
        private final Pass pass;
        private final List<Candidate> found;
        /** The part of the tone around the pass, one value every few seconds. */
        private final double[] excerpt;
        /** Seconds from the start of the tone to the first value of the excerpt. */
        private final int excerptStart;

        private final AircraftState aircraft = new AircraftState();
        private final AircraftState before = new AircraftState();
        private final AircraftState after = new AircraftState();
        private final AircraftState emission = new AircraftState();
        private final double[] predicted;

        PassSearch(FlightLeg leg, int toneIndex, Pass pass, List<Candidate> found) {
            this.leg = leg;
            this.toneIndex = toneIndex;
            this.pass = pass;
            this.found = found;
            tone = tones.get(toneIndex);
            int middle = (int) (pass.time() - tone.start());
            excerptStart = Math.max(0, middle - EXCERPT_REACH);
            int excerptEnd = Math.min(tone.seconds() - 1, middle + EXCERPT_REACH);
            excerpt = IntStream.rangeClosed(0, (excerptEnd - excerptStart) / EXCERPT_STEP)
                .mapToDouble(i -> tone.logPitch()[excerptStart + EXCERPT_STEP * i]).toArray();
            predicted = new double[excerpt.length + 2 * EXCERPT_SHIFTS];
        }

        void run() {
            double time = leg.from();
            while (time < leg.to()) {
                if (!leg.path().stateAt(time, aircraft)) {
                    time += DATA_GAP_STEP;
                    continue;
                }
                double speed = aircraft.groundSpeed();
                if (speed >= MIN_SPEED && speed <= MAX_SPEED
                    && leg.path().stateAt(time - TURN_REACH, before)
                    && leg.path().stateAt(time + TURN_REACH, after)) {
                    layPointsBeside(time, speed);
                }
                time += POINT_SPACING / Math.max(MIN_SPEED_FOR_SPACING, speed);
            }
        }

        private void layPointsBeside(double time, double speed) {
            double height = heightAboveGround();
            if (Double.isNaN(height) || height > FlightLeg.MAX_ALTITUDE) {
                return;
            }
            for (int side = -1; side <= 1; side += 2) {
                double directionEast = side * aircraft.velocityNorth / speed;
                double directionNorth = -side * aircraft.velocityEast / speed;
                double accelerationTowardsSide = ((after.velocityEast - before.velocityEast) * directionEast
                    + (after.velocityNorth - before.velocityNorth) * directionNorth) / (2 * TURN_REACH);
                for (double range : SLANT_RANGES) {
                    if (range >= height && slopeFits(speed, range, height, accelerationTowardsSide)) {
                        double groundDistance = Math.sqrt(range * range - Math.max(0, height) * Math.max(0, height));
                        double clock = time + range / fitter.doppler().soundSpeed() - pass.time();
                        tryPoint(aircraft.east + directionEast * groundDistance,
                            aircraft.north + directionNorth * groundDistance, clock);
                    }
                }
            }
        }

        private double heightAboveGround() {
            GeoPoint below = leg.frame().toGeo(aircraft.east, aircraft.north);
            return aircraft.up - leg.frame().toEnu(below, fitter.terrain().elevation(below)).up();
        }

        /** Whether the pitch would fall about as fast as it was heard to, for a listener at a slant range. */
        private boolean slopeFits(double speed, double range, double height, double accelerationTowardsSide) {
            double horizontalShare = Math.sqrt(1 - height * height / (range * range));
            double slope = (speed * speed / range - accelerationTowardsSide * horizontalShare)
                / fitter.doppler().soundSpeed();
            boolean tooGentle = slope < pass.slope() / MAX_SLOPE_RATIO;
            boolean tooSteep = slope > MAX_SLOPE_RATIO * pass.slope();
            // The slope is NaN for an aircraft reported far below the ground. Such points are kept, and tested in full.
            return !tooGentle && !tooSteep;
        }

        private void tryPoint(double east, double north, double clock) {
            if (!isClockPossible(clock, toneIndex, ROUGH_CLOCK_MARGIN)) {
                return;
            }
            GeoPoint place = leg.frame().toGeo(east, north);
            double ground = fitter.terrain().elevation(place);
            if (Double.isNaN(ground)) {
                return;
            }
            pointsTried.increment();
            double shift = bestExcerptShift(leg.frame().toEnu(place, ground + Terrain.LISTENER_HEIGHT), clock);
            if (Double.isNaN(shift)) {
                return;
            }
            // Rank on the whole tone: the steepest part is the loudest and the least reliably traced.
            int step = Math.max(MIN_WHOLE_TONE_STEP, Math.min(MAX_WHOLE_TONE_STEP, tone.seconds() / WHOLE_TONE_VALUES));
            LegFit fit = fitter.fit(leg, tone, place, clock + shift, step, step);
            if (fit != null && fit.misfit() < MAX_TONE_MISFIT) {
                found.add(new Candidate(leg, toneIndex, east, north, place, fit.clock(), fit.misfit()));
            }
        }

        /** Seconds to add to the clock for the excerpt to fit best, or NaN when it never fits well. */
        private double bestExcerptShift(EnuPoint listener, double clock) {
            for (int i = 0; i < predicted.length; i++) {
                double time = clock + tone.start() + excerptStart + EXCERPT_STEP * (i - EXCERPT_SHIFTS);
                predicted[i] = Math.log(fitter.doppler().pitchRatio(leg.path(), listener, time, emission));
            }
            double bestMisfit = Double.POSITIVE_INFINITY;
            double bestShift = 0;
            for (int i = 0; i <= 2 * EXCERPT_SHIFTS; i++) {
                CurveFit fit = CurveFit.compare(excerpt, predicted, i);
                if (fit != null && fit.misfit() < bestMisfit) {
                    bestMisfit = fit.misfit();
                    bestShift = EXCERPT_STEP * (i - EXCERPT_SHIFTS);
                }
            }
            return bestMisfit > MAX_EXCERPT_MISFIT ? Double.NaN : bestShift;
        }
    }

    /** The best candidates, with one for each flight, minute and square, so that one flight cannot fill the list. */
    static List<Candidate> distinct(List<Candidate> candidates, int count) {
        record Group(String flight, long minute, long squareNorth, long squareEast) {}
        Map<Group, Candidate> best = new HashMap<>();
        for (Candidate candidate : candidates) {
            Group group = new Group(candidate.leg().flight(), minute(candidate.clock()),
                Math.round(candidate.place().latitude() * SQUARES_PER_DEGREE_LATITUDE),
                Math.round(candidate.place().longitude() * SQUARES_PER_DEGREE_LONGITUDE));
            best.merge(group, candidate, (kept, other) -> kept.misfit() <= other.misfit() ? kept : other);
        }
        return best.values().stream().sorted(Comparator.comparingDouble(Candidate::misfit)).limit(count).toList();
    }

    static long minute(double time) {
        return (long) (time / 60);
    }

    /** Moves a candidate to better neighbouring points in ever smaller steps. Null when it turns out not to fit. */
    Candidate polish(Candidate rough) {
        Candidate best = moved(rough, rough.east(), rough.north(), FIRST_POLISH_REACH);
        if (best == null || best.misfit() > MAX_TONE_MISFIT) {
            return null;
        }
        for (double step = LARGEST_POLISH_MOVE; step >= SMALLEST_POLISH_MOVE; step /= 2) {
            for (int move = 0; move < MAX_MOVES_PER_STEP; move++) {
                Candidate centre = best;
                for (GridStep neighbour : GridStep.NEIGHBOURS) {
                    Candidate candidate = moved(centre, centre.east() + neighbour.east() * step,
                        centre.north() + neighbour.north() * step, POLISH_REACH);
                    if (candidate != null && candidate.misfit() < best.misfit()) {
                        best = candidate;
                    }
                }
                if (best == centre) {
                    break;
                }
            }
        }
        return isClockPossible(best.clock(), best.tone(), CLOCK_MARGIN) ? best : null;
    }

    /** The candidate at another position in its leg's frame, fitted afresh, or null when nothing fits there. */
    private Candidate moved(Candidate candidate, double east, double north, int reach) {
        FlightLeg leg = candidate.leg();
        GeoPoint place = leg.frame().toGeo(east, north);
        LegFit fit = fitter.fit(leg, tones.get(candidate.tone()), place, candidate.clock(), reach, POLISH_STEP);
        return fit == null ? null
            : new Candidate(leg, candidate.tone(), east, north, place, fit.clock(), fit.misfit());
    }
}
