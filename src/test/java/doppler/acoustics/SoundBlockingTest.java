package doppler.acoustics;

import static doppler.TestRunner.assertNear;
import static doppler.TestRunner.assertTrue;

import doppler.TestRunner;
import doppler.geo.GeoPoint;
import doppler.geo.Terrain;

public final class SoundBlockingTest {
    private static final GeoPoint LISTENER = new GeoPoint(52, -1.5);
    private static final GeoPoint SOURCE = new GeoPoint(52, -1.48);
    private static final double DISTANCE = 1372;

    private SoundBlockingTest() {}

    public static void addTo(TestRunner runner) {
        runner.test("a ridge blocks sound and open ground does not", () -> {
            Terrain ridge = (latitude, longitude) -> Math.abs(longitude + 1.49) < 0.002 ? 300 : 0;
            Terrain openGround = (latitude, longitude) -> 0;
            assertTrue(lossDb(ridge, 200) > 10, "ridge should block");
            assertNear(0, lossDb(ridge, 2000), 0);
            assertNear(0, lossDb(openGround, 200), 0);
        });
    }

    private static double lossDb(Terrain terrain, double sourceHeight) {
        return SoundBlocking.lossDb(terrain, LISTENER, Terrain.LISTENER_HEIGHT, SOURCE, sourceHeight, DISTANCE);
    }
}
