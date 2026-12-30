package doppler.flight;

import doppler.geo.EnuPoint;

/**
 * Where an aircraft is and how fast it is moving, in metres and metres per second within a local frame.
 * Mutable, so that one object can be reused through the millions of steps of a search.
 */
public final class AircraftState {
    public double east;
    public double north;
    public double up;
    public double velocityEast;
    public double velocityNorth;
    public double velocityUp;
    /** Seconds that the sound emitted here took to reach the listener. Set only by the Doppler model. */
    public double soundTravelTime;

    public double groundSpeed() {
        return Math.hypot(velocityEast, velocityNorth);
    }

    public double horizontalDistanceTo(EnuPoint point) {
        return Math.hypot(east - point.east(), north - point.north());
    }

    public double distanceTo(EnuPoint point) {
        double eastward = east - point.east();
        double northward = north - point.north();
        double upward = up - point.up();
        return Math.sqrt(eastward * eastward + northward * northward + upward * upward);
    }
}
