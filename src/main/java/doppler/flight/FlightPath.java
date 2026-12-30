package doppler.flight;

import doppler.geo.EnuPoint;
import doppler.geo.LocalFrame;
import java.util.Arrays;
import java.util.List;

/**
 * A flight's continuous movement within one local frame. Between reports, position follows a cubic that honours the
 * reported positions and velocities, so turns, climbs and speed changes carry through to the Doppler curve.
 */
public final class FlightPath {
    /** Longest silence between reports, in seconds, that may be filled in. */
    private static final double MAX_GAP = 30;
    private static final int EAST = 0;
    private static final int NORTH = 1;
    private static final int UP = 2;

    private final double[] times;
    /** Indexed by report, then by direction. */
    private final double[][] positions;
    private final double[][] velocities;

    public FlightPath(FlightTrack track, LocalFrame frame) {
        List<AircraftFix> fixes = track.fixes();
        int count = fixes.size();
        times = new double[count];
        positions = new double[count][];
        velocities = new double[count][];
        for (int i = 0; i < count; i++) {
            AircraftFix fix = fixes.get(i);
            EnuPoint position = frame.toEnu(fix.latitude(), fix.longitude(), fix.altitude());
            times[i] = fix.time();
            positions[i] = new double[] {position.east(), position.north(), position.up()};
            velocities[i] = new double[] {fix.velocityEast(), fix.velocityNorth(), fix.velocityUp()};
        }
    }

    /**
     * Fills in the position and velocity at a time. Returns false, leaving state unchanged, when there is no usable
     * data.
     */
    public boolean stateAt(double time, AircraftState state) {
        int before = reportBefore(time);
        if (before < 0 || before >= times.length - 1) {
            return false;
        }
        double interval = times[before + 1] - times[before];
        if (interval > MAX_GAP) {
            return false;
        }
        double fraction = (time - times[before]) / interval;
        Cubic cubic = Cubic.at(fraction, interval);
        state.east = position(cubic, before, EAST);
        state.north = position(cubic, before, NORTH);
        state.up = position(cubic, before, UP);
        state.velocityEast = velocity(fraction, before, EAST);
        state.velocityNorth = velocity(fraction, before, NORTH);
        state.velocityUp = velocity(fraction, before, UP);
        return true;
    }

    /** Index of the last report at or before the time. The final report belongs to the interval that it ends. */
    private int reportBefore(double time) {
        int index = Arrays.binarySearch(times, time);
        if (index < 0) {
            index = -index - 2;
        }
        return index == times.length - 1 && time == times[index] ? index - 1 : index;
    }

    private double position(Cubic cubic, int before, int direction) {
        return cubic.startPosition * positions[before][direction]
            + cubic.startVelocity * velocities[before][direction]
            + cubic.endPosition * positions[before + 1][direction]
            + cubic.endVelocity * velocities[before + 1][direction];
    }

    /** Uses reported velocities, which are much less noisy than the slope between noisy positions. */
    private double velocity(double fraction, int before, int direction) {
        double start = velocities[before][direction];
        return start + fraction * (velocities[before + 1][direction] - start);
    }

    /** Weights of a cubic Hermite curve. */
    private record Cubic(double startPosition, double startVelocity, double endPosition, double endVelocity) {
        static Cubic at(double fraction, double interval) {
            double squared = fraction * fraction;
            double cubed = squared * fraction;
            return new Cubic(
                2 * cubed - 3 * squared + 1,
                (cubed - 2 * squared + fraction) * interval,
                3 * squared - 2 * cubed,
                (cubed - squared) * interval);
        }
    }
}
