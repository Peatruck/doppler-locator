package doppler.flight;

import static doppler.TestRunner.assertNear;
import static doppler.TestRunner.assertTrue;

import doppler.TestRunner;
import doppler.geo.GeoBox;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPOutputStream;

public final class FlightStoreTest {
    private static final double METRES_PER_FOOT = 0.3048;
    private static final double ELLIPSOID_DEPTH = 50;

    /** One aircraft: a good row, then rows that are stale, on the ground, without a GPS height, and outside the UK. */
    private static final String TRACE = """
        {"icao":"40abcd","t":"C208","timestamp":1000.5,"trace":[
        [0,52,-2,3000,100,90,0,600,null,"adsb",3200,640,null,null],
        [5,52,-1.99,3100,100,90,1,600,null,"adsb",3300,640,null,null],
        [10,52,-1.98,"ground",10,90,0,null,null,"adsb",null,null,null,null],
        [15,52,-1.97,3200,100,90,0,600,null,"adsb",null,null,null,null],
        [20,10,-1.96,3200,100,90,0,600,null,"adsb",3400,640,null,null]]}""";

    private FlightStoreTest() {}

    public static void addTo(TestRunner runner) {
        runner.testWithFiles("split archive: heights, unusable rows, area filter, and store round trip", folder -> {
            byte[] archive = tarOf("./traces/cd/trace_full_40abcd.json", gzip(TRACE));
            Path firstPart = folder.resolve("archive.aa");
            Path secondPart = folder.resolve("archive.ab");
            int split = 300; // inside the header, so that both parts are needed to read it
            Files.write(firstPart, Arrays.copyOf(archive, split));
            Files.write(secondPart, Arrays.copyOfRange(archive, split, archive.length));

            Path file = folder.resolve("day.flights");
            FlightStore.fromArchive(List.of(firstPart, secondPart), GeoBox.UK).write(file);
            FlightStore store = FlightStore.read(file);

            assertTrue(store.aircraft().size() == 1, "expected one aircraft");
            List<AircraftFix> fixes = store.aircraft().get(0).fixes();
            assertTrue(fixes.size() == 2, "expected two usable fixes");
            AircraftFix first = fixes.get(0);
            assertNear(3200 * METRES_PER_FOOT - ELLIPSOID_DEPTH, first.altitude(), 0.01);
            assertNear(3400 * METRES_PER_FOOT - ELLIPSOID_DEPTH, fixes.get(1).altitude(), 0.01);
            assertNear(1000.5, first.time(), 1e-9);
            assertNear(51.444, first.velocityEast(), 0.01); // 100 knots
            assertNear(640 * METRES_PER_FOOT / 60, first.velocityUp(), 1e-4);
            assertTrue(store.query(GeoBox.UK, 2000, 3000).isEmpty(), "outside the time window");
        });
    }

    private static byte[] gzip(String text) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new GZIPOutputStream(bytes)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }

    /** A tar archive holding one file: a header block, the content filled up to whole blocks, and two empty blocks. */
    private static byte[] tarOf(String name, byte[] content) {
        int blockSize = 512;
        int sizeOffset = 124;
        int typeOffset = 156;
        int contentBlocks = (content.length + blockSize - 1) / blockSize;
        byte[] tar = new byte[(1 + contentBlocks + 2) * blockSize];
        copyInto(tar, 0, name.getBytes(StandardCharsets.UTF_8));
        copyInto(tar, sizeOffset, String.format("%011o", content.length).getBytes(StandardCharsets.UTF_8));
        tar[typeOffset] = '0';
        copyInto(tar, blockSize, content);
        return tar;
    }

    private static void copyInto(byte[] target, int offset, byte[] source) {
        System.arraycopy(source, 0, target, offset, source.length);
    }
}
