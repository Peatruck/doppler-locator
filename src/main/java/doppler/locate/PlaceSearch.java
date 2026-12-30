package doppler.locate;

import doppler.acoustics.DopplerModel;
import doppler.flight.Aircraft;
import doppler.flight.AircraftState;
import doppler.flight.FlightTrack;
import doppler.flight.JetTypes;
import doppler.geo.EnuPoint;
import doppler.geo.GeoPoint;
import doppler.geo.LocalFrame;
import doppler.geo.Terrain;
import doppler.search.GridStep;
import doppler.tone.Tone;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Finds where in the UK a recording was made from the aircraft tones in it. Points are laid either side of every
 * low flight at the distance the pitch curve implies, and kept if the flight would have produced that curve there.
 * Tones from two or more aircraft must then agree on one place, with the right gap between them.
 */
public final class PlaceSearch {
    /** The most time, in seconds, that a cut may have removed. */
    public static final double MAX_CUT_SECONDS = 1800;

    /** Seconds of flight data used before the earliest start and after the latest end. */
    private static final double FLIGHT_MARGIN = 60;

    /** Candidates improved for each tone, and how many times more are polished to choose them. */
    private static final int CANDIDATES_PER_TONE = 250;
    private static final int POLISHED_PER_CANDIDATE = 12;

    /** Seconds around a tone in which flights may explain it. */
    private static final double TONE_MARGIN = 30;
    /** Seconds around a clock to look: first, once it is known better, and when explaining the answer. */
    private static final int FIRST_CLOCK_REACH = 10;
    private static final int CLOCK_REACH = 6;
    private static final int EXPLAINED_CLOCK_REACH = 2;
    private static final double LARGEST_MOVE = 400;
    private static final double SMALLEST_MOVE = 25;
    private static final int MAX_MOVES_PER_STEP = 5;
    /** Improvements in cost smaller than this are only rounding. */
    private static final double MIN_IMPROVEMENT = 1e-9;
    /** Metres between places that count as different answers. */
    private static final double MIN_METRES_BETWEEN_PLACES = 400;

    /** Typical misfit at the true place in real recordings. */
    private static final double TYPICAL_MISFIT = 0.004;
    /** Seconds of tone that share one independent error. */
    private static final double SECONDS_PER_INDEPENDENT_ERROR = 8;
    /** Most that aircraft which should have been heard can count against a place. */
    private static final double MAX_SILENCE_PENALTY = 4;
    /** Metres within which a passing aircraft should have been heard. */
    private static final double SURELY_HEARD_DISTANCE = 1500;
    /** Seconds at each end of the recording that are left out, and between the moments tested. */
    private static final double SILENCE_MARGIN = 10;
    private static final double SILENCE_STEP = 4;

    /** Squares from the centre of the close-up map to its edge. */
    private static final int MAP_REACH = 20;
    private static final int MAP_SIDE = 2 * MAP_REACH + 1;

    /** Seconds of track drawn before a tone, and between the points drawn. */
    private static final double TRACK_LEAD = 20;
    private static final double TRACK_STEP = 3;

    /**
     * What a search found.
     *
     * @param places      best first
     * @param cells       misfit in the squares around the best place
     * @param pointsTried how many positions were tested beside flights
     */
    public record Answer(List<Place> places, List<MisfitCell> cells, long pointsTried) {}

    private final List<Tone> tones;
    private final Terrain terrain;
    private final SearchWindow window;
    private final List<FlightLeg> legs;
    private final ToneFitter fitter;
    private final CandidateFinder candidateFinder;
    private final PlaceEvaluator evaluator;

