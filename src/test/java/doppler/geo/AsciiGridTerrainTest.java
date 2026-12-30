package doppler.geo;

import static doppler.TestRunner.assertFails;
import static doppler.TestRunner.assertNear;
import static doppler.TestRunner.assertTrue;

import doppler.TestRunner;
import java.nio.file.Files;
import java.nio.file.Path;

public final class AsciiGridTerrainTest {
    private AsciiGridTerrainTest() {}

    public static void addTo(TestRunner runner) {
        runner.testWithFiles("DEM file: orientation, interpolation, edges and wrong units", folder -> {
            Path file = folder.resolve("dem.asc");
            String header = """
                ncols 2
                nrows 2
                xllcenter -2
                yllcenter 52
                cellsize 1
                NODATA_value -9999
                """;
            Files.writeString(file, header + "10 20\n30 40\n");
            Terrain terrain = AsciiGridTerrain.read(file);
            assertNear(10, terrain.elevation(53, -2), 1e-6);
            assertNear(40, terrain.elevation(52, -1), 1e-6);
            assertNear(25, terrain.elevation(52.5, -1.5), 1e-6);
            assertTrue(Double.isNaN(terrain.elevation(54, -2)), "outside should be unknown");

            Files.writeString(file, header.replace("-2", "400000") + "1 2 3 4");
            assertFails("reproject", () -> AsciiGridTerrain.read(file));
        });
    }
}
