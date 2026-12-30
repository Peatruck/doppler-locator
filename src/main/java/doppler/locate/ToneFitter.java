package doppler.locate;

import doppler.acoustics.DopplerModel;
import doppler.flight.AircraftState;
import doppler.geo.EnuPoint;
import doppler.geo.GeoPoint;
import doppler.geo.Terrain;
import doppler.search.CurveFit;
import doppler.tone.Tone;
import java.util.stream.IntStream;

/** Predicts the pitch curve that a flight would have made at a place, and fits it to a tone. */
record ToneFitter(Terrain terrain, DopplerModel doppler) {

    /**
     * Natural logarithm of the pitch heard at a place, relative to the engine's pitch. Null where the ground height
     * is unknown.
     *
     * @param clock Unix time at which the audio began
     * @param step  seconds between values
     */
    double[] predict(FlightLeg leg, Tone tone, GeoPoint place, double clock, int count, int step) {
        double ground = terrain.elevation(place);
        if (Double.isNaN(ground)) {
            return null;
        }
        EnuPoint listener = leg.frame().toEnu(place, ground + Terrain.LISTENER_HEIGHT);
        AircraftState emission = new AircraftState();
        double[] logRatio = new double[count];
        for (int i = 0; i < count; i++) {
            logRatio[i] = Math.log(doppler.pitchRatio(leg.path(), listener, clock + tone.start() + i * step, emission));
        }
        return logRatio;
    }

    /**
     * Finds when the audio must have begun for the leg to explain the tone at a place, or null when it cannot.
     *
     * @param clock Unix time around which to look
     * @param reach seconds to look to each side
     * @param step  seconds between the times tried, and between the values compared
     */
    LegFit fit(FlightLeg leg, Tone tone, GeoPoint place, double clock, int reach, int step) {
        double[] heard = everyNth(tone.logPitch(), step);
        int delays = 2 * reach / step;
        double[] predicted = predict(leg, tone, place, clock - reach, heard.length + delays, step);
        if (predicted == null) {
            return null;
        }
        CurveFit best = null;
        int bestDelay = 0;
        for (int delay = 0; delay <= delays; delay++) {
            CurveFit fit = CurveFit.compare(heard, predicted, delay);
            if (fit != null && (best == null || fit.misfit() < best.misfit())) {
                best = fit;
                bestDelay = delay;
            }
        }
        return best == null ? null : new LegFit(leg, best.misfit(), clock - reach + bestDelay * step, best.logPitch());
    }

    private static double[] everyNth(double[] values, int step) {
        if (step == 1) {
            return values;
        }
        int count = (values.length + step - 1) / step;
        return IntStream.range(0, count).mapToDouble(i -> values[i * step]).toArray();
    }
}
