package doppler.geo;

import java.awt.image.BufferedImage;

/** Draws a pale map of the ground, shaded as if lit from one corner, to sit behind other marks. */
public final class ReliefMap {
    private static final int SEA_COLOUR = 0xe9eff5;
    /** Heights below this are drawn as sea. Slightly negative, so that low-lying land stays land. */
    private static final double SEA_LEVEL = -3;

    private static final double FLAT_GROUND_GREY = 226;
    private static final double DARKEST_GREY = 188;
    private static final double LIGHTEST_GREY = 246;
    /** How much less blue than red and green the land is, which gives it a faint warm tint. */
    private static final int WARM_TINT = 5;
    /** Grey levels per metre of height difference. Zoomed-out maps span more height per pixel, so they need less. */
    private static final double SHADING_ZOOMED_OUT = 0.16;
    private static final double SHADING_ZOOMED_IN = 0.5;

    private ReliefMap() {}

    /** Draws the given area of {@link UkMapPixels}, scaled to the given width. */
    public static BufferedImage draw(UkTerrain terrain, double left, double top, double right, double bottom,
        int width) {
        int height = (int) Math.round(width * (bottom - top) / (right - left));
        double scale = (right - left) / width;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int row = 0; row < height; row++) {
            for (int column = 0; column < width; column++) {
                image.setRGB(column, row,
                    colour(terrain, left + (column + 0.5) * scale, top + (row + 0.5) * scale, scale));
            }
        }
        return image;
    }

    private static int colour(UkTerrain terrain, double x, double y, double scale) {
        double height = terrain.heightAtPixel(x, y);
        if (height < SEA_LEVEL) {
            return SEA_COLOUR;
        }
        double sampleDistance = Math.max(1, scale);
        double rise = terrain.heightAtPixel(x + sampleDistance, y + sampleDistance) - height;
        double shading = scale > 1 ? SHADING_ZOOMED_OUT : SHADING_ZOOMED_IN;
        int grey = (int) Math.max(DARKEST_GREY, Math.min(LIGHTEST_GREY, FLAT_GROUND_GREY - rise * shading));
        return grey << 16 | grey << 8 | Math.max(0, grey - WARM_TINT);
    }
}
