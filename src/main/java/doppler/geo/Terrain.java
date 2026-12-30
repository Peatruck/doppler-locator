package doppler.geo;

/** Ground heights in metres. */
@FunctionalInterface
public interface Terrain {
    /** How far above the ground a listener's ears, or a microphone, are assumed to be. */
    double LISTENER_HEIGHT = 1.5;

    /** Height of the ground, or NaN where it is unknown. */
    double elevation(double latitude, double longitude);

    default double elevation(GeoPoint point) {
        return elevation(point.latitude(), point.longitude());
    }
}
