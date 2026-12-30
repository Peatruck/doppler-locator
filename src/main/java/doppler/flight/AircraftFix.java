package doppler.flight;

/**
 * One position report.
 *
 * @param time     seconds since 1970, UTC
 * @param altitude metres, on the same height datum as the terrain
 * @param velocityEast metres per second, as are the other velocities
 */
public record AircraftFix(double time, double latitude, double longitude, double altitude,
                          double velocityEast, double velocityNorth, double velocityUp) {}