    /** Prepares a search for a recording that started within the window. */
    public PlaceSearch(List<Tone> tones, List<FlightTrack> flights, Terrain terrain, DopplerModel doppler,
                       SearchWindow window) {
        this.tones = tones;
        this.terrain = terrain;
        this.window = window;
        double lastToneEnd = tones.stream().mapToDouble(Tone::end).max().orElse(0);
        double end = window.to() + MAX_CUT_SECONDS + lastToneEnd + FLIGHT_MARGIN;
        legs = flights.parallelStream()
            .filter(flight -> !JetTypes.isJet(Aircraft.typeCodeOf(flight.id())))
            .flatMap(flight -> FlightLeg.split(flight, window.from() - FLIGHT_MARGIN, end).stream())
            .toList();
        fitter = new ToneFitter(terrain, doppler);
        candidateFinder = new CandidateFinder(tones, fitter, window);
        evaluator = new PlaceEvaluator(tones, fitter);
    }

    /** Finds up to the given number of places. */
    public Answer solve(int count) {
        if (tones.isEmpty() || legs.isEmpty()) {
            return new Answer(List.of(), List.of(), 0);
        }
        List<Trial> trials = startingPoints().parallelStream()
            .map(this::improve)
            .filter(Objects::nonNull)
            .sorted(Comparator.comparingDouble(Trial::cost))
            .toList();
        List<Trial> distinct = distinct(trials, count);
        if (distinct.isEmpty()) {
            return new Answer(List.of(), List.of(), candidateFinder.pointsTried());
        }
        record RankedTrial(Trial trial, Place place) {}
        List<RankedTrial> ranked = distinct.stream()
            .map(trial -> new RankedTrial(trial, toPlace(trial)))
            .sorted(Comparator.comparingDouble((RankedTrial one) -> one.place.evidence()).reversed())
            .toList();
        return new Answer(ranked.stream().map(RankedTrial::place).toList(), misfitAround(ranked.get(0).trial),
            candidateFinder.pointsTried());
    }

