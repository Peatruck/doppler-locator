package doppler.flight;

import java.time.Instant;
import java.time.LocalDate;

/** Times as seconds since the start of 1970, UTC, which is how the whole program counts them. */
public final class UnixTime {
    public static final int SECONDS_PER_MINUTE = 60;
    public static final int SECONDS_PER_HOUR = 60 * SECONDS_PER_MINUTE;
    public static final int SECONDS_PER_DAY = 24 * SECONDS_PER_HOUR;

    private static final double NANOSECONDS_PER_SECOND = 1e9;

    private UnixTime() {}

    public static double of(Instant instant) {
        return instant.getEpochSecond() + instant.getNano() / NANOSECONDS_PER_SECOND;
    }

    /** Midnight UTC at the start of the day. */
    public static long startOf(LocalDate day) {
        return day.toEpochDay() * SECONDS_PER_DAY;
    }
}
