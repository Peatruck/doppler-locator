package doppler.cli;

import doppler.acoustics.DopplerModel;
import doppler.audio.MediaReader;
import doppler.flight.UnixTime;
import doppler.geo.UkTerrain;
import doppler.locate.DataFolder;
import doppler.locate.LocationResult;
import doppler.locate.RecordingLocator;
import doppler.locate.SearchWindow;
import doppler.report.HtmlReport;
import doppler.report.ReportText;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/** Says what can be heard in a video or sound file and where in the UK it was recorded, and writes a report. */
public final class FindCommand {
    private static final ZoneId UK_TIME = ZoneId.of("Europe/London");
    private static final double DEFAULT_TEMPERATURE = 18;

    private FindCommand() {}

    public static void run(String[] arguments) throws IOException {
        Path file = Path.of(arguments[1]);
        Options options = new Options(arguments, 2, "--from", "--to", "--date", "--data", "--report", "--temperature");
        SearchWindow window = readWindow(options);
        DataFolder data = findData(options);
        Path report = options.has("--report") ? options.path("--report") : defaultReport(file);

        long startNanos = System.nanoTime();
        UkTerrain terrain = UkTerrain.load(data.terrainFile());
        DopplerModel doppler = DopplerModel.stillAir(options.number("--temperature", DEFAULT_TEMPERATURE));
        LocationResult result = new RecordingLocator(data, terrain, doppler).locate(file, window);
        HtmlReport.write(report, result, terrain);

        System.out.println(ReportText.summary(result));
        String creationTime = MediaReader.creationTime(file);
        if (!window.isKnown() && creationTime != null) {
            System.out.println("The file says it was made at " + creationTime + "; try that day with --date.");
        }
        System.out.printf(Locale.ROOT, "Report: %s  (%.0f s)%n", report.toAbsolutePath(),
            (System.nanoTime() - startNanos) / 1e9);
    }

    private static SearchWindow readWindow(Options options) {
        if (options.has("--from") != options.has("--to")) {
            throw new IllegalArgumentException("--from and --to go together");
        }
        try {
            if (options.has("--from")) {
                return Times.window(options);
            }
            if (options.has("--date")) {
                LocalDate day = LocalDate.parse(options.text("--date"));
                return new SearchWindow(startOfUkDay(day), startOfUkDay(day.plusDays(1)));
            }
            return SearchWindow.UNKNOWN;
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Dates look like 2026-01-31, and times like 2026-01-31T12:00:00Z");
        }
    }

    private static double startOfUkDay(LocalDate day) {
        Instant midnight = day.atStartOfDay(UK_TIME).toInstant();
        return UnixTime.of(midnight);
    }

    private static DataFolder findData(Options options) {
        Path project = Path.of(System.getProperty("doppler.home", ".")).toAbsolutePath().normalize();
        Path folder = options.has("--data") ? options.path("--data")
            : project.resolveSibling("doppler-data").resolve("uk");
        if (!Files.isDirectory(folder)) {
            throw new IllegalArgumentException("No data folder at " + folder.toAbsolutePath());
        }
        return new DataFolder(folder);
    }

    private static Path defaultReport(Path file) {
        String nameWithoutExtension = file.getFileName().toString().replaceFirst("[.][^.]*$", "");
        return Path.of(nameWithoutExtension + "-report.html");
    }
}
