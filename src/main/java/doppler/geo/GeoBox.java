package doppler.geo;

/** An area bounded by two latitudes and two longitudes, in degrees. */
public record GeoBox(double south, double west, double north, double east) {
    /** The whole of the UK, with some sea around it. */
    public static final GeoBox UK = new GeoBox(49.8, -8.2, 60.9, 1.8);

    public boolean contains(double latitude, double longitude) {
        return latitude >= south && latitude <= north && longitude >= west && longitude <= east;
    }
}
