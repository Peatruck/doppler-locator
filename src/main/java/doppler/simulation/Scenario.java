package doppler.simulation;

/**
 * The conditions of a simulated recording.
 *
 * @param turnRate             steady turn in degrees per second
 * @param turnWander           typical random turn in degrees per second
 * @param accelerationWander   typical random acceleration in metres per second squared
 * @param relief               typical height of the hills in metres, or 0 for flat land
 * @param signalToNoiseDb      level of the tone against all noise below 500 Hz, for an aircraft 1 km away
 * @param timeError            one-sigma error in the claimed start time, in seconds
 * @param seconds              length of the recording
 * @param otherFlights         number of flights that were not heard
 * @param matcherUsesBlocking  whether the matcher allows for hills blocking the sound, as the simulation always does
 */
public record Scenario(String name, double turnRate, double turnWander, double accelerationWander, double relief,
                       double signalToNoiseDb, double timeError, int seconds, int otherFlights,
                       boolean matcherUsesBlocking) {

    /** A straight flight over flat land, heard for a minute. The other scenarios are built up from this one. */
    public static final Scenario STRAIGHT_AND_FLAT =
        new Scenario("Perfectly straight, flat land", 0, 0, 0, 0, -17, 0.5, 60, 0, true);

    public Scenario named(String newName) {
        return new Scenario(newName, turnRate, turnWander, accelerationWander, relief, signalToNoiseDb, timeError,
            seconds, otherFlights, matcherUsesBlocking);
    }

    public Scenario withTurnRate(double newTurnRate) {
        return new Scenario(name, newTurnRate, turnWander, accelerationWander, relief, signalToNoiseDb, timeError,
            seconds, otherFlights, matcherUsesBlocking);
    }

    public Scenario withWander(double newTurnWander, double newAccelerationWander) {
        return new Scenario(name, turnRate, newTurnWander, newAccelerationWander, relief, signalToNoiseDb, timeError,
            seconds, otherFlights, matcherUsesBlocking);
    }

    public Scenario withRelief(double newRelief) {
        return new Scenario(name, turnRate, turnWander, accelerationWander, newRelief, signalToNoiseDb, timeError,
            seconds, otherFlights, matcherUsesBlocking);
    }

    public Scenario withSignalToNoiseDb(double newSignalToNoiseDb) {
        return new Scenario(name, turnRate, turnWander, accelerationWander, relief, newSignalToNoiseDb, timeError,
            seconds, otherFlights, matcherUsesBlocking);
    }

    public Scenario withTimeError(double newTimeError) {
        return new Scenario(name, turnRate, turnWander, accelerationWander, relief, signalToNoiseDb, newTimeError,
            seconds, otherFlights, matcherUsesBlocking);
    }

    public Scenario withSeconds(int newSeconds) {
        return new Scenario(name, turnRate, turnWander, accelerationWander, relief, signalToNoiseDb, timeError,
            newSeconds, otherFlights, matcherUsesBlocking);
    }

    public Scenario withOtherFlights(int newOtherFlights) {
        return new Scenario(name, turnRate, turnWander, accelerationWander, relief, signalToNoiseDb, timeError,
            seconds, newOtherFlights, matcherUsesBlocking);
    }

    public Scenario withoutMatcherBlocking() {
        return new Scenario(name, turnRate, turnWander, accelerationWander, relief, signalToNoiseDb, timeError,
            seconds, otherFlights, false);
    }
}
