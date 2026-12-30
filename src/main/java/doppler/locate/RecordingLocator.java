package doppler.locate;

import static doppler.audio.AudioSettings.SAMPLE_RATE;

import doppler.acoustics.DopplerModel;
import doppler.audio.MediaReader;
import doppler.audio.Spectrogram;
import doppler.flight.FlightStore;
import doppler.flight.FlightTrack;
import doppler.flight.UnixTime;
import doppler.geo.GeoBox;
import doppler.geo.Terrain;
import doppler.tone.ScanResult;
import doppler.tone.ToneScanner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Runs the whole job on one video: what can be heard, when it was recorded, and where in the UK that points to. */
public final class RecordingLocator {
    private static final int MIN_RECORDING_SECONDS = 25;
    /** Seconds by which a start time taken from hum may be wrong. */
    private static final double HUM_TIME_ERROR = 15;
    /** With a longer window than this, in seconds, one pass is unlikely to settle the place. */
    private static final double CLOSELY_KNOWN_WINDOW = 900;
    /** Long windows are searched in blocks of this many seconds. */
    private static final double BLOCK_SECONDS = 4 * UnixTime.SECONDS_PER_HOUR;
    /** Seconds of flight data read beyond each block, at both ends. */
    private static final double FLIGHT_MARGIN = 600;
    private static final int PLACES_PER_BLOCK = 150;

    private final DataFolder data;
    private final Terrain terrain;
    private final DopplerModel doppler;

    public RecordingLocator(DataFolder data, Terrain terrain, DopplerModel doppler) {
        this.data = data;
        this.terrain = terrain;
        this.doppler = doppler;
    }

    /** Locates a video or sound file that started recording within the window. */
    public LocationResult locate(Path file, SearchWindow givenWindow) throws IOException {
        float[] samples = MediaReader.read(file);
        if (samples.length < MIN_RECORDING_SECONDS * SAMPLE_RATE) {
            throw new IOException("The sound lasts only " + samples.length / SAMPLE_RATE + " s; at least "
                + MIN_RECORDING_SECONDS + " s is needed");
        }
        List<String> notes = new ArrayList<>();
        ScanResult scan = ToneScanner.scan(samples);
        HumTiming hum = new HumTimer(data).time(samples, scan, givenWindow);
        SearchWindow window = hum.isTimed() ? windowFromHum(hum) : givenWindow;
        if (hum.track().audible() && !hum.isTimed()) {
            notes.add(hum.bestMatch() == null
                ? "Mains hum was heard, but there is no grid data for that time in " + data.gridFolder() + "."
                : "Mains hum was heard, but no time in the grid data clearly fits it.");
        }

        FlightSearch search = new FlightSearch(scan, window);
        Verdict verdict = Verdict.NOT_SEARCHED;
        if (scan.passCount() == 0) {
            notes.add("No aircraft was heard going by, so there is nothing to place the recording with.");
        } else {
            boolean isTimeVague = !hum.isTimed() && (!window.isKnown() || window.length() > CLOSELY_KNOWN_WINDOW);
            if (scan.passCount() == 1 && isTimeVague) {
                notes.add("Only one aircraft pass was heard and the time is not known closely, "
                    + "so several places will probably fit.");
            }
            search.run();
            if (search.foundFlights) {
                verdict = Verdict.of(search.places);
            } else {
                notes.add("There is no flight data for that time in " + data.root()
                    + ". Add a day with the import command.");
            }
        }
        return new LocationResult(file, scan, new Spectrogram(samples), hum, window, verdict,
            search.places, search.cells, search.explained, search.pointsTried, notes);
    }

    private static SearchWindow windowFromHum(HumTiming hum) {
        double start = hum.recordingStart();
        // Cuts before the measured stretch may have removed time, so the recording may have begun earlier.
        double removedByCuts = hum.stretchStart() > 0 ? PlaceSearch.MAX_CUT_SECONDS : 0;
        return new SearchWindow(start - HUM_TIME_ERROR - removedByCuts, start + HUM_TIME_ERROR);
    }

    /** Searches all the flight data for the window, and gathers what each block of time gives. */
    private final class FlightSearch {
        private final ScanResult scan;
        private final SearchWindow window;

        private boolean foundFlights;
        private List<Place> places = new ArrayList<>();
        private List<MisfitCell> cells = List.of();
        private List<ExplainedTone> explained = List.of();
        private long pointsTried;
        private double bestEvidence = Double.NEGATIVE_INFINITY;

        FlightSearch(ScanResult scan, SearchWindow window) {
            this.scan = scan;
            this.window = window;
        }

        void run() throws IOException {
            for (DataFolder.DatedFile day : data.flightDays(window)) {
                FlightStore store = FlightStore.read(day.path());
                SearchWindow dayWindow = window.within(day.start(), day.end());
                for (double start = dayWindow.from(); start < dayWindow.to(); start += BLOCK_SECONDS) {
                    searchBlock(store, new SearchWindow(start, Math.min(dayWindow.to(), start + BLOCK_SECONDS)));
                }
            }
            places.sort(Comparator.comparingDouble(Place::evidence).reversed());
        }

        private void searchBlock(FlightStore store, SearchWindow block) {
            double latestEnd = block.to() + scan.seconds() + PlaceSearch.MAX_CUT_SECONDS;
            List<FlightTrack> flights = store.query(GeoBox.UK, block.from() - FLIGHT_MARGIN, latestEnd + FLIGHT_MARGIN);
            if (flights.isEmpty()) {
                return;
            }
            foundFlights = true;
            PlaceSearch search = new PlaceSearch(scan.tones(), flights, terrain, doppler, block);
            PlaceSearch.Answer answer = search.solve(PLACES_PER_BLOCK);
            pointsTried += answer.pointsTried();
            places.addAll(answer.places());
            if (!answer.places().isEmpty() && answer.places().get(0).evidence() > bestEvidence) {
                Place best = answer.places().get(0);
                bestEvidence = best.evidence();
                cells = answer.cells();
                explained = search.explain(best);
            }
        }
    }
}
