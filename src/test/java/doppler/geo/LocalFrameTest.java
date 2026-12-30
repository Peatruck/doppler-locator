package doppler.geo;

import static doppler.TestRunner.assertNear;

import doppler.TestRunner;

public final class LocalFrameTest {
    private LocalFrameTest() {}

    public static void addTo(TestRunner runner) {
        LocalFrame frame = new LocalFrame(52, -1.5);
        runner.test("local frame round trip and known scale", () -> {
            EnuPoint point = frame.toEnu(frame.toGeo(7000, -4000), 0);
            assertNear(7000, point.east(), 1e-3);
            assertNear(-4000, point.north(), 1e-3);
            double metresPerDegreeNear52North = 111_267;
            assertNear(metresPerDegreeNear52North, frame.toEnu(53, -1.5, 0).north(), 60);
        });
    }
}
