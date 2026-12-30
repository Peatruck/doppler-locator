package doppler.geo;

/** A position in metres east, north and up from the origin of a {@link LocalFrame}. */
public record EnuPoint(double east, double north, double up) {
    /** Distance from the frame's origin, ignoring height. */
    public double horizontalDistance() {
        return Math.hypot(east, north);
    }
}
