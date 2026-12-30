package doppler.geo;

/**
 * The British National Grid. Follows Ordnance Survey's "A guide to coordinate systems in Great Britain",
 * and uses its symbols, so that the formulas can be checked against it.
 */
public final class NationalGrid {
    /** Side of the squares that have two-letter names, in metres. */
    public static final double SQUARE_SIZE = 100_000;

    /** Airy 1830 ellipsoid semi-axes, in metres. */
    private static final double A = 6377563.396;
    private static final double B = 6356256.909;
    private static final double E_SQUARED = 1 - B * B / (A * A);
    private static final double N = (A - B) / (A + B);

    private static final double CENTRAL_SCALE = 0.9996012717;
    private static final double TRUE_ORIGIN_LATITUDE = Math.toRadians(49);
    private static final double TRUE_ORIGIN_LONGITUDE = Math.toRadians(-2);
    private static final double FALSE_EASTING = 400_000;
    private static final double FALSE_NORTHING = -100_000;
    private static final double MERIDIAN_ARC_TOLERANCE = 0.001;

    /** The letters are laid out in 5 by 5 blocks, whose own letters form another 5 by 5 block. */
    private static final int LETTERS_PER_SIDE = 5;
    /** The grid's origin is this many squares east and north of the south-west corner of the lettered area. */
    private static final int ORIGIN_SQUARES_EAST = 10;
    private static final int ORIGIN_SQUARES_FROM_TOP = 19;
    /** I is not used, so letters from this position on move along by one. */
    private static final int LAST_POSITION_BEFORE_I = 7;

    private NationalGrid() {}

    /** Latitude and longitude on the Airy ellipsoid (OSGB36), which differ from WGS84 by about 100 m. */
    public static GeoPoint toGeo(double easting, double northing) {
        double phi = latitudeOfMeridianArc(northing - FALSE_NORTHING);

        double q = 1 - E_SQUARED * Math.pow(Math.sin(phi), 2);
        double nu = A * CENTRAL_SCALE / Math.sqrt(q);
        double rho = A * CENTRAL_SCALE * (1 - E_SQUARED) / Math.pow(q, 1.5);
        double etaSquared = nu / rho - 1;
        double tan = Math.tan(phi);
        double tan2 = tan * tan;
        double tan4 = tan2 * tan2;
        double tan6 = tan4 * tan2;
        double sec = 1 / Math.cos(phi);

        double vii = tan / (2 * rho * nu);
        double viii = tan / (24 * rho * nu * nu * nu) * (5 + 3 * tan2 + etaSquared - 9 * tan2 * etaSquared);
        double ix = tan / (720 * rho * Math.pow(nu, 5)) * (61 + 90 * tan2 + 45 * tan4);
        double x = sec / nu;
        double xi = sec / (6 * nu * nu * nu) * (nu / rho + 2 * tan2);
        double xii = sec / (120 * Math.pow(nu, 5)) * (5 + 28 * tan2 + 24 * tan4);
        double xiia = sec / (5040 * Math.pow(nu, 7)) * (61 + 662 * tan2 + 1320 * tan4 + 720 * tan6);

        double de = easting - FALSE_EASTING;
        double latitude = phi - vii * Math.pow(de, 2) + viii * Math.pow(de, 4) - ix * Math.pow(de, 6);
        double longitude = TRUE_ORIGIN_LONGITUDE
            + x * de - xi * Math.pow(de, 3) + xii * Math.pow(de, 5) - xiia * Math.pow(de, 7);
        return new GeoPoint(Math.toDegrees(latitude), Math.toDegrees(longitude));
    }

    /** The latitude, in radians, that lies the given distance along the central meridian from the true origin. */
    private static double latitudeOfMeridianArc(double distance) {
        double phi = TRUE_ORIGIN_LATITUDE;
        double arc = 0;
        do {
            phi += (distance - arc) / (A * CENTRAL_SCALE);
            arc = meridianArc(phi);
        } while (Math.abs(distance - arc) > MERIDIAN_ARC_TOLERANCE);
        return phi;
    }

    private static double meridianArc(double phi) {
        double difference = phi - TRUE_ORIGIN_LATITUDE;
        double sum = phi + TRUE_ORIGIN_LATITUDE;
        double n2 = N * N;
        double n3 = n2 * N;
        return B * CENTRAL_SCALE * (
            (1 + N + 5 / 4.0 * n2 + 5 / 4.0 * n3) * difference
            - (3 * N + 3 * n2 + 21 / 8.0 * n3) * Math.sin(difference) * Math.cos(sum)
            + (15 / 8.0 * n2 + 15 / 8.0 * n3) * Math.sin(2 * difference) * Math.cos(2 * sum)
            - 35 / 24.0 * n3 * Math.sin(3 * difference) * Math.cos(3 * sum));
    }

    /** Two-letter name of a 100 km square, counted in squares east and north of the grid's origin. */
    public static String squareName(int squaresEast, int squaresNorth) {
        int fromTop = ORIGIN_SQUARES_FROM_TOP - squaresNorth;
        int first = fromTop - fromTop % LETTERS_PER_SIDE + (squaresEast + ORIGIN_SQUARES_EAST) / LETTERS_PER_SIDE;
        int second = fromTop % LETTERS_PER_SIDE * LETTERS_PER_SIDE + squaresEast % LETTERS_PER_SIDE;
        return "" + letter(first) + letter(second);
    }

    private static char letter(int position) {
        return (char) ('A' + position + (position > LAST_POSITION_BEFORE_I ? 1 : 0));
    }
}
