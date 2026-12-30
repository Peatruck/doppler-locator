package doppler.cli;

import doppler.acoustics.DopplerModel;
import doppler.audio.Spectrogram;
import doppler.audio.WavFile;
import doppler.flight.FlightCsv;
import doppler.geo.AsciiGridTerrain;
import doppler.geo.Terrain;
import doppler.search.SpectrumMatcher;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/** Finds where a clip was recorded when its start time is known closely and its flights are in a CSV file. */
public final class LocateCommand {
    private static final double DEFAULT_TEMPERATURE = 14;
    private static final double DEFAULT_TIME_ERROR = 1;
    /** Limits in Hz on the engine pitches that may be asked for. */
    private static final double LOWEST_PITCH = 30;
    private static final double HIGHEST_PITCH = 300;
    private static final int MATCHES_SHOWN = 5;

    private LocateCommand() {}

    public static void run(String[] arguments) throws IOException {
        Options options = new Options(arguments, 1, "--wav", "--start", "--flights", "--dem",
            "--time-error", "--min-pitch", "--max-pitch", "--range", "--temperature", "--wind-east", "--wind-north")
            .require("--wav", "--start", "--flights");
        SpectrumMatcher.Config config = readConfig(options);
        if (!options.has("--dem")) {
            System.out.println("No --dem given: assuming ground at 0 m everywhere, which will bias the result.");
        }
        Terrain terrain = options.has("--dem") ? AsciiGridTerrain.read(options.path("--dem"))
            : (latitude, longitude) -> 0;
        Spectrogram spectrogram = new Spectrogram(WavFile.read(options.path("--wav")));
        List<SpectrumMatcher.Match> matches = new SpectrumMatcher(spectrogram, terrain, config)
            .locate(FlightCsv.read(options.path("--flights")), MATCHES_SHOWN);
        print(matches);
    }

    private static SpectrumMatcher.Config readConfig(Options options) {
        double minPitch = options.number("--min-pitch", SpectrumMatcher.Config.DEFAULT_MIN_PITCH);
        double maxPitch = options.number("--max-pitch", SpectrumMatcher.Config.DEFAULT_MAX_PITCH);
        double timeError = options.number("--time-error", DEFAULT_TIME_ERROR);
        if (!(minPitch >= LOWEST_PITCH && maxPitch > minPitch && maxPitch <= HIGHEST_PITCH && timeError >= 0)) {
            throw new IllegalArgumentException("Need 30 <= min-pitch < max-pitch <= 300 and time-error >= 0");
        }
        DopplerModel doppler = DopplerModel.withWind(options.number("--temperature", DEFAULT_TEMPERATURE),
            options.number("--wind-east", 0), options.number("--wind-north", 0));
        return new SpectrumMatcher.Config(Times.read(options, "--start"), timeError, doppler, minPitch, maxPitch,
            options.number("--range", SpectrumMatcher.Config.DEFAULT_RANGE), true);
    }

    private static void print(List<SpectrumMatcher.Match> matches) {
        if (matches.isEmpty()) {
            System.out.println("No flight in the file covers this clip and terrain.");
        }
        for (SpectrumMatcher.Match match : matches) {
            System.out.printf(Locale.ROOT,
                "%.5f, %.5f  score %.1f  flight %s  pitch %.1f Hz  slant range %.0f m  clock %+.2f s%n",
                match.place().latitude(), match.place().longitude(), match.score(), match.flight().id(), match.pitch(),
                match.slantRange(), match.clockShift());
        }
        if (matches.size() > 1) {
            System.out.printf(Locale.ROOT, "Lead over runner-up: %.1f. A small lead means the answer is ambiguous.%n",
                matches.get(0).score() - matches.get(1).score());
        }
    }
}
