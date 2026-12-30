package doppler.tone;

import doppler.audio.Spectrogram;

/** The range of frequencies in which propeller tones are looked for. */
public final class PropellerBand {
    public static final double LOWEST_PITCH = 55;
    public static final double HIGHEST_PITCH = 170;

    static final int FIRST_BIN = (int) Spectrogram.binPosition(LOWEST_PITCH);
    static final int BINS = Spectrogram.binsBetween(LOWEST_PITCH, HIGHEST_PITCH);

    /** Most that a tone's pitch may move between frames: 1.2 %, or 4.8 % per second. */
    static final int MAX_BIN_STEP = 6;
    /** Brightness that a tone must gain to be worth following across each bin of movement. */
    static final float COST_PER_BIN = 0.15f;

    private PropellerBand() {}
}
