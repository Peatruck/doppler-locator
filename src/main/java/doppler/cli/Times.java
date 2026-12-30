package doppler.cli;

import doppler.flight.UnixTime;
import doppler.locate.SearchWindow;
import java.time.Instant;

/** Reads times from options. */
final class Times {
    private Times() {}

    static double read(Options options, String name) {
        return UnixTime.of(Instant.parse(options.text(name)));
    }

    /** The window between --from and --to. */
    static SearchWindow window(Options options) {
        SearchWindow window = new SearchWindow(read(options, "--from"), read(options, "--to"));
        if (window.to() <= window.from()) {
            throw new IllegalArgumentException("--to must be later than --from");
        }
        return window;
    }
}
