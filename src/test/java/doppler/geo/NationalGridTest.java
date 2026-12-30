package doppler.geo;

import static doppler.TestRunner.assertNear;
import static doppler.TestRunner.assertTrue;

import doppler.TestRunner;

public final class NationalGridTest {
    private NationalGridTest() {}

    public static void addTo(TestRunner runner) {
        runner.test("National Grid lines are drawn in the right place", () -> {
            // Ordnance Survey's worked example, on OSGB36.
            GeoPoint point = NationalGrid.toGeo(651409.903, 313177.270);
            assertNear(degrees(52, 39, 27.2531), point.latitude(), 1e-6);
            assertNear(degrees(1, 43, 4.5177), point.longitude(), 1e-6);
        });
        runner.test("National Grid squares have the right names", () -> {
            assertSquareName("SV", 0, 0);
            assertSquareName("TG", 6, 3); // the square of the worked example above
            assertSquareName("SO", 3, 2);
            assertSquareName("NT", 3, 6);
            assertSquareName("HP", 4, 12);
        });
    }

    private static double degrees(int degrees, int minutes, double seconds) {
        return degrees + minutes / 60.0 + seconds / 3600;
    }

    private static void assertSquareName(String expected, int squaresEast, int squaresNorth) {
        String actual = NationalGrid.squareName(squaresEast, squaresNorth);
        assertTrue(expected.equals(actual), "expected " + expected + " but got " + actual);
    }
}
