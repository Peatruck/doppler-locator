package doppler.simulation;

import doppler.flight.AircraftFix;
import doppler.flight.FlightTrack;
import doppler.geo.GeoPoint;
import doppler.geo.LocalFrame;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Invents flight paths, and the imperfect position reports that an aircraft would broadcast along them. */
final class FlightSimulator {
    /** Seconds between fixes on the exact path. */
    private static final double STEP = 0.5;
    /** Seconds flown in addition to the recording, half before it and half after. */
    private static final int EXTRA_SECONDS = 160;

    private static final double MIN_START_SPEED = 55;
    private static final double START_SPEED_SPREAD = 35;
    private static final double MIN_SPEED = 45;
    private static final double MAX_SPEED = 110;
    private static final double MIN_ALTITUDE = 350;
    private static final double ALTITUDE_SPREAD = 1000;
    private static final double CLIMB_DEVIATION = 1.5;
    /** Seconds for which random turns and accelerations typically last. */
    private static final double WANDER_SECONDS = 10;

    /** Reports are like ADS-B: one for every so many steps of the exact path, which is every 5 s. */
    private static final int STEPS_PER_REPORT = 10;
    private static final double POSITION_NOISE = 10;
    private static final double VELOCITY_NOISE = 0.3;
    private static final double CLOCK_ERROR = 0.3;
    private static final double ALTITUDE_ERROR = 20;
    /** Altitudes are broadcast in steps of 25 ft, and climb rates in steps of 64 ft/min. */
    private static final double ALTITUDE_STEP = 7.62;
    private static final double CLIMB_STEP = 0.325;

    private final Scenario scenario;
    private final LocalFrame frame;
    /** Unix time at which every flight passes the point given for it. */
    private final double middleTime;

    FlightSimulator(Scenario scenario, LocalFrame frame, double middleTime) {
        this.scenario = scenario;
        this.frame = frame;
        this.middleTime = middleTime;
    }

    /** Position and velocity in metres and metres per second. */
    private record Moment(double east, double north, double altitude, double velocityEast, double velocityNorth,
                          double climb) {}

    /** Flies through a point, given in metres from the frame's origin, at the middle time. */
    FlightTrack fly(String id, double throughEast, double throughNorth, Random random) {
        List<Moment> moments = flyFromOrigin(random);
        int middle = moments.size() / 2;
        double shiftEast = moments.get(middle).east;
        double shiftNorth = moments.get(middle).north;
        List<AircraftFix> fixes = new ArrayList<>();
        for (int i = 0; i < moments.size(); i++) {
            Moment moment = moments.get(i);
            GeoPoint point = frame.toGeo(moment.east - shiftEast + throughEast,
                moment.north - shiftNorth + throughNorth);
            fixes.add(new AircraftFix(middleTime + (i - middle) * STEP, point.latitude(), point.longitude(),
                moment.altitude, moment.velocityEast, moment.velocityNorth, moment.climb));
        }
        return new FlightTrack(id, fixes);
    }

    private List<Moment> flyFromOrigin(Random random) {
        double heading = 2 * Math.PI * random.nextDouble();
        double speed = MIN_START_SPEED + START_SPEED_SPREAD * random.nextDouble();
        double altitude = MIN_ALTITUDE + ALTITUDE_SPREAD * random.nextDouble();
        double steadyTurn = scenario.turnRate() * (random.nextBoolean() ? 1 : -1);
        double climb = scenario.turnWander() == 0 ? 0 : CLIMB_DEVIATION * random.nextGaussian();
        double randomTurn = 0;
        double acceleration = 0;
        double east = 0;
        double north = 0;
        int steps = (int) ((scenario.seconds() + EXTRA_SECONDS) / STEP);
        List<Moment> moments = new ArrayList<>(steps);
        for (int i = 0; i < steps; i++) {
            moments.add(new Moment(east, north, altitude, speed * Math.sin(heading), speed * Math.cos(heading), climb));
            randomTurn += wanderStep(randomTurn, scenario.turnWander(), random);
            acceleration += wanderStep(acceleration, scenario.accelerationWander(), random);
            double nextHeading = heading + Math.toRadians(steadyTurn + randomTurn) * STEP;
            double nextSpeed = Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed + acceleration * STEP));
            east += STEP / 2 * (speed * Math.sin(heading) + nextSpeed * Math.sin(nextHeading));
            north += STEP / 2 * (speed * Math.cos(heading) + nextSpeed * Math.cos(nextHeading));
            altitude += climb * STEP;
            heading = nextHeading;
            speed = nextSpeed;
        }
        return moments;
    }

    /** Change over one step of a random quantity that drifts around zero with the given standard deviation. */
    private static double wanderStep(double value, double deviation, Random random) {
        return -value * STEP / WANDER_SECONDS
            + deviation * Math.sqrt(2 * STEP / WANDER_SECONDS) * random.nextGaussian();
    }

    /** What the aircraft would have broadcast: occasional, noisy and rounded. */
    static FlightTrack report(FlightTrack actual, Random random) {
        double altitudeOffset = ALTITUDE_ERROR * random.nextGaussian();
        double clockOffset = CLOCK_ERROR * random.nextGaussian();
        List<AircraftFix> reports = new ArrayList<>();
        for (int i = random.nextInt(STEPS_PER_REPORT); i < actual.fixes().size(); i += STEPS_PER_REPORT) {
            AircraftFix fix = actual.fixes().get(i);
            reports.add(new AircraftFix(fix.time() + clockOffset,
                fix.latitude() + POSITION_NOISE * random.nextGaussian() / Simulator.METRES_PER_DEGREE_LATITUDE,
                fix.longitude() + POSITION_NOISE * random.nextGaussian() / Simulator.METRES_PER_DEGREE_LONGITUDE,
                roundTo(ALTITUDE_STEP, fix.altitude() + altitudeOffset),
                fix.velocityEast() + VELOCITY_NOISE * random.nextGaussian(),
                fix.velocityNorth() + VELOCITY_NOISE * random.nextGaussian(),
                roundTo(CLIMB_STEP, fix.velocityUp())));
        }
        return new FlightTrack(actual.id(), reports);
    }

    private static double roundTo(double step, double value) {
        return Math.round(value / step) * step;
    }
}
