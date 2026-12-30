package doppler.cli;

import static doppler.audio.AudioSettings.SAMPLE_RATE;

import doppler.acoustics.DopplerModel;
import doppler.audio.Spectrogram;
import doppler.audio.WavFile;
import doppler.flight.FlightStore;
import doppler.flight.FlightTrack;
import doppler.geo.AsciiGridTerrain;
import doppler.geo.GeoBox;
import doppler.geo.Terrain;
import doppler.locate.SearchWindow;
import doppler.search.CurveSearch;
import doppler.tone.ToneTracer;
import java.io.IOException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Finds aircraft, place and time together when the start of a clip is only roughly known. */
public final class SearchCommand {
    private static final double DEFAULT_TEMPERATURE = 20;
    private static final double DEFAULT_MAX_ALTITUDE = 5000;
    /** Ground height assumed everywhere when no heights are given: typical of lowland England. */
    private static final double DEFAULT_GROUND_HEIGHT = 80;
    private static final int MIN_CLIP_SECONDS = 30;
    /** Seconds of flight data used before and after the clip. */
    private static final double FLIGHT_MARGIN = 60;
    private static final double RANGE = 8000;
    private static final double GRID_SPACING = 1000;
    private static final int HITS_SHOWN = 5;

    private SearchCommand() {}

    public static void run(String[] arguments) throws IOException {
        Options options = new Options(arguments, 1,
            "--wav", "--from", "--to", "--flights", "--skip", "--length", "--dem", "--max-altitude", "--temperature")
            .require("--wav", "--from", "--to", "--flights");
        SearchWindow window = Times.window(options);
        float[] clip = readClip(options);
        double[] curve = ToneTracer.trace(new Spectrogram(clip));
        Terrain terrain = options.has("--dem") ? AsciiGridTerrain.read(options.path("--dem"))
            : (latitude, longitude) -> DEFAULT_GROUND_HEIGHT;
        double maxAltitude = options.number("--max-altitude", DEFAULT_MAX_ALTITUDE);
        DopplerModel doppler = DopplerModel.stillAir(options.number("--temperature", DEFAULT_TEMPERATURE));

        double latestEnd = window.to() + clip.length / SAMPLE_RATE;
        List<FlightTrack> flights = FlightStore.read(options.path("--flights"))
            .query(GeoBox.UK, window.from() - FLIGHT_MARGIN, latestEnd + FLIGHT_MARGIN).stream()
            .filter(flight -> flight.fixes().stream().anyMatch(fix -> fix.altitude() < maxAltitude))
            .toList();
        System.out.println("Comparing with " + flights.size() + " UK flights...");

        double toFirstValue = ToneTracer.FIRST_VALUE_TIME;
        List<CurveSearch.Hit> hits =
            new CurveSearch(curve, window.from() + toFirstValue, window.to() + toFirstValue, terrain, doppler)
                .search(flights, new CurveSearch.Extent(maxAltitude, RANGE, GRID_SPACING), HITS_SHOWN);
        for (CurveSearch.Hit hit : hits) {
            System.out.printf(Locale.ROOT, "misfit %.2f%%  %.5f, %.5f  flight %s  stretch starts %s  pitch %.1f Hz%n",
                100 * hit.misfit(), hit.place().latitude(), hit.place().longitude(), hit.flight().id(),
                Instant.ofEpochSecond(Math.round(hit.start() - toFirstValue)), hit.pitch());
        }
    }

    /** The part of the file chosen by --skip and --length. */
    private static float[] readClip(Options options) throws IOException {
        float[] samples = WavFile.read(options.path("--wav"));
        int skip = (int) options.number("--skip", 0);
        int length = (int) options.number("--length", samples.length / SAMPLE_RATE - skip);
        if (skip < 0 || length < MIN_CLIP_SECONDS || (skip + length) * SAMPLE_RATE > samples.length) {
            throw new IllegalArgumentException("Need at least " + MIN_CLIP_SECONDS + " s of audio inside the clip");
        }
        return Arrays.copyOfRange(samples, skip * SAMPLE_RATE, (skip + length) * SAMPLE_RATE);
    }
}
