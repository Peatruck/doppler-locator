package doppler.report;

import doppler.locate.HeardTone;
import doppler.locate.LocationResult;
import doppler.locate.Place;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;

/** Puts the findings into words. */
public final class ReportText {
    private static final DateTimeFormatter TIME_FORMAT =
        DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss 'UTC'", Locale.UK).withZone(ZoneOffset.UTC);
    private static final int PLACES_IN_SUMMARY = 3;

    private ReportText() {}

    /** What can be heard. */
    static String category(LocationResult result) {
        int passes = result.scan().passCount();
        String passText = switch (passes) {
            case 0 -> "No Doppler passes";
            case 1 -> "1 Doppler pass";
            default -> passes + " Doppler passes";
        };
        return passText + ", mains hum " + (result.hum().track().audible() ? "audible" : "not audible");
    }

    static String headline(LocationResult result) {
        return switch (result.verdict()) {
            case STRONG -> "Best match: " + coordinates(result.places().get(0));
            case SEVERAL -> "Not certain: no place is clearly ahead";
            case NONE -> "No known flight explains this sound";
            case NOT_SEARCHED -> result.hum().isTimed()
                ? "Recorded " + time(result.hum().recordingStart()) + ", place unknown"
                : "This recording could not be placed";
        };
    }

    static String detail(LocationResult result) {
        return switch (result.verdict()) {
            case STRONG -> "Recording began about " + time(result.places().get(0).start())
                + ". One place fits clearly better than every other tried.";
            case SEVERAL -> "The leading place is " + coordinates(result.places().get(0))
                + ", starting about " + time(result.places().get(0).start())
                + ", but it may be a coincidence. A closer time or a longer clip would settle it.";
            case NONE -> "The aircraft may not have been broadcasting its position, "
                + "or the recording may be from another time. "
                + "The places below are only the least bad, so do not rely on them.";
            case NOT_SEARCHED -> String.join(" ", result.notes());
        };
    }

    /** All the findings as a few lines of plain text. */
    public static String summary(LocationResult result) {
        StringBuilder text = new StringBuilder()
            .append(category(result)).append('\n')
            .append(headline(result)).append('\n')
            .append(detail(result));
        if (result.hum().isTimed()) {
            text.append("\nMains hum puts the start at ").append(time(result.hum().recordingStart()));
        }
        if (result.wasSearched()) {
            result.notes().forEach(note -> text.append('\n').append(note));
        }
        result.places().stream().limit(PLACES_IN_SUMMARY).forEach(place -> text.append(String.format(Locale.ROOT,
            "%n  %s  misfit %s  start %s  %s",
            coordinates(place), percent(place.misfit()), time(place.start()), flights(place))));
        return text.toString();
    }

    static String coordinates(Place place) {
        return String.format(Locale.ROOT, "%.5f, %.5f", place.point().latitude(), place.point().longitude());
    }

    static String percent(double fraction) {
        return String.format(Locale.ROOT, "%.2f%%", 100 * fraction);
    }

    static String time(double unixTime) {
        return TIME_FORMAT.format(Instant.ofEpochSecond(Math.round(unixTime)));
    }

    /** The flights that explain the sound at a place. */
    static String flights(Place place) {
        return place.tones().stream()
            .map(HeardTone::flight)
            .filter(Objects::nonNull)
            .distinct()
            .map(flight -> flight.endsWith("/") ? flight + "unknown type" : flight)
            .collect(Collectors.joining(", "));
    }
}
