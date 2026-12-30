package doppler.locate;

import doppler.geo.GeoPoint;
import doppler.tone.Tone;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Finds places where two tones fit at once. */
final class CandidatePairer {
    private static final int MAX_PAIRS = 300;
    /** Seconds by which two tones may disagree about the clock when no cut lies between them. */
    private static final double CLOCK_TOLERANCE = 8;
    /** Disagreements that count as much as a misfit of 1: this many seconds, and this many metres. */
    private static final double SECONDS_PER_UNIT_MISFIT = 1000;
    private static final double METRES_PER_UNIT_MISFIT = 100_000;
    /** Candidates are compared with those in the same and the neighbouring squares, about 500 m across. */
    private static final double SQUARES_PER_DEGREE_LATITUDE = 222;
    private static final double SQUARES_PER_DEGREE_LONGITUDE = 134;

    private record Square(int north, int east) {
        static Square of(GeoPoint place) {
            return new Square((int) Math.floor(place.latitude() * SQUARES_PER_DEGREE_LATITUDE),
                (int) Math.floor(place.longitude() * SQUARES_PER_DEGREE_LONGITUDE));
        }

        List<Square> withNeighbours() {
            List<Square> squares = new ArrayList<>();
            for (int northward = -1; northward <= 1; northward++) {
                for (int eastward = -1; eastward <= 1; eastward++) {
                    squares.add(new Square(north + northward, east + eastward));
                }
            }
            return squares;
        }
    }

    private record Pair(StartingPoint start, double cost) {}

    /**
     * Only the best pair in each group is kept. Straight flights fit almost equally well on either side of their
     * tracks, so the group has a square: without it, a wrong place could push out the right one.
     */
    private record Group(String firstFlight, String secondFlight, long minute, Square square) {}

    private CandidatePairer() {}

    /**
     * The best pairs, each starting from the first tone's candidate. The first tone must have been heard before the
     * second.
     */
    static List<StartingPoint> pair(List<Candidate> first, List<Candidate> second, List<Tone> tones) {
        if (first.isEmpty() || second.isEmpty()) {
            return List.of();
        }
        boolean cutBetween = tones.get(first.get(0).tone()).stretch() != tones.get(second.get(0).tone()).stretch();
        // A cut can only remove time, so a later stretch may start later than it seems, but not earlier.
        double maxLateness = cutBetween ? PlaceSearch.MAX_CUT_SECONDS : CLOCK_TOLERANCE;

        Map<Square, List<Candidate>> secondBySquare = new HashMap<>();
        for (Candidate candidate : second) {
            secondBySquare.computeIfAbsent(Square.of(candidate.place()), square -> new ArrayList<>()).add(candidate);
        }
        Map<Group, Pair> best = new ConcurrentHashMap<>();
        first.parallelStream().forEach(one -> {
            for (Square square : Square.of(one.place()).withNeighbours()) {
                for (Candidate other : secondBySquare.getOrDefault(square, List.of())) {
                    double lateness = other.clock() - one.clock();
                    if (lateness < -CLOCK_TOLERANCE || lateness > maxLateness) {
                        continue;
                    }
                    var key = new Group(one.leg().flight(), other.leg().flight(),
                        CandidateFinder.minute(one.clock()), Square.of(one.place()));
                    Pair pair = new Pair(new StartingPoint(one, other),
                        cost(one, other, cutBetween ? 0 : lateness));
                    best.merge(key, pair, (kept, added) -> kept.cost <= added.cost ? kept : added);
                }
            }
        });
        return best.values().stream()
            .sorted(Comparator.comparingDouble(Pair::cost)).limit(MAX_PAIRS).map(Pair::start).toList();
    }

    /** Along a straight track every point fits equally well, so agreement on place and clock decides. */
    private static double cost(Candidate one, Candidate other, double clockDifference) {
        double clockTerm = clockDifference / SECONDS_PER_UNIT_MISFIT;
        double distanceTerm = one.place().distanceTo(other.place()) / METRES_PER_UNIT_MISFIT;
        return one.misfit() * one.misfit() + other.misfit() * other.misfit() + clockTerm * clockTerm
            + distanceTerm * distanceTerm;
    }
}
