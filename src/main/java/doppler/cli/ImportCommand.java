package doppler.cli;

import doppler.flight.FlightStore;
import doppler.geo.GeoBox;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/** Keeps the UK flights from an adsb.lol daily archive. */
public final class ImportCommand {
    private ImportCommand() {}

    public static void run(String[] arguments) throws IOException {
        Options options = new Options(arguments, 1, "--archive", "--out").require("--archive", "--out");
        List<Path> parts = Arrays.stream(options.text("--archive").split(",")).map(Path::of).toList();
        FlightStore store = FlightStore.fromArchive(parts, GeoBox.UK);
        store.write(options.path("--out"));
        System.out.println("Kept " + store.aircraft().size() + " aircraft seen over the UK.");
    }
}
