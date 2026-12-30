package doppler.audio;

import static doppler.TestRunner.assertNear;

import doppler.TestRunner;

public final class ResamplerTest {
    private static final int ORIGINAL_RATE = 8000;

    private ResamplerTest() {}

    public static void addTo(TestRunner runner) {
        runner.test("resampling keeps low tones and removes ones that would fold", () -> {
            assertNear(Math.sqrt(0.5), levelAfterResampling(100), 0.01);
            assertNear(0, levelAfterResampling(900), 0.01);
        });
    }

    /** Root-mean-square level of a resampled sine wave, away from its ends. */
    private static double levelAfterResampling(double frequency) {
        float[] tone = new float[2 * ORIGINAL_RATE];
        for (int i = 0; i < tone.length; i++) {
            tone[i] = (float) Math.sin(2 * Math.PI * frequency * i / ORIGINAL_RATE);
        }
        float[] resampled = Resampler.toWorkingRate(tone, ORIGINAL_RATE);
        int from = 200;
        int to = 1800;
        double sumOfSquares = 0;
        for (int i = from; i < to; i++) {
            sumOfSquares += resampled[i] * resampled[i];
        }
        return Math.sqrt(sumOfSquares / (to - from));
    }
}
