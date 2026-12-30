package doppler.flight;

import static doppler.TestRunner.assertFails;
import static doppler.TestRunner.assertNear;

import doppler.TestRunner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class FlightCsvTest {
    private static final String HEADER = "flight_id,time,lat,lon,alt_m,speed_mps,track_deg,vrate_mps\n";

    private FlightCsvTest() {}

    public static void addTo(TestRunner runner) {
        runner.testWithFiles("flight file: both time formats, headings, and bad rows", folder -> {
            Path file = folder.resolve("flights.csv");
            Files.writeString(file, HEADER
                + "X,2026-01-01T00:00:01Z,52,-1,500,80,90,1\n"
                + "X,1767225600,52,-1.1,490,80,90,1\n");
            List<AircraftFix> fixes = FlightCsv.read(file).get(0).fixes();
            assertNear(1, fixes.get(1).time() - fixes.get(0).time(), 1e-9);
            assertNear(80, fixes.get(0).velocityEast(), 1e-9);
            assertNear(0, fixes.get(0).velocityNorth(), 1e-9);

            Files.writeString(file, HEADER + "X,1,52,-1,,80,90,1\n");
            assertFails("line 2", () -> FlightCsv.read(file));
        });
    }
}
