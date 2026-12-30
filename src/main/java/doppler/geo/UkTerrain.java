package doppler.geo;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Ground heights for the whole UK at about 180 m, downloaded once and then cached. */
public final class UkTerrain implements Terrain {
    private static final int WIDTH = UkMapPixels.WIDTH;
    private static final int HEIGHT = UkMapPixels.HEIGHT;
    private static final int BUFFER_BYTES = 1 << 20;
    /** Keeps clamped positions just inside the last cell, so that a neighbour always exists. */
    private static final double EDGE_CLEARANCE = 1.01;

    /** Metres above sea level, row by row from the north-west; negative under the sea. */
    private final short[] heights;

    private UkTerrain(short[] heights) {
        this.heights = heights;
    }

    /** Reads the cache file, or downloads the heights and creates it. */
    public static UkTerrain load(Path cache) throws IOException {
        if (Files.exists(cache)) {
            return new UkTerrain(readCache(cache));
        }
        System.out.println("Fetching UK ground heights (first run only)...");
        short[] heights = TerrainTiles.download();
        writeCache(cache, heights);
        return new UkTerrain(heights);
    }

    private static short[] readCache(Path cache) throws IOException {
        short[] heights = new short[WIDTH * HEIGHT];
        try (var in = new DataInputStream(new BufferedInputStream(
                new GZIPInputStream(Files.newInputStream(cache)), BUFFER_BYTES))) {
            for (int i = 0; i < heights.length; i++) {
                heights[i] = in.readShort();
            }
        }
        return heights;
    }

    private static void writeCache(Path cache, short[] heights) throws IOException {
        Files.createDirectories(cache.toAbsolutePath().getParent());
        Path unfinished = cache.resolveSibling(cache.getFileName() + ".tmp");
        try (var out = new DataOutputStream(new BufferedOutputStream(
                new GZIPOutputStream(Files.newOutputStream(unfinished)), BUFFER_BYTES))) {
            for (short height : heights) {
                out.writeShort(height);
            }
        }
        Files.move(unfinished, cache, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Height of the ground in metres, or 0 over the sea. NaN outside the UK area. */
    @Override
    public double elevation(double latitude, double longitude) {
        double x = UkMapPixels.x(longitude);
        double y = UkMapPixels.y(latitude);
        if (!(x >= 0 && y >= 0 && x < WIDTH - 1 && y < HEIGHT - 1)) {
            return Double.NaN;
        }
        return Math.max(0, interpolate(x, y));
    }

    /** Height at a map pixel, negative under the sea. Positions off the map take the height at its edge. */
    double heightAtPixel(double x, double y) {
        return interpolate(
            Math.max(0, Math.min(WIDTH - EDGE_CLEARANCE, x)),
            Math.max(0, Math.min(HEIGHT - EDGE_CLEARANCE, y)));
    }

    private double interpolate(double x, double y) {
        int column = (int) x;
        int row = (int) y;
        int cell = row * WIDTH + column;
        return Interpolation.bilinear(heights[cell], heights[cell + 1],
            heights[cell + WIDTH], heights[cell + WIDTH + 1],
            x - column, y - row);
    }
}
