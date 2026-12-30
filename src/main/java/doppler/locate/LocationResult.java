package doppler.locate;

import doppler.audio.Spectrogram;
import doppler.tone.ScanResult;
import java.nio.file.Path;
import java.util.List;

/**
 * Everything learned about one recording.
 *
 * @param window      when the recording may have started, after using any hum
 * @param places      best first
 * @param cells       misfit in the squares around the best place
 * @param explained   what the best place's flights should have sounded like
 * @param pointsTried how many positions were tested beside flights
 * @param notes       sentences for the reader about what limited the search
 */
public record LocationResult(Path file, ScanResult scan, Spectrogram spectrogram, HumTiming hum, SearchWindow window,
                             Verdict verdict, List<Place> places, List<MisfitCell> cells,
                             List<ExplainedTone> explained, long pointsTried, List<String> notes) {
    public boolean wasSearched() {
        return verdict != Verdict.NOT_SEARCHED;
    }
}
