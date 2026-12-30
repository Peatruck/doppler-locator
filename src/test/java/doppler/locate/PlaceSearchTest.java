package doppler.locate;

import static doppler.TestRunner.assertNear;
import static doppler.TestRunner.assertTrue;

import doppler.TestRunner;
import doppler.acoustics.DopplerModel;
import doppler.flight.AircraftFix;
import doppler.flight.AircraftState;
import doppler.flight.FlightPath;
import doppler.flight.FlightTrack;
import doppler.geo.EnuPoint;
import doppler.geo.GeoPoint;
import doppler.geo.LocalFrame;
import doppler.geo.Terrain;
import doppler.tone.PassDetector;
import doppler.tone.Tone;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class PlaceSearchTest {
    private static final GeoPoint LISTENER = new GeoPoint(52.3, -1.2);
    private static final double GROUND_HEIGHT = 100;
    private static final Terrain FLAT_LAND = (latitude, longitude) -> GROUND_HEIGHT;
    private static final DopplerModel STILL_AIR = new DopplerModel(340, 0, 0);

    private static final double RECORDING_START = 1_780_000_000.0;
    private static final SearchWindow WINDOW = new SearchWindow(RECORDING_START - 600, RECORDING_START + 600);
    private static final SearchWindow CLOSE_WINDOW = new SearchWindow(RECORDING_START - 120, RECORDING_START + 120);
    /** Seconds into the recording at which the first tone begins, and from each tone to the next. */
    private static final double FIRST_TONE_START = 25;
    private static final double TONE_INTERVAL = 110;
    private static final int TONE_SECONDS = 70;
    private static final int UNRELATED_FLIGHTS = 25;
    /** Random seeds of flights for which the search once missed the true place. */
    private static final int[] HARD_SEEDS = {30, 32, 67, 95};

    private PlaceSearchTest() {}

    public static void addTo(TestRunner runner) {
        runner.test("two passing aircraft give the place and time without hum; the wrong flights give no match", () -> {
            Random random = new Random(7);
            LocalFrame frame = new LocalFrame(LISTENER);
            List<FlightTrack> heardFlights = List.of(
                flightPast(frame, new Course("r0/C172", 0.4, 900, RECORDING_START + 60, 55, 0.0006)),
                flightPast(frame,
                    new Course("r1/C172", 0.4 + 1.9, -1300, RECORDING_START + 60 + TONE_INTERVAL, 65, 0.0012)));
            List<FlightTrack> unrelatedFlights = unrelatedFlights(random);
            List<Tone> tones = List.of(
                toneOf(heardFlights.get(0), frame, 90, FIRST_TONE_START, random),
                toneOf(heardFlights.get(1), frame, 98, FIRST_TONE_START + TONE_INTERVAL, random));

            List<FlightTrack> allFlights = new ArrayList<>(unrelatedFlights);
            allFlights.addAll(heardFlights);
            List<Place> places = new PlaceSearch(tones, allFlights, FLAT_LAND, STILL_AIR, WINDOW).solve(20).places();
            double error = places.get(0).point().distanceTo(LISTENER);
            double timeError = places.get(0).start() - RECORDING_START;
            System.out.printf("        off by %.0f m and %.1f s%n", error, timeError);
            assertNear(0, error, 150);
            assertNear(0, timeError, 2.5);
            // Two of the unrelated flights also fit fairly well, six minutes later. A closer time rules them out.
            assertTrue(Verdict.of(places) == Verdict.SEVERAL, "a second place should also fit");
            List<Place> placesNearTime =
                new PlaceSearch(tones, allFlights, FLAT_LAND, STILL_AIR, CLOSE_WINDOW).solve(20).places();
            assertNear(0, placesNearTime.get(0).point().distanceTo(LISTENER), 150);
            assertTrue(Verdict.of(placesNearTime) == Verdict.STRONG, "should be a strong match");

            List<Place> wrongPlaces = new PlaceSearch(tones, unrelatedFlights, FLAT_LAND, STILL_AIR, CLOSE_WINDOW)
                .solve(20).places();
            assertTrue(Verdict.of(wrongPlaces) == Verdict.NONE, "unrelated flights should not match");
        });

        runner.test("a match is not strong when a place 1 km away fits as well", () -> {
            Place best = placeWithEvidence(0, -2);
            assertTrue(Verdict.of(List.of(best, placeWithEvidence(1000, -3))) == Verdict.SEVERAL,
                "1 km apart is two answers");
            assertTrue(Verdict.of(List.of(best, placeWithEvidence(500, -3))) == Verdict.STRONG,
                "500 m apart is one answer");
        });

        runner.test("the true place is listed even when nearly straight flights also fit elsewhere", () -> {
            LocalFrame frame = new LocalFrame(LISTENER);
            for (int seed : HARD_SEEDS) {
                Random random = new Random(seed);
                List<FlightTrack> flights = List.of(
                    nearlyStraightFlight("s0/C172", RECORDING_START + 60, frame, random),
                    nearlyStraightFlight("s1/C172", RECORDING_START + 60 + TONE_INTERVAL, frame, random));
                List<Tone> tones = List.of(
                    toneOf(flights.get(0), frame, 90, FIRST_TONE_START, random),
                    toneOf(flights.get(1), frame, 98, FIRST_TONE_START + TONE_INTERVAL, random));

                double nearest = new PlaceSearch(tones, flights, FLAT_LAND, STILL_AIR, WINDOW).solve(20).places()
                    .stream().mapToDouble(place -> place.point().distanceTo(LISTENER)).min().orElseThrow();
                assertTrue(nearest < 150, "seed " + seed + ": the nearest place listed is " + Math.round(nearest)
                    + " m away");
            }
        });
    }

    /**
     * A gently curving flight past a point.
     *
     * @param heading  direction of flight as it passes, in radians anticlockwise from east
     * @param offset   metres from the point to the flight path, positive to the left of the heading
     * @param passTime Unix time at which it passes
     * @param speed    metres per second
     * @param turnRate radians per second, positive to the left
     */
    private record Course(String id, double heading, double offset, double passTime, double speed, double turnRate) {}

    private static FlightTrack flightPast(LocalFrame frame, Course course) {
        double heading = course.heading;
        double turnRadius = course.speed / course.turnRate;
        List<AircraftFix> fixes = new ArrayList<>();
        for (int seconds = -900; seconds <= 900; seconds += 2) {
            double currentHeading = heading + course.turnRate * seconds;
            double east = turnRadius * (Math.sin(currentHeading) - Math.sin(heading))
                - Math.sin(heading) * course.offset;
            double north = -turnRadius * (Math.cos(currentHeading) - Math.cos(heading))
                + Math.cos(heading) * course.offset;
            GeoPoint point = frame.toGeo(east, north);
            fixes.add(new AircraftFix(course.passTime + seconds, point.latitude(), point.longitude(), 600,
                course.speed * Math.cos(currentHeading), course.speed * Math.sin(currentHeading), 0));
        }
        return new FlightTrack(course.id, fixes);
    }

    private static Place placeWithEvidence(double metresEast, double evidence) {
        GeoPoint point = new LocalFrame(LISTENER).toGeo(metresEast, 0);
        return new Place(point, RECORDING_START, 0.002, evidence, List.of(), 0);
    }

    /** A flight in any direction, 300 to 1800 m to either side of the listener. */
    private static FlightTrack nearlyStraightFlight(String id, double passTime, LocalFrame frame, Random random) {
        double heading = 2 * Math.PI * random.nextDouble();
        double side = random.nextBoolean() ? 1 : -1;
        double offset = side * (300 + 1500 * random.nextDouble());
        double speed = 45 + 35 * random.nextDouble();
        double turnRate = 0.0006 * random.nextGaussian();
        return flightPast(frame, new Course(id, heading, offset, passTime, speed, turnRate));
    }

    private static List<FlightTrack> unrelatedFlights(Random random) {
        List<FlightTrack> flights = new ArrayList<>();
        for (int i = 0; i < UNRELATED_FLIGHTS; i++) {
            LocalFrame frame = new LocalFrame(51 + 3 * random.nextDouble(), -3 + 3 * random.nextDouble());
            double heading = 6 * random.nextDouble();
            double passTime = RECORDING_START + 1200 * random.nextDouble() - 600;
            double speed = 45 + 25 * random.nextDouble();
            double turnRate = 0.002 * random.nextGaussian();
            flights.add(flightPast(frame, new Course("w" + i + "/P28A", heading, 1000, passTime, speed, turnRate)));
        }
        return flights;
    }

    /** What the listener would hear of a flight, with small errors in the traced pitch. */
    private static Tone toneOf(FlightTrack flight, LocalFrame frame, double enginePitch, double start, Random random) {
        FlightPath path = new FlightPath(flight, frame);
        EnuPoint listener = new EnuPoint(0, 0, GROUND_HEIGHT + Terrain.LISTENER_HEIGHT);
        AircraftState emission = new AircraftState();
        double[] logPitch = new double[TONE_SECONDS];
        for (int i = 0; i < TONE_SECONDS; i++) {
            double ratio = STILL_AIR.pitchRatio(path, listener, RECORDING_START + start + i, emission);
            logPitch[i] = Math.log(enginePitch * ratio) + 0.002 * random.nextGaussian();
        }
        return new Tone(start, logPitch, 0, PassDetector.find(logPitch, start));
    }
}
