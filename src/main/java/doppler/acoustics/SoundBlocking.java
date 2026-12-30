package doppler.acoustics;

import doppler.geo.GeoPoint;
import doppler.geo.Terrain;

/** Estimates how much hills quieten a sound (Maekawa's formula for a single edge). */
public final class SoundBlocking {
    private static final double SAMPLE_SPACING = 100;
    private static final double MIN_SAMPLES = 4;
    private static final double MAX_SAMPLES = 60;
    /** Wavelength in metres of a typical 100 Hz propeller tone. */
    private static final double WAVELENGTH = 3.4;
    /** Limit in dB, because sound also bends and scatters over ridges. */
    private static final double MAX_LOSS = 25;

    private SoundBlocking() {}

    /**
     * Extra loss in dB where ground rises above the straight path between listener and source, or 0 where none does.
     * Heights are in metres above sea level, and groundDistance is the horizontal distance between the two.
     */
    public static double lossDb(Terrain terrain, GeoPoint listener, double listenerHeight,
                                GeoPoint source, double sourceHeight, double groundDistance) {
        double longestDetour = 0;
        int samples = (int) Math.max(MIN_SAMPLES, Math.min(MAX_SAMPLES, groundDistance / SAMPLE_SPACING));
        for (int i = 1; i < samples; i++) {
            double fraction = (double) i / samples;
            double ground = terrain.elevation(
                listener.latitude() + fraction * (source.latitude() - listener.latitude()),
                listener.longitude() + fraction * (source.longitude() - listener.longitude()));
            double obstruction = ground - (listenerHeight + fraction * (sourceHeight - listenerHeight));
            if (obstruction > 0) {
                double fromListener = fraction * groundDistance;
                double fromSource = groundDistance - fromListener;
                double detour = obstruction * obstruction / 2 * (1 / fromListener + 1 / fromSource);
                longestDetour = Math.max(longestDetour, detour);
            }
        }
        if (longestDetour == 0) {
            return 0;
        }
        double fresnelNumber = 2 * longestDetour / WAVELENGTH;
        // Maekawa's formula for sound bending over a thin barrier.
        return Math.min(MAX_LOSS, 10 * Math.log10(3 + 20 * fresnelNumber));
    }

    /** Factor by which a loss in dB reduces a sound's amplitude. */
    public static double amplitudeFactor(double lossDb) {
        return Math.pow(10, -lossDb / 20);
    }
}
