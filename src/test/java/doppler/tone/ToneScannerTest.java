package doppler.tone;

import static doppler.TestRunner.assertNear;
import static doppler.TestRunner.assertTrue;
import static doppler.audio.AudioSettings.SAMPLE_RATE;

import doppler.TestRunner;
import java.util.Random;
import java.util.function.DoubleUnaryOperator;

public final class ToneScannerTest {
    private static final double CUT_TIME = 100;
    private static final int RECORDING_SECONDS = 200;
    /** Strengths of a propeller's first three harmonics. */
    private static final double[] HARMONICS = {1, 0.6, 0.4};
    private static final double LOUDNESS = 1.6;
    private static final double SPEED_OF_SOUND = 340;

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

        runner.test("a switch from one aircraft to the next is not a cut, but a faded edit is", () -> {
            Flyby first = new Flyby(109, 58, 25);
            Flyby second = new Flyby(116, 152, 25);
            ScanResult unedited = ToneScanner.scan(recordingOf(first, second, time -> 1, time -> 1));
            assertTrue(unedited.tones().size() == 2, "expected 2 tones, got " + unedited.tones().size());
            assertTrue(unedited.cuts().isEmpty(), "expected no cuts, got " + unedited.cuts());

            double fadeSeconds = 8;
            DoubleUnaryOperator fadeIn = time -> Math.clamp((time - CUT_TIME) / fadeSeconds + 0.5, 0, 1);
            DoubleUnaryOperator fadeOut = time -> 1 - fadeIn.applyAsDouble(time);
            ScanResult edited = ToneScanner.scan(recordingOf(first, second, fadeOut, fadeIn));
            assertTrue(edited.cuts().size() == 1, "expected 1 cut, got " + edited.cuts());
            assertNear(CUT_TIME, edited.cuts().get(0), fadeSeconds / 2);
        });

        runner.test("a fast, close pass is counted once, at the right time", () -> {
            double passTime = 45;
            double closestDistance = 150;
            ScanResult heard = ToneScanner.scan(recordingOfFastPass(110, passTime, 90, closestDistance));
            assertTrue(heard.passCount() == 1, "expected 1 pass, got " + heard.passCount());
            double heardTime = heard.tones().stream().flatMap(tone -> tone.passes().stream()).findFirst()
                .orElseThrow().time();
            assertNear(passTime + closestDistance / SPEED_OF_SOUND, heardTime, 2);
        });

        runner.test("a tune that steps downwards is not a pass", () -> {
            double[] notes = {130.8, 130.8, 130.8, 130.8, 123.5, 110, 98, 92.5, 92.5, 92.5, 92.5};
            ScanResult heard = ToneScanner.scan(recordingOfTune(notes, 30, 1));
            assertTrue(heard.passCount() == 0, "expected no passes, got " + heard.passCount());
        });
    }

    /**
     * An aircraft going by.
     *
     * @param pitch       pitch in Hz as it passes
     * @param passTime    seconds into the recording at which it passes
     * @param loudSeconds seconds from then until it has faded to 70 % of its greatest loudness
     */
    private record Flyby(double pitch, double passTime, double loudSeconds) {
        double pitchAt(double time) {
            return pitch * (1 - 0.13 * Math.tanh((time - passTime) / 8));
        }

        double loudnessAt(double time) {
            return LOUDNESS / Math.hypot(1, (time - passTime) / loudSeconds);
        }
    }

    /** Two aircraft in noise, each with its own volume over time. */
    private static float[] recordingOf(Flyby first, Flyby second, DoubleUnaryOperator firstVolume,
                                       DoubleUnaryOperator secondVolume) {
        Random random = new Random(8);
        float[] recording = new float[RECORDING_SECONDS * SAMPLE_RATE];
        double firstPhase = 0;
        double secondPhase = 0;
        for (int i = 0; i < recording.length; i++) {
            double time = i / (double) SAMPLE_RATE;
            firstPhase += 2 * Math.PI * first.pitchAt(time) / SAMPLE_RATE;
            secondPhase += 2 * Math.PI * second.pitchAt(time) / SAMPLE_RATE;
            recording[i] = (float) (random.nextGaussian()
                + firstVolume.applyAsDouble(time) * first.loudnessAt(time) * harmonicSum(firstPhase)
                + secondVolume.applyAsDouble(time) * second.loudnessAt(time) * harmonicSum(secondPhase));
        }
        return recording;
    }

    /**
     * An aircraft flying straight past in noise.
     *
     * @param passTime        seconds into the recording at which it is closest
     * @param speed           in metres per second
     * @param closestDistance in metres
     */
    private static float[] recordingOfFastPass(double pitch, double passTime, double speed, double closestDistance) {
        Random random = new Random(3);
        float[] recording = new float[90 * SAMPLE_RATE];
        double phase = 0;
        for (int i = 0; i < recording.length; i++) {
            double timeMade = timeMade(i / (double) SAMPLE_RATE - passTime, speed, closestDistance);
            double distance = Math.hypot(speed * timeMade, closestDistance);
            double recedingSpeed = speed * speed * timeMade / distance;
            phase += 2 * Math.PI * pitch / (1 + recedingSpeed / SPEED_OF_SOUND) / SAMPLE_RATE;
            double loudness = 2.5 * Math.min(1.5, 200 / distance);
            recording[i] = (float) (random.nextGaussian() + loudness * harmonicSum(phase));
        }
        return recording;
    }

    /** Notes played one after another in noise, with quiet before and after. Pitches are in Hz. */
    private static float[] recordingOfTune(double[] notes, double startTime, double secondsPerNote) {
        Random random = new Random(5);
        float[] recording = new float[90 * SAMPLE_RATE];
        double phase = 0;
        for (int i = 0; i < recording.length; i++) {
            recording[i] = (float) random.nextGaussian();
            int note = (int) Math.floor((i / (double) SAMPLE_RATE - startTime) / secondsPerNote);
            if (note >= 0 && note < notes.length) {
                phase += 2 * Math.PI * notes[note] / SAMPLE_RATE;
                recording[i] += (float) (LOUDNESS * harmonicSum(phase));
            }
        }
        return recording;
    }

    /** When a sound left the aircraft, from when it was heard. Both are in seconds after it was closest. */
    private static double timeMade(double timeHeard, double speed, double closestDistance) {
        double time = timeHeard;
        for (int i = 0; i < 30; i++) {
            time = timeHeard - Math.hypot(speed * time, closestDistance) / SPEED_OF_SOUND;
        }
        return time;
    }

    private static double harmonicSum(double phase) {
        double sum = 0;
        for (int i = 0; i < HARMONICS.length; i++) {
            sum += HARMONICS[i] * Math.sin((i + 1) * phase);
        }
        return sum;
    }

    /** One aircraft goes by at 50 s. After the cut there is another, which goes by at 150 s. */
    private static double pitchOfTwoAircraft(double time) {
        double pitch = 90 - 12 * Math.tanh((time - 50) / 8);
        return time > CUT_TIME ? pitch + 14 - 10 * Math.tanh((time - 150) / 8) : pitch;
    }
}
