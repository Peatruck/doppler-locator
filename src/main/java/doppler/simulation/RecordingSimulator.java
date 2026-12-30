package doppler.simulation;

import static doppler.audio.AudioSettings.SAMPLE_RATE;

import doppler.acoustics.DopplerModel;
import doppler.acoustics.SoundBlocking;
import doppler.flight.AircraftState;
import doppler.flight.FlightPath;
import doppler.geo.EnuPoint;
import doppler.geo.GeoPoint;
import doppler.geo.LocalFrame;
import doppler.geo.Terrain;
import java.util.Random;

/** Makes the sound that a microphone would record: a propeller tone, mains hum and background noise. */
final class RecordingSimulator {
    /** Seconds between calculations of pitch and loudness, which are interpolated in between. */
    private static final double CONTROL_STEP = 0.05;
    /** Metres at which the aircraft has the scenario's loudness. */
    private static final double REFERENCE_DISTANCE = 1000;

    private static final double MIN_PITCH = 80;
    private static final double PITCH_SPREAD = 40;
    /** Strengths of the propeller's first three harmonics. */
    private static final double[] PROPELLER_HARMONICS = {1, 0.6, 0.4};
    /** Engine speed wanders by about 0.1 % over about 10 s, which no flight data can predict. */
    private static final double PITCH_WANDER = 0.001;
    private static final double PITCH_WANDER_SECONDS = 10;

    /** Hum is between half and one and a half times as strong as the propeller. */
    private static final double MIN_HUM_STRENGTH = 0.5;
    private static final double[] HUM_HARMONICS = {0.4, 1, 0.3};
    private static final double MAINS_FREQUENCY = 50;
    private static final double MAINS_FREQUENCY_DEVIATION = 0.03;

    private static final double HISS_LEVEL = 0.87;
    /** Low-frequency noise: how much carries over from one sample to the next, and how much is added. */
    private static final double RUMBLE_PERSISTENCE = 0.97;
    private static final double RUMBLE_LEVEL = 0.12;

    private final Scenario scenario;
    private final Terrain terrain;
    private final DopplerModel doppler;
    private final Random random;

    RecordingSimulator(Scenario scenario, Terrain terrain, DopplerModel doppler, Random random) {
        this.scenario = scenario;
        this.terrain = terrain;
        this.doppler = doppler;
        this.random = random;
    }

    /** What reaches the listener, once per control step. Loudness is relative to the reference distance. */
    private record Arrival(double[] pitchRatio, double[] loudness) {}

    float[] record(FlightPath path, LocalFrame frame, GeoPoint listener) {
        Arrival arrival = arrivalAt(path, frame, listener);
        double pitch = MIN_PITCH + PITCH_SPREAD * random.nextDouble();
        double toneLevel = Math.sqrt(2) * Math.pow(10, scenario.signalToNoiseDb() / 20);
        double humLevel = toneLevel * (MIN_HUM_STRENGTH + random.nextDouble());
        double humFrequency = MAINS_FREQUENCY + MAINS_FREQUENCY_DEVIATION * random.nextGaussian();
        double wanderSamples = PITCH_WANDER_SECONDS * SAMPLE_RATE;

        double pitchError = 0;
        double propellerPhase = 0;
        double humPhase = 0;
        double rumble = 0;
        float[] samples = new float[scenario.seconds() * SAMPLE_RATE];
        for (int i = 0; i < samples.length; i++) {
            double position = (double) i / SAMPLE_RATE / CONTROL_STEP;
            pitchError += -pitchError / wanderSamples
                + PITCH_WANDER * Math.sqrt(2 / wanderSamples) * random.nextGaussian();
            propellerPhase += 2 * Math.PI * pitch * (1 + pitchError)
                * interpolate(arrival.pitchRatio, position) / SAMPLE_RATE;
            humPhase += 2 * Math.PI * humFrequency / SAMPLE_RATE;
            rumble = RUMBLE_PERSISTENCE * rumble + RUMBLE_LEVEL * random.nextGaussian();
            samples[i] = (float) (
                toneLevel * interpolate(arrival.loudness, position) * harmonicSum(PROPELLER_HARMONICS, propellerPhase)
                + humLevel * harmonicSum(HUM_HARMONICS, humPhase)
                + HISS_LEVEL * random.nextGaussian()
                + rumble);
        }
        return samples;
    }

    private Arrival arrivalAt(FlightPath path, LocalFrame frame, GeoPoint place) {
        double listenerHeight = terrain.elevation(place) + Terrain.LISTENER_HEIGHT;
        EnuPoint listener = frame.toEnu(place, listenerHeight);
        int steps = (int) (scenario.seconds() / CONTROL_STEP) + 2;
        double[] pitchRatio = new double[steps];
        double[] loudness = new double[steps];
        AircraftState emission = new AircraftState();
        for (int i = 0; i < steps; i++) {
            pitchRatio[i] = doppler.pitchRatio(path, listener, Simulator.START + i * CONTROL_STEP, emission);
            if (Double.isNaN(pitchRatio[i])) {
                throw new IllegalStateException("Simulated flight too short");
            }
            GeoPoint below = frame.toGeo(emission.east, emission.north);
            double aircraftHeight = emission.up - frame.toEnu(below, 0).up();
            double groundDistance = emission.horizontalDistanceTo(listener);
            double lossDb = SoundBlocking.lossDb(terrain, place, listenerHeight, below, aircraftHeight,
                Math.max(1, groundDistance));
            loudness[i] = REFERENCE_DISTANCE / Math.hypot(groundDistance, emission.up - listener.up())
                * SoundBlocking.amplitudeFactor(lossDb);
        }
        return new Arrival(pitchRatio, loudness);
    }

    private static double interpolate(double[] values, double position) {
        int before = (int) position;
        return values[before] + (position - before) * (values[before + 1] - values[before]);
    }

    private static double harmonicSum(double[] strengths, double phase) {
        double sum = 0;
        for (int i = 0; i < strengths.length; i++) {
            sum += strengths[i] * Math.sin((i + 1) * phase);
        }
        return sum;
    }
}
