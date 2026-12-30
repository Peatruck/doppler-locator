package doppler.geo;

/** A place on the ground: WGS84 latitude and longitude in degrees. */
public record GeoPoint(double latitude, double longitude) {
    private static final double METRES_PER_DEGREE_LATITUDE = 111_250;
    private static final double METRES_PER_DEGREE_LONGITUDE_AT_EQUATOR = 111_320;

    /** Distance in metres, treating the ground as flat. Accurate enough at UK latitudes for places close together. */
    public double distanceTo(GeoPoint other) {
        double middleLatitude = Math.toRadians((latitude + other.latitude) / 2);
        return Math.hypot(
            (latitude - other.latitude) * METRES_PER_DEGREE_LATITUDE,
            (longitude - other.longitude) * METRES_PER_DEGREE_LONGITUDE_AT_EQUATOR * Math.cos(middleLatitude));
    }
}
