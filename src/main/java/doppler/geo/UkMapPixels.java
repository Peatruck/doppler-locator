package doppler.geo;

/**
 * The pixel grid that UK heights and maps share: Web Mercator tiles at one zoom level, counted from the
 * north-west corner of the first tile. Whole numbers fall on pixel centres.
 */
public final class UkMapPixels {
    static final int ZOOM = 9;
    static final int TILE_SIZE = 256;
    static final int FIRST_TILE_X = 244;
    static final int FIRST_TILE_Y = 145;
    static final int TILES_ACROSS = 15;
    static final int TILES_DOWN = 30;
    static final int WIDTH = TILES_ACROSS * TILE_SIZE;
    static final int HEIGHT = TILES_DOWN * TILE_SIZE;

    private static final int WORLD_TILES = 1 << ZOOM;
    private static final double TO_PIXEL_CENTRE = 0.5;

    private UkMapPixels() {}

    public static double x(double longitude) {
        return ((longitude + 180) / 360 * WORLD_TILES - FIRST_TILE_X) * TILE_SIZE - TO_PIXEL_CENTRE;
    }

    public static double y(double latitude) {
        double sin = Math.sin(Math.toRadians(latitude));
        double worldFraction = 0.5 - Math.log((1 + sin) / (1 - sin)) / (4 * Math.PI);
        return (worldFraction * WORLD_TILES - FIRST_TILE_Y) * TILE_SIZE - TO_PIXEL_CENTRE;
    }
}
