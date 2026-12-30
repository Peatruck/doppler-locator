package doppler.geo;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.Arrays;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;

/** Downloads UK ground heights from the public Terrain Tiles on AWS, which store heights as image colours. */
final class TerrainTiles {
    private static final String TILE_URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/%d/%d/%d.png";
    private static final int MAX_RETRIES = 3;
    private static final int WIDTH = UkMapPixels.WIDTH;
    private static final int HEIGHT = UkMapPixels.HEIGHT;
    private static final int TILE_SIZE = UkMapPixels.TILE_SIZE;

    /** The "terrarium" format stores (height + offset) as red * 256 + green + blue / 256. */
    private static final double TERRARIUM_OFFSET = 32768;
    private static final int MAX_HEIGHT = 9999;
    /** A cell this many metres from the middle of its neighbours is corrupt: no UK slope is so steep. */
    private static final int MAX_STEP_BETWEEN_CELLS = 250;

    private TerrainTiles() {}

    /** Heights of every pixel of {@link UkMapPixels}, row by row. */
    static short[] download() throws IOException {
        short[] heights = new short[WIDTH * HEIGHT];
        try {
            IntStream.range(0, UkMapPixels.TILES_ACROSS * UkMapPixels.TILES_DOWN).parallel()
                .forEach(tile -> copyTile(tile % UkMapPixels.TILES_ACROSS, tile / UkMapPixels.TILES_ACROSS, heights));
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        replaceCorruptCells(heights);
        return heights;
    }

    private static void copyTile(int tileColumn, int tileRow, short[] heights) {
        BufferedImage image = fetch(UkMapPixels.FIRST_TILE_X + tileColumn, UkMapPixels.FIRST_TILE_Y + tileRow);
        for (int y = 0; y < TILE_SIZE; y++) {
            for (int x = 0; x < TILE_SIZE; x++) {
                long height = Math.round(decodeHeight(image.getRGB(x, y)));
                heights[(tileRow * TILE_SIZE + y) * WIDTH + tileColumn * TILE_SIZE + x] =
                    (short) Math.max(-MAX_HEIGHT, Math.min(MAX_HEIGHT, height));
            }
        }
    }

    private static double decodeHeight(int rgb) {
        int red = rgb >> 16 & 0xFF;
        int green = rgb >> 8 & 0xFF;
        int blue = rgb & 0xFF;
        return red * 256 + green + blue / 256.0 - TERRARIUM_OFFSET;
    }

    private static BufferedImage fetch(int tileX, int tileY) {
        String url = TILE_URL.formatted(UkMapPixels.ZOOM, tileX, tileY);
        for (int retries = 0; ; retries++) {
            try (InputStream in = URI.create(url).toURL().openStream()) {
                BufferedImage image = ImageIO.read(in);
                if (image != null) {
                    return image;
                }
                throw new IOException("unreadable tile " + url);
            } catch (IOException e) {
                if (retries == MAX_RETRIES) {
                    throw new UncheckedIOException(e);
                }
            }
        }
    }

    /** The source has a few corrupt pixels: replaces any that differ wildly from the cells around them. */
    private static void replaceCorruptCells(short[] heights) {
        short[] original = heights.clone();
        for (int y = 1; y < HEIGHT - 1; y++) {
            for (int x = 1; x < WIDTH - 1; x++) {
                int cell = y * WIDTH + x;
                int neighbourMedian = neighbourMedian(original, cell);
                if (Math.abs(original[cell] - neighbourMedian) > MAX_STEP_BETWEEN_CELLS) {
                    heights[cell] = (short) neighbourMedian;
                }
            }
        }
    }

    private static int neighbourMedian(short[] heights, int cell) {
        int above = cell - WIDTH;
        int below = cell + WIDTH;
        short[] neighbours = {
            heights[above - 1], heights[above], heights[above + 1],
            heights[cell - 1], heights[cell + 1],
            heights[below - 1], heights[below], heights[below + 1]};
        Arrays.sort(neighbours);
        return (neighbours[3] + neighbours[4]) / 2;
    }
}
