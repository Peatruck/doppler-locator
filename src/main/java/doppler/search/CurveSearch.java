package doppler.search;

import doppler.acoustics.DopplerModel;
import doppler.flight.AircraftFix;
import doppler.flight.AircraftState;
import doppler.flight.FlightPath;
import doppler.flight.FlightTrack;
import doppler.geo.EnuPoint;
import doppler.geo.GeoPoint;
import doppler.geo.LocalFrame;
import doppler.geo.Terrain;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Finds aircraft, listener position and start time together when the clock is only roughly known. It compares the
 * traced pitch curve with the curve that each flight would have produced around it.
 */
public final class CurveSearch {
    /**
     * The best place found beside one flight.
     *
     * @param start  Unix time of the curve's first value
     * @param misfit see {@link CurveFit#misfit}
     * @param pitch  engine pitch in Hz
     */
    public record Hit(FlightTrack flight, GeoPoint place, double start, double misfit, double pitch) {}

    /**
     * How far to look, in metres.
     *
     * @param maxAltitude ignores aircraft while they are higher than this
     * @param range       greatest distance of the listener from the flight path
     * @param gridSpacing distance between the first points tried
     */
    public record Extent(double maxAltitude, double range, double gridSpacing) {}

    /** Seconds between start times tried. The curve has one value per second, so this cannot be smaller. */
    private static final double TIME_STEP = 1;
    /** Seconds between points of the flight path when laying out the grid. */
    private static final double PATH_STEP = 5;
    /** On the first pass only every fourth second of the curve is compared. */
    private static final int COARSE_STRIDE = 4;

    /** Places refined for each flight, and how far apart they must be in grid spacings. */
    private static final int REFINED_PLACES = 16;
    private static final double MIN_SPACINGS_APART = 1.5;
    /** Refinement tries start times within this many seconds of the best so far. */
    private static final double REFINED_TIME_REACH = 15;
    /** Refinement stops when its steps are no longer than this many metres. */
    private static final double SMALLEST_STEP = 5;
    private static final int MAX_MOVES_PER_STEP = 12;

    private final double[] curve;
    private final double from;
    private final double to;
    private final Terrain terrain;
    private final DopplerModel doppler;

    /** Searches for a curve of log pitch, one value per second, whose first value lies between two Unix times. */
    public CurveSearch(double[] curve, double from, double to, Terrain terrain, DopplerModel doppler) {
        this.curve = curve;
        this.from = from;
        this.to = to;
        this.terrain = terrain;
        this.doppler = doppler;
    }

    /** The flights that fit best, each with its best place. */
    public List<Hit> search(List<FlightTrack> flights, Extent extent, int count) {
        return flights.parallelStream()
            .map(flight -> new FlightSearch(flight, extent).bestHit())
            .filter(Objects::nonNull)
            .sorted(Comparator.comparingDouble(Hit::misfit))
            .limit(count)
            .toList();
    }

    /** A listener position in the flight's frame, with the start time that suits it best. */
    private record Candidate(double east, double north, double start, CurveFit fit) {
        double misfit() {
            return fit.misfit();
        }
    }

    private record GridCell(int east, int north) {}

    private final class FlightSearch {
        private final FlightTrack flight;
        private final Extent extent;
        private final LocalFrame frame;
        private final FlightPath path;

        FlightSearch(FlightTrack flight, Extent extent) {
            this.flight = flight;
            this.extent = extent;
            AircraftFix middle = flight.fixes().get(flight.fixes().size() / 2);
            frame = new LocalFrame(middle.latitude(), middle.longitude());
            path = new FlightPath(flight, frame);
        }

        Hit bestHit() {
            Candidate best = null;
            for (Candidate rough : separated(roughCandidates())) {
                Candidate refined = refine(rough);
                if (refined != null && (best == null || refined.misfit() < best.misfit())) {
                    best = refined;
                }
            }
            if (best == null) {
                return null;
            }
            GeoPoint place = frame.toGeo(best.east, best.north);
            return new Hit(flight, place, best.start, best.misfit(), Math.exp(best.fit.logPitch()));
        }

