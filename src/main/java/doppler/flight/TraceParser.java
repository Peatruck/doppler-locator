package doppler.flight;

import doppler.geo.GeoBox;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Turns one aircraft's readsb trace, which is JSON and usually gzipped, into fixes. */
final class TraceParser {
    private static final double METRES_PER_SECOND_PER_KNOT = 1852.0 / 3600;
    private static final double METRES_PER_FOOT = 0.3048;
    private static final double SECONDS_PER_MINUTE = 60;
    /** GPS heights are above the WGS84 ellipsoid, which lies 45-57 m below sea level across the UK. */
    private static final double UK_ELLIPSOID_DEPTH_FEET = 50 / METRES_PER_FOOT;

    /** Positions within each row of a trace. */
    private static final int TIME_OFFSET = 0;
    private static final int LATITUDE = 1;
    private static final int LONGITUDE = 2;
    private static final int PRESSURE_ALTITUDE = 3;
    private static final int GROUND_SPEED = 4;
    private static final int TRACK = 5;
    private static final int FLAGS = 6;
    private static final int PRESSURE_RATE = 7;
    private static final int GPS_ALTITUDE = 10;
    private static final int GPS_RATE = 11;
    private static final int MIN_ROW_LENGTH = 8;

    private static final int STALE_POSITION_FLAG = 1;

    private static final int GZIP_FIRST_BYTE = 0x1f;
    private static final byte GZIP_SECOND_BYTE = (byte) 0x8b;
    private static final int GZIP_BUFFER_BYTES = 1 << 16;

    private TraceParser() {}

    /** The aircraft with its fixes in the box, or null when it has fewer than two. */
    static Aircraft parse(byte[] trace, GeoBox box) throws IOException {
        if (!(Json.parse(unzip(trace)) instanceof Map<?, ?> document)
            || !(document.get("trace") instanceof List<?> rows)
            || !(document.get("timestamp") instanceof Double startTime)) {
            return null;
        }
        List<AircraftFix> fixes = new ArrayList<>();
        double gpsAbovePressure = Double.NaN;
        for (Object item : rows) {
            if (!(item instanceof List<?> row) || row.size() < MIN_ROW_LENGTH) {
                continue;
            }
            double gpsAltitude = number(row, GPS_ALTITUDE);
            double pressureAltitude = number(row, PRESSURE_ALTITUDE);
            if (!Double.isNaN(gpsAltitude) && !Double.isNaN(pressureAltitude)) {
                gpsAbovePressure = gpsAltitude - pressureAltitude;
            }
            AircraftFix fix = toFix(row, startTime, gpsAbovePressure, box);
            if (fix != null) {
                fixes.add(fix);
            }
        }
        if (fixes.size() < 2) {
            return null;
        }
        String typeCode = document.get("t") instanceof String type ? type : "";
        return new Aircraft(String.valueOf(document.get("icao")), typeCode, fixes);
    }

    private static byte[] unzip(byte[] trace) throws IOException {
        if (trace.length <= 2 || trace[0] != GZIP_FIRST_BYTE || trace[1] != GZIP_SECOND_BYTE) {
            return trace;
        }
        try (var in = new GZIPInputStream(new ByteArrayInputStream(trace), GZIP_BUFFER_BYTES)) {
            return in.readAllBytes();
        }
    }

    /** The row as a fix, or null when it is outside the box, stale, on the ground or incomplete. */
    private static AircraftFix toFix(List<?> row, double startTime, double gpsAbovePressure, GeoBox box) {
        double latitude = number(row, LATITUDE);
        double longitude = number(row, LONGITUDE);
        boolean stale = ((int) number(row, FLAGS) & STALE_POSITION_FLAG) != 0;
        if (stale || !box.contains(latitude, longitude)) {
            return null;
        }
        double altitude = altitudeFeet(number(row, GPS_ALTITUDE), number(row, PRESSURE_ALTITUDE), gpsAbovePressure);
        double speedKnots = number(row, GROUND_SPEED);
        double trackDegrees = number(row, TRACK);
        if (Double.isNaN(altitude + speedKnots + trackDegrees)) {
            return null;
        }
        double speed = speedKnots * METRES_PER_SECOND_PER_KNOT;
        double track = Math.toRadians(trackDegrees);
        return new AircraftFix(startTime + number(row, TIME_OFFSET), latitude, longitude, altitude * METRES_PER_FOOT,
            speed * Math.sin(track), speed * Math.cos(track),
            climbFeetPerMinute(row) * METRES_PER_FOOT / SECONDS_PER_MINUTE);
    }

    /** Height above sea level. GPS height suits the geometry; pressure height is shifted by the day's weather. */
    private static double altitudeFeet(double gpsAltitude, double pressureAltitude, double gpsAbovePressure) {
        if (!Double.isNaN(gpsAltitude)) {
            return gpsAltitude - UK_ELLIPSOID_DEPTH_FEET;
        }
        return Double.isNaN(gpsAbovePressure) ? pressureAltitude
            : pressureAltitude + gpsAbovePressure - UK_ELLIPSOID_DEPTH_FEET;
    }

    private static double climbFeetPerMinute(List<?> row) {
        double gpsRate = number(row, GPS_RATE);
        if (!Double.isNaN(gpsRate)) {
            return gpsRate;
        }
        double pressureRate = number(row, PRESSURE_RATE);
        return Double.isNaN(pressureRate) ? 0 : pressureRate;
    }

    /** The number at a position in the row, or NaN when it is missing or is text such as "ground". */
    private static double number(List<?> row, int position) {
        return position < row.size() && row.get(position) instanceof Double value ? value : Double.NaN;
    }
}
