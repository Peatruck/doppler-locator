package doppler.geo;

/**
 * Converts between latitude/longitude and east/north/up metres around an origin, via WGS84 earth-centred coordinates.
 */
public final class LocalFrame {
    private static final double EARTH_EQUATORIAL_RADIUS = 6378137.0;
    private static final double EARTH_ECCENTRICITY_SQUARED = 6.69437999014e-3;
    private static final int INVERSE_ITERATIONS = 4;

    private final double originLatitude;
    private final double originLongitude;
    private final double originX;
    private final double originY;
    private final double originZ;
    private final double sinLatitude;
    private final double cosLatitude;
    private final double sinLongitude;
    private final double cosLongitude;
    private final double metresPerDegreeLatitude;
    private final double metresPerDegreeLongitude;

    public LocalFrame(double latitude, double longitude) {
        originLatitude = latitude;
        originLongitude = longitude;
        sinLatitude = Math.sin(Math.toRadians(latitude));
        cosLatitude = Math.cos(Math.toRadians(latitude));
        sinLongitude = Math.sin(Math.toRadians(longitude));
        cosLongitude = Math.cos(Math.toRadians(longitude));

        double flattening = Math.sqrt(1 - EARTH_ECCENTRICITY_SQUARED * sinLatitude * sinLatitude);
        double normalRadius = EARTH_EQUATORIAL_RADIUS / flattening;
        originX = normalRadius * cosLatitude * cosLongitude;
        originY = normalRadius * cosLatitude * sinLongitude;
        originZ = normalRadius * (1 - EARTH_ECCENTRICITY_SQUARED) * sinLatitude;

        double meridianRadius = EARTH_EQUATORIAL_RADIUS * (1 - EARTH_ECCENTRICITY_SQUARED)
            / (flattening * flattening * flattening);
        metresPerDegreeLatitude = Math.toRadians(meridianRadius);
        metresPerDegreeLongitude = Math.toRadians(normalRadius * cosLatitude);
    }

    public LocalFrame(GeoPoint origin) {
        this(origin.latitude(), origin.longitude());
    }

    public EnuPoint toEnu(GeoPoint point, double height) {
        return toEnu(point.latitude(), point.longitude(), height);
    }

    public EnuPoint toEnu(double latitude, double longitude, double height) {
        double latitudeRadians = Math.toRadians(latitude);
        double longitudeRadians = Math.toRadians(longitude);
        double sin = Math.sin(latitudeRadians);
        double cos = Math.cos(latitudeRadians);
        double normalRadius = EARTH_EQUATORIAL_RADIUS / Math.sqrt(1 - EARTH_ECCENTRICITY_SQUARED * sin * sin);

        double x = (normalRadius + height) * cos * Math.cos(longitudeRadians) - originX;
        double y = (normalRadius + height) * cos * Math.sin(longitudeRadians) - originY;
        double z = (normalRadius * (1 - EARTH_ECCENTRICITY_SQUARED) + height) * sin - originZ;
        return new EnuPoint(
            -sinLongitude * x + cosLongitude * y,
            -sinLatitude * cosLongitude * x - sinLatitude * sinLongitude * y + cosLatitude * z,
            cosLatitude * cosLongitude * x + cosLatitude * sinLongitude * y + sinLatitude * z);
    }

    /** The point at zero height whose east and north are the given values. */
    public GeoPoint toGeo(double east, double north) {
        double latitude = originLatitude + north / metresPerDegreeLatitude;
        double longitude = originLongitude + east / metresPerDegreeLongitude;
        for (int i = 0; i < INVERSE_ITERATIONS; i++) {
            EnuPoint reached = toEnu(latitude, longitude, 0);
            latitude += (north - reached.north()) / metresPerDegreeLatitude;
            longitude += (east - reached.east()) / metresPerDegreeLongitude;
        }
        return new GeoPoint(latitude, longitude);
    }
}