        private List<Candidate> roughCandidates() {
            List<Candidate> candidates = new ArrayList<>();
            for (GridCell cell : cellsNearPath()) {
                Candidate candidate = bestStart(
                    cell.east * extent.gridSpacing, cell.north * extent.gridSpacing, from, to, COARSE_STRIDE);
                if (candidate != null) {
                    candidates.add(candidate);
                }
            }
            candidates.sort(Comparator.comparingDouble(Candidate::misfit)
                .thenComparingDouble(Candidate::east).thenComparingDouble(Candidate::north));
            return candidates;
        }

        private Set<GridCell> cellsNearPath() {
            Set<GridCell> cells = new HashSet<>();
            int reach = (int) Math.ceil(extent.range / extent.gridSpacing);
            AircraftState state = new AircraftState();
            GridCell previous = null;
            for (double time = from; time < to + curve.length; time += PATH_STEP) {
                if (!path.stateAt(time, state) || state.up > extent.maxAltitude) {
                    continue;
                }
                GridCell below = new GridCell(
                    (int) Math.round(state.east / extent.gridSpacing),
                    (int) Math.round(state.north / extent.gridSpacing));
                if (!below.equals(previous)) {
                    addCircle(cells, below, reach);
                    previous = below;
                }
            }
            return cells;
        }

        private static void addCircle(Set<GridCell> cells, GridCell centre, int radius) {
            for (int east = -radius; east <= radius; east++) {
                for (int north = -radius; north <= radius; north++) {
                    if (east * east + north * north <= radius * radius) {
                        cells.add(new GridCell(centre.east + east, centre.north + north));
                    }
                }
            }
        }

        /** Well-separated starting points for refinement, since the best rough ones tend to sit side by side. */
        private List<Candidate> separated(List<Candidate> bestFirst) {
            double minDistance = MIN_SPACINGS_APART * extent.gridSpacing;
            List<Candidate> kept = new ArrayList<>();
            for (Candidate candidate : bestFirst) {
                if (kept.stream().noneMatch(other ->
                        Math.hypot(other.east - candidate.east, other.north - candidate.north) < minDistance)) {
                    kept.add(candidate);
                }
                if (kept.size() == REFINED_PLACES) {
                    break;
                }
            }
            return kept;
        }

        /** Moves to better neighbouring points in ever smaller steps. */
        private Candidate refine(Candidate rough) {
            Candidate best = bestStartNear(rough.east, rough.north, rough.start);
            if (best == null) {
                return null;
            }
            for (double step = extent.gridSpacing / 2; step > SMALLEST_STEP; step /= 2) {
                for (int move = 0; move < MAX_MOVES_PER_STEP; move++) {
                    Candidate centre = best;
                    for (GridStep neighbour : GridStep.NEIGHBOURS) {
                        Candidate candidate = bestStartNear(centre.east + neighbour.east() * step,
                            centre.north + neighbour.north() * step, centre.start);
                        if (candidate != null && candidate.misfit() < best.misfit()) {
                            best = candidate;
                        }
                    }
                    if (best == centre) {
                        break;
                    }
                }
            }
            return best;
        }

        private Candidate bestStartNear(double east, double north, double start) {
            return bestStart(east, north, Math.max(start - REFINED_TIME_REACH, from),
                Math.min(start + REFINED_TIME_REACH, to), 1);
        }

        /** Tries every start time between two for one listener position, or returns null when none fits. */
        private Candidate bestStart(double east, double north, double earliest, double latest, int stride) {
            GeoPoint place = frame.toGeo(east, north);
            double ground = terrain.elevation(place);
            if (Double.isNaN(ground)) {
                return null;
            }
            EnuPoint listener = frame.toEnu(place, ground + Terrain.LISTENER_HEIGHT);
            AircraftState emission = new AircraftState();
            double[] predicted = new double[(int) ((latest - earliest) / TIME_STEP) + curve.length + 1];
            for (int i = 0; i < predicted.length; i++) {
                predicted[i] = Math.log(doppler.pitchRatio(path, listener, earliest + i * TIME_STEP, emission));
            }
            CurveFit best = null;
            int bestDelay = 0;
            for (int delay = 0; delay + curve.length <= predicted.length; delay++) {
                CurveFit fit = CurveFit.compare(curve, predicted, delay, stride);
                if (fit != null && (best == null || fit.misfit() < best.misfit())) {
                    best = fit;
                    bestDelay = delay;
                }
            }
            return best == null ? null : new Candidate(east, north, earliest + bestDelay * TIME_STEP, best);
        }
    }
}
