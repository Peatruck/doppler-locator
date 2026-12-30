package doppler.acoustics;

import doppler.flight.AircraftState;
import doppler.flight.FlightPath;
import doppler.geo.EnuPoint;

/**
 * What a fixed listener hears from a moving source, allowing for the sound's travel time and a steady wind.
 * All speeds are in metres per second.
 */
public record DopplerModel(double soundSpeed, double windEast, double windNorth) {
    private static final double SOUND_SPEED_AT_FREEZING = 331.3;
    private static final double SOUND_SPEED_PER_DEGREE = 0.606;

    private static final int MAX_ITERATIONS = 40;
    private static final double TRAVEL_TIME_TOLERANCE = 1e-6;
    /** Second guess, in seconds, for when the aircraft has no data at the moment the sound is heard. */
    private static final double FALLBACK_TRAVEL_TIME = 1;

    public static DopplerModel stillAir(double temperatureCelsius) {
        return withWind(temperatureCelsius, 0, 0);
    }

    public static DopplerModel withWind(double temperatureCelsius, double windEast, double windNorth) {
        return new DopplerModel(SOUND_SPEED_AT_FREEZING + SOUND_SPEED_PER_DEGREE * temperatureCelsius,
            windEast, windNorth);
    }

    /**
     * Heard frequency divided by emitted frequency, or NaN without flight data.
     *
     * @param emission receives the aircraft's state when it emitted the sound, and the sound's travel time
     */
    public double pitchRatio(FlightPath path, EnuPoint listener, double heardAt, AircraftState emission) {
        double travelTime = 0;
        for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
            if (!path.stateAt(heardAt - travelTime, emission)) {
                // The first guess (no delay) can fall past the end of the data when the true emission does not.
                if (iteration == 0) {
                    travelTime = FALLBACK_TRAVEL_TIME;
                    continue;
                }
                return Double.NaN;
            }
            // The wind carries the sound along, as if it had been emitted from a point further downwind.
            double east = listener.east() - emission.east - windEast * travelTime;
            double north = listener.north() - emission.north - windNorth * travelTime;
            double up = listener.up() - emission.up;
            double improved = Math.sqrt(east * east + north * north + up * up) / soundSpeed;
            boolean converged = Math.abs(improved - travelTime) < TRAVEL_TIME_TOLERANCE;
            travelTime = improved;
            if (converged) {
                break;
            }
        }
        emission.soundTravelTime = travelTime;

        double perMetre = 1 / (soundSpeed * travelTime);
        double directionEast = (listener.east() - emission.east - windEast * travelTime) * perMetre;
        double directionNorth = (listener.north() - emission.north - windNorth * travelTime) * perMetre;
        double directionUp = (listener.up() - emission.up) * perMetre;
        double speedTowardsListener = soundSpeed + directionEast * windEast + directionNorth * windNorth;
        return speedTowardsListener / (speedTowardsListener
            - directionEast * emission.velocityEast
            - directionNorth * emission.velocityNorth
            - directionUp * emission.velocityUp);
    }
}
