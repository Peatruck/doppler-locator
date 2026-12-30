package doppler.simulation;

import doppler.acoustics.DopplerModel;
import doppler.flight.AircraftState;
import doppler.flight.FlightPath;
import doppler.flight.FlightTrack;
import doppler.geo.GeoPoint;
import doppler.geo.LocalFrame;
import doppler.geo.Terrain;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Invents flights, landscapes and recordings with a known answer. The matcher sees only degraded data. */
public final class Simulator {
    /** Name of the flight that was heard. */
    public static final String HEARD_FLIGHT = "TARGET";
    private static final String OTHER_FLIGHT_PREFIX = "OTHER";

    /** Centre of the simulated area, in the English Midlands. */
    static final GeoPoint CENTRE = new GeoPoint(52, -1.5);
    static final double METRES_PER_DEGREE_LATITUDE = 111_200;
    static final double METRES_PER_DEGREE_LONGITUDE = 68_600;
    /** Unix time at which every simulated recording really starts. */
    public static final double START = 1_760_000_000;

    /** Side of the square, in metres, in which the other flights pass. */
    private static final double OTHER_FLIGHTS_AREA = 60_000;
    /** Metres from the centre of the stored landscape to its edges. Larger when other flights need searching around. */
    private static final double LANDSCAPE_REACH = 18_000;
    private static final double LANDSCAPE_REACH_WITH_OTHERS = 48_000;

    /** The aircraft passes the listener within half of this many seconds of a moment just before the middle. */
    private static final double PASS_TIME_SPREAD = 20;
    /** Seconds by which the listener's nearest point is moved earlier, since sound takes time to arrive. */
    private static final double SOUND_DELAY_ALLOWANCE = 5;
    /** Horizontal distance in metres from the flight path to the listener. */
    private static final double MIN_LISTENER_DISTANCE = 300;
    private static final double LISTENER_DISTANCE_SPREAD = 3200;

    /** The real air varies around the matcher's assumption of still air at this speed of sound. */
    private static final double MEAN_SOUND_SPEED = 340;
    private static final double SOUND_SPEED_DEVIATION = 2;
    private static final double WIND_DEVIATION = 4;

    /** Added to a recording's seed to give each part of it a random sequence of its own. */
    private static final int LANDSCAPE_SEED = 1;
    private static final int FLIGHT_SEED = 2;
    private static final int REPORT_SEED = 3;
    private static final int RECORDING_SEED = 4;
    private static final int OTHER_FLIGHTS_SEED = 10;

    private Simulator() {}

    /** Creates a recording. The same seed always gives the same one. */
    public static SimulatedRecording create(Scenario scenario, long seed) {
        Random random = new Random(seed);
        LocalFrame frame = new LocalFrame(CENTRE);
        Terrain terrain = LandscapeSimulator.create(scenario.relief(), new Random(seed + LANDSCAPE_SEED),
            scenario.otherFlights() > 0 ? LANDSCAPE_REACH_WITH_OTHERS : LANDSCAPE_REACH);
        FlightSimulator flights = new FlightSimulator(scenario, frame, START + scenario.seconds() / 2.0);

        FlightTrack actual = flights.fly(HEARD_FLIGHT, 0, 0, new Random(seed + FLIGHT_SEED));
        List<FlightTrack> reported = new ArrayList<>();
        reported.add(FlightSimulator.report(actual, new Random(seed + REPORT_SEED)));
        for (int i = 0; i < scenario.otherFlights(); i++) {
            Random otherRandom = new Random(seed + OTHER_FLIGHTS_SEED + i);
            double east = OTHER_FLIGHTS_AREA * (otherRandom.nextDouble() - 0.5);
            double north = OTHER_FLIGHTS_AREA * (otherRandom.nextDouble() - 0.5);
            FlightTrack other = flights.fly(OTHER_FLIGHT_PREFIX + (i + 1), east, north, otherRandom);
            reported.add(FlightSimulator.report(other, otherRandom));
        }

        GeoPoint listener = placeListener(scenario, actual, frame, random);
        double claimedStart = START + scenario.timeError() * random.nextGaussian();

        Random recordingRandom = new Random(seed + RECORDING_SEED);
        DopplerModel doppler = new DopplerModel(
            MEAN_SOUND_SPEED + SOUND_SPEED_DEVIATION * recordingRandom.nextGaussian(),
            WIND_DEVIATION * recordingRandom.nextGaussian(),
            WIND_DEVIATION * recordingRandom.nextGaussian());
        float[] samples = new RecordingSimulator(scenario, terrain, doppler, recordingRandom)
            .record(new FlightPath(actual, frame), frame, listener);
        return new SimulatedRecording(actual, reported, terrain, samples, doppler, claimedStart, listener);
    }

    /** Puts the listener level with where the aircraft is at some moment near the middle of the recording. */
    private static GeoPoint placeListener(Scenario scenario, FlightTrack flight, LocalFrame frame, Random random) {
        double middle = START + scenario.seconds() / 2.0;
        double passTime = middle - SOUND_DELAY_ALLOWANCE + PASS_TIME_SPREAD * (random.nextDouble() - 0.5);
        AircraftState aircraft = new AircraftState();
        new FlightPath(flight, frame).stateAt(passTime, aircraft);
        int side = random.nextBoolean() ? 1 : -1;
        double distance = side * (MIN_LISTENER_DISTANCE + LISTENER_DISTANCE_SPREAD * random.nextDouble());
        double speed = aircraft.groundSpeed();
        return frame.toGeo(
            aircraft.east + distance * aircraft.velocityNorth / speed,
            aircraft.north - distance * aircraft.velocityEast / speed);
    }
}
