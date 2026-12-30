package doppler.audio;

/** The form in which every part of the program handles sound: one channel at a low sample rate. */
public final class AudioSettings {
    /** Samples per second. Covers frequencies up to 500 Hz, which is enough for propeller tones and mains hum. */
    public static final int SAMPLE_RATE = 1000;

    private AudioSettings() {}
}
