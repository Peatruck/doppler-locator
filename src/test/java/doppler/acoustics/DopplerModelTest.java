package doppler.acoustics;

import static doppler.TestRunner.assertNear;
import static doppler.TestRunner.assertTrue;

import doppler.TestRunner;
import doppler.flight.AircraftFix;
import doppler.flight.AircraftState;
import doppler.flight.FlightPath;
import doppler.flight.FlightTrack;
import doppler.geo.EnuPoint;
import doppler.geo.GeoPoint;
import doppler.geo.LocalFrame;
import java.util.ArrayList;
import java.util.List;

public final class DopplerModelTest {
    private static final double SOUND_SPEED = 340;
    private static final double AIRCRAFT_SPEED = 80;
    private static final double AIRCRAFT_HEIGHT = 500;
    private static final LocalFrame FRAME = new LocalFrame(52, -1.5);
    private static final DopplerModel STILL_AIR = new DopplerModel(SOUND_SPEED, 0, 0);

    private DopplerModelTest() {}

    public static void addTo(TestRunner runner) {
        AircraftState emission = new AircraftState();

        runner.test("approaching and receding pitch match the textbook formula", () -> {
            FlightPath path = pathThroughOrigin(0);
            EnuPoint ahead = new EnuPoint(7900, 0, AIRCRAFT_HEIGHT);
            EnuPoint behind = new EnuPoint(-7900, 0, AIRCRAFT_HEIGHT);
            assertNear(SOUND_SPEED / (SOUND_SPEED - AIRCRAFT_SPEED), STILL_AIR.pitchRatio(path, ahead, 0, emission),
                1e-3);
            assertNear(SOUND_SPEED / (SOUND_SPEED + AIRCRAFT_SPEED), STILL_AIR.pitchRatio(path, behind, 30, emission),
                1e-3);
        });
        runner.test("unshifted pitch is heard one travel time after closest approach", () -> {
            EnuPoint listener = new EnuPoint(0, 2000, 0);
            double travelTime = Math.hypot(listener.north(), AIRCRAFT_HEIGHT) / SOUND_SPEED;
            assertNear(1, STILL_AIR.pitchRatio(pathThroughOrigin(0), listener, travelTime, emission), 1e-4);
            assertNear(travelTime, emission.soundTravelTime, 1e-3);
        });
        runner.test("pitch ratio equals the rate of change of emission time, with wind and a turn", () -> {
            FlightPath path = pathThroughOrigin(1);
            DopplerModel windy = new DopplerModel(338, 7, -4);
            EnuPoint listener = new EnuPoint(900, 1500, 0);
            double halfStep = 0.05;
            for (double time = -20; time < 30; time += 7) {
                double emittedAfter = emissionTime(windy, path, listener, time + halfStep);
                double emittedBefore = emissionTime(windy, path, listener, time - halfStep);
                assertNear((emittedAfter - emittedBefore) / (2 * halfStep),
                    windy.pitchRatio(path, listener, time, emission), 2e-4);
            }
        });
        runner.test("a straight flight sounds the same on both sides; a turning one does not", () -> {
            double straightDifference = greatestDifferenceBetweenSides(pathThroughOrigin(0));
            double turningDifference = greatestDifferenceBetweenSides(pathThroughOrigin(1));
            assertTrue(straightDifference < 1e-3, "a straight flight differs by " + straightDifference);
            assertTrue(turningDifference > 0.02, "a turning flight differs by only " + turningDifference);
        });
    }

    private static double emissionTime(DopplerModel doppler, FlightPath path, EnuPoint listener, double heardAt) {
        AircraftState emission = new AircraftState();
        doppler.pitchRatio(path, listener, heardAt, emission);
        return heardAt - emission.soundTravelTime;
    }

    private static double greatestDifferenceBetweenSides(FlightPath path) {
        AircraftState emission = new AircraftState();
        double greatest = 0;
        for (double time = -25; time < 35; time++) {
            double left = STILL_AIR.pitchRatio(path, new EnuPoint(0, 2000, 0), time, emission);
            double right = STILL_AIR.pitchRatio(path, new EnuPoint(0, -2000, 0), time, emission);
            greatest = Math.max(greatest, Math.abs(left - right));
        }
        return greatest;
    }

    /** Level flight, heading east over the frame's origin at time 0, and turning left at a steady rate. */
    private static FlightPath pathThroughOrigin(double turnDegreesPerSecond) {
        double turnRate = Math.toRadians(turnDegreesPerSecond);
        List<AircraftFix> fixes = new ArrayList<>();
        for (int time = -100; time <= 100; time++) {
            double turned = turnRate * time;
            double east = turnRate == 0 ? AIRCRAFT_SPEED * time : AIRCRAFT_SPEED * Math.sin(turned) / turnRate;
            double north = turnRate == 0 ? 0 : AIRCRAFT_SPEED * (1 - Math.cos(turned)) / turnRate;
            GeoPoint point = FRAME.toGeo(east, north);
            fixes.add(new AircraftFix(time, point.latitude(), point.longitude(), AIRCRAFT_HEIGHT,
                AIRCRAFT_SPEED * Math.cos(turned), AIRCRAFT_SPEED * Math.sin(turned), 0));
        }
        return new FlightPath(new FlightTrack("A", fixes), FRAME);
    }
}
