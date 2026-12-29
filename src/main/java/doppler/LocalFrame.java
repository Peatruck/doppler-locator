package doppler;

/** East/north/up metres around an origin, via WGS84 earth-centred coordinates. */
final class LocalFrame {
    private static final double A = 6378137.0, E2 = 6.69437999014e-3;
    private final double lat0, lon0, x0, y0, z0, sLat, cLat, sLon, cLon, mPerLat, mPerLon;

    LocalFrame(double latDeg, double lonDeg) {
        lat0 = latDeg;
        lon0 = lonDeg;
        double la = Math.toRadians(latDeg), lo = Math.toRadians(lonDeg);
        sLat = Math.sin(la); cLat = Math.cos(la); sLon = Math.sin(lo); cLon = Math.cos(lo);
        double w = Math.sqrt(1 - E2 * sLat * sLat), n = A / w;
        x0 = n * cLat * cLon; y0 = n * cLat * sLon; z0 = n * (1 - E2) * sLat;
        mPerLat = Math.toRadians(A * (1 - E2) / (w * w * w));
        mPerLon = Math.toRadians(n * cLat);
    }

    double[] toEnu(double latDeg, double lonDeg, double h) {
        double la = Math.toRadians(latDeg), lo = Math.toRadians(lonDeg), s = Math.sin(la), c = Math.cos(la);
        double n = A / Math.sqrt(1 - E2 * s * s);
        double dx = (n + h) * c * Math.cos(lo) - x0, dy = (n + h) * c * Math.sin(lo) - y0,
               dz = (n * (1 - E2) + h) * s - z0;
        return new double[] {
            -sLon * dx + cLon * dy,
            -sLat * cLon * dx - sLat * sLon * dy + cLat * dz,
            cLat * cLon * dx + cLat * sLon * dy + sLat * dz};
    }

    /** Latitude and longitude of the ground point whose east/north are the given values. */
    double[] toLatLon(double e, double n) {
        double la = lat0 + n / mPerLat, lo = lon0 + e / mPerLon;
        for (int i = 0; i < 4; i++) {
            double[] p = toEnu(la, lo, 0);
            la += (n - p[1]) / mPerLat;
            lo += (e - p[0]) / mPerLon;
        }
        return new double[] {la, lo};
    }
}