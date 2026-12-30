package doppler.tone;

import static doppler.TestRunner.assertNear;
import static doppler.TestRunner.assertTrue;
import static doppler.audio.AudioSettings.SAMPLE_RATE;

import doppler.TestRunner;
import java.util.Random;

public final class ToneScannerTest {
    private static final double CUT_TIME = 100;

    private ToneScannerTest() {}

    public static void addTo(TestRunner runner) {
        runner.test("Doppler passes and cuts are counted, and noise has neither", () -> {
            Random random = new Random(6);
            float[] noise = new float[200 * SAMPLE_RATE];
            float[] recording = new float[noise.length];
            double phase = 0;
            for (int i = 0; i < noise.length; i++) {
                phase += 2 * Math.PI * pitchOfTwoAircraft(i / (double) SAMPLE_RATE) / SAMPLE_RATE;
                noise[i] = (float) random.nextGaussian();
                recording[i] = noise[i]
                    + (float) (0.6 * Math.sin(phase) + 0.4 * Math.sin(2 * phase) + 0.3 * Math.sin(3 * phase));
            }

            ScanResult heard = ToneScanner.scan(recording);
            assertTrue(heard.passCount() == 2, "expected 2 passes, got " + heard.passCount());
            assertTrue(heard.cuts().size() == 1, "expected 1 cut, got " + heard.cuts());
            assertNear(CUT_TIME, heard.cuts().get(0), 1.5);

            ScanResult heardInNoise = ToneScanner.scan(noise);
            assertTrue(heardInNoise.passCount() == 0 && heardInNoise.cuts().isEmpty(), "noise gave passes or cuts");
        });
    }

    /** One aircraft goes by at 50 s. After the cut there is another, which goes by at 150 s. */
    private static double pitchOfTwoAircraft(double time) {
        double pitch = 90 - 12 * Math.tanh((time - 50) / 8);
        return time > CUT_TIME ? pitch + 14 - 10 * Math.tanh((time - 150) / 8) : pitch;
    }
}