    /** Good candidates for each tone alone, and for each pair of tones together. */
    private List<StartingPoint> startingPoints() {
        List<List<Candidate>> candidatesByTone = new ArrayList<>();
        List<StartingPoint> starts = new ArrayList<>();
        // Each tone has its own shortlist, or short tones, which many flights fit by chance, would crowd out long ones.
        for (int i = 0; i < tones.size(); i++) {
            int tone = i;
            List<Candidate> candidates = legs.parallelStream()
                .flatMap(leg -> candidateFinder.find(leg, tone).stream()).toList();
            candidatesByTone.add(candidates);
            starts.addAll(CandidateFinder.distinct(candidates, POLISHED_PER_CANDIDATE * CANDIDATES_PER_TONE)
                .parallelStream()
                .map(candidateFinder::polish)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingDouble(Candidate::misfit))
                .limit(CANDIDATES_PER_TONE)
                .map(StartingPoint::alone)
                .toList());
        }
        for (int first = 0; first < tones.size(); first++) {
            for (int second = first + 1; second < tones.size(); second++) {
                starts.addAll(CandidatePairer.pair(candidatesByTone.get(first), candidatesByTone.get(second), tones));
            }
        }
        return starts;
    }

    /** Tests a starting point against every tone, then moves it to better points in ever smaller steps. */
    private Trial improve(StartingPoint startingPoint) {
        Candidate candidate = startingPoint.candidate();
        GeoPoint origin = candidate.place();
        List<List<FlightLeg>> legsNearby = legsNear(candidate);
        Trial best = evaluator.evaluate(origin, candidate.tone(), candidate.clock(), FIRST_CLOCK_REACH, Map.of(),
            legsNearby);

        List<List<FlightLeg>> legsChosen = best.tones().stream()
            .map(tone -> legsToFollow(startingPoint, tone, legsNearby.get(tone.tone()))).toList();
        if (best.tones().stream().noneMatch(HeardTone::isExplained)) {
            return null;
        }
        LocalFrame frame = new LocalFrame(origin);
        double east = 0;
        double north = 0;
        for (double step = LARGEST_MOVE; step >= SMALLEST_MOVE; step /= 2) {
            for (int move = 0; move < MAX_MOVES_PER_STEP; move++) {
                Trial centre = best;
                double centreEast = east;
                double centreNorth = north;
                Map<Integer, Double> knownClocks = centre.knownClocks();
                for (GridStep neighbour : GridStep.NEIGHBOURS) {
                    double trialEast = centreEast + neighbour.east() * step;
                    double trialNorth = centreNorth + neighbour.north() * step;
                    Trial trial = evaluator.evaluate(frame.toGeo(trialEast, trialNorth),
                        centre.anchor(), centre.anchorClock(), CLOCK_REACH, knownClocks, legsChosen);
                    if (trial.cost() < best.cost() - MIN_IMPROVEMENT) {
                        best = trial;
                        east = trialEast;
                        north = trialNorth;
                    }
                }
                if (best == centre) {
                    break;
                }
            }
        }
        boolean startIsPossible = best.start() >= window.from() - CandidateFinder.CLOCK_MARGIN
            && best.start() <= window.to() + CandidateFinder.CLOCK_MARGIN;
        return startIsPossible ? best : null;
    }

    /**
     * Legs of the flight that explains a tone. When none does, the flight paired with the candidate is kept, because
     * it may fit once the place has moved a little.
     */
    private static List<FlightLeg> legsToFollow(StartingPoint startingPoint, HeardTone tone, List<FlightLeg> legs) {
        return tone.isExplained() ? onlyChosenFlight(tone, legs)
            : legs.stream().filter(leg -> startingPoint.suggests(leg, tone.tone())).toList();
    }

    /** Legs that may explain each tone, allowing for cuts between it and the candidate's own tone. */
    private List<List<FlightLeg>> legsNear(Candidate candidate) {
        int homeStretch = tones.get(candidate.tone()).stretch();
        double clock = candidate.clock();
        List<List<FlightLeg>> legsByTone = new ArrayList<>();
        for (Tone tone : tones) {
            double cutBefore = tone.stretch() < homeStretch ? MAX_CUT_SECONDS : 0;
            double cutAfter = tone.stretch() > homeStretch ? MAX_CUT_SECONDS : 0;
            legsByTone.add(legsNear(candidate.place(), clock + tone.start() - TONE_MARGIN - cutBefore,
                clock + tone.end() + TONE_MARGIN + cutAfter));
        }
        return legsByTone;
    }

    private List<FlightLeg> legsNear(GeoPoint place, double after, double before) {
        return legs.stream().filter(leg -> leg.mayBeHeard(place, after, before)).toList();
    }

    private List<FlightLeg> legsWhileHeard(GeoPoint place, HeardTone heard) {
        Tone tone = tones.get(heard.tone());
        return onlyChosenFlight(heard, legsNear(place, heard.clock() + tone.start(), heard.clock() + tone.end()));
    }

    private static List<FlightLeg> onlyChosenFlight(HeardTone tone, List<FlightLeg> legs) {
        return legs.stream().filter(leg -> leg.flight().equals(tone.flight())).toList();
    }

    private static List<Trial> distinct(List<Trial> bestFirst, int count) {
        List<Trial> kept = new ArrayList<>();
        for (Trial trial : bestFirst) {
            if (kept.stream().noneMatch(other -> other.place().distanceTo(trial.place()) < MIN_METRES_BETWEEN_PLACES)) {
                kept.add(trial);
            }
            if (kept.size() == count) {
                break;
            }
        }
        return kept;
    }

    private Place toPlace(Trial trial) {
        int silentAircraft = countSilentAircraft(trial);
        double evidence = -trial.cost() / (2 * TYPICAL_MISFIT * TYPICAL_MISFIT * SECONDS_PER_INDEPENDENT_ERROR)
            - Math.min(MAX_SILENCE_PENALTY, silentAircraft);
        return new Place(trial.place(), trial.start(), typicalMisfit(trial), evidence, trial.tones(), silentAircraft);
    }

    private double typicalMisfit(Trial trial) {
        return Math.sqrt(trial.cost() / tones.stream().mapToInt(Tone::seconds).sum());
    }

    /** Low aircraft that should have been heard nearby while the recording ran, but match no tone. */
    private int countSilentAircraft(Trial trial) {
        double end = trial.tones().get(tones.size() - 1).clock() + tones.get(tones.size() - 1).end();
        Set<String> heard = trial.tones().stream().map(HeardTone::flight).filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Set<String> silent = new HashSet<>();
        double ground = terrain.elevation(trial.place());
        for (FlightLeg leg : legsNear(trial.place(), trial.start(), end)) {
            if (!heard.contains(leg.flight()) && !silent.contains(leg.flight())
                && passesClose(leg, leg.frame().toEnu(trial.place(), ground),
                    trial.start() + SILENCE_MARGIN, end - SILENCE_MARGIN)) {
                silent.add(leg.flight());
            }
        }
        return silent.size();
    }

    private static boolean passesClose(FlightLeg leg, EnuPoint listener, double from, double to) {
        AircraftState state = new AircraftState();
        for (double time = Math.max(leg.from(), from); time < Math.min(leg.to(), to); time += SILENCE_STEP) {
            if (leg.path().stateAt(time, state) && state.distanceTo(listener) < SURELY_HEARD_DISTANCE) {
                return true;
            }
        }
        return false;
    }

    /** Misfit on a grid around the best place, for the close-up map. */
    private List<MisfitCell> misfitAround(Trial best) {
        LocalFrame frame = new LocalFrame(best.place());
        Map<Integer, Double> knownClocks = best.knownClocks();
        List<List<FlightLeg>> legsChosen = best.tones().stream().map(tone -> legsWhileHeard(best.place(), tone))
            .toList();
        return IntStream.range(0, MAP_SIDE * MAP_SIDE).parallel().mapToObj(i -> {
            GeoPoint centre = frame.toGeo((i % MAP_SIDE - MAP_REACH) * MisfitCell.SIZE,
                (i / MAP_SIDE - MAP_REACH) * MisfitCell.SIZE);
            Trial trial = evaluator.evaluate(centre, best.anchor(), best.anchorClock(), CLOCK_REACH, knownClocks,
                legsChosen);
            return new MisfitCell(centre, typicalMisfit(trial));
        }).toList();
    }

    /** What the flights chosen for a place should have sounded like there. */
    public List<ExplainedTone> explain(Place place) {
        List<ExplainedTone> explained = new ArrayList<>();
        for (HeardTone heard : place.tones()) {
            Tone tone = tones.get(heard.tone());
            LegFit best = legsWhileHeard(place.point(), heard).stream()
                .map(leg -> fitter.fit(leg, tone, place.point(), heard.clock(), EXPLAINED_CLOCK_REACH, 1))
                .filter(Objects::nonNull)
                .reduce(LegFit::better)
                .orElse(null);
            if (best != null) {
                double[] pitch = fitter.predict(best.leg(), tone, place.point(), best.clock(), tone.seconds(), 1);
                for (int i = 0; i < pitch.length; i++) {
                    pitch[i] = Math.exp(pitch[i] + best.logPitch());
                }
                explained.add(new ExplainedTone(heard.tone(), heard.flight(), pitch,
                    trackWhileHeard(best.leg(), tone, heard)));
            }
        }
        return explained;
    }

    private static List<GeoPoint> trackWhileHeard(FlightLeg leg, Tone tone, HeardTone heard) {
        List<GeoPoint> track = new ArrayList<>();
        AircraftState state = new AircraftState();
        double end = heard.clock() + tone.end();
        for (double time = heard.clock() + tone.start() - TRACK_LEAD; time < end; time += TRACK_STEP) {
            if (leg.path().stateAt(time, state)) {
                track.add(leg.frame().toGeo(state.east, state.north));
            }
        }
        return track;
    }
}
