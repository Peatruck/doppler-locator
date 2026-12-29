package doppler;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

/**
 * One aircraft's reported positions and velocities. Between reports, position follows a cubic that honours
 * both, so turns, climbs and speed changes carry through to the Doppler curve.
 */
final class FlightTrack {
    /** time: unix s; alt: metres on the terrain's height datum; ve/vn/vu: m/s east, north, up. */
    record Fix(double time, double lat, double lon, double alt, double ve, double vn, double vu) {}

    static final double MAX_GAP = 30;
    final String id;
    final List<Fix> fixes;

    FlightTrack(String id, List<Fix> fixes) {
        this.id = id;
        TreeMap<Double, Fix> byTime = new TreeMap<>();
        for (Fix f : fixes) byTime.put(f.time, f);
        this.fixes = List.copyOf(byTime.values());
        if (this.fixes.size() < 2) throw new IllegalArgumentException("Flight " + id + " needs two or more fixes");
    }

    /** The track in one local frame, ready for fast interpolation. */
    static final class Path3 {
        private final double[] t;
        private final double[][] p, v;

        Path3(FlightTrack f, LocalFrame frame) {
            int n = f.fixes.size();
            t = new double[n]; p = new double[n][]; v = new double[n][];
            for (int i = 0; i < n; i++) {
                Fix x = f.fixes.get(i);
                t[i] = x.time;
                p[i] = frame.toEnu(x.lat, x.lon, x.alt);
                v[i] = new double[] {x.ve, x.vn, x.vu};
            }
        }

        /** Writes x,y,z,vx,vy,vz; false when there is no usable data at that time. */
        boolean at(double time, double[] out) {
            int i = Arrays.binarySearch(t, time);
            if (i < 0) i = -i - 2;
            if (i == t.length - 1 && time == t[i]) i--;
            if (i < 0 || i >= t.length - 1) return false;
            double h = t[i + 1] - t[i];
            if (h > MAX_GAP) return false;
            double s = (time - t[i]) / h, s2 = s * s, s3 = s2 * s;
            double a = 2 * s3 - 3 * s2 + 1, b = (s3 - 2 * s2 + s) * h, c = 3 * s2 - 2 * s3, d = (s3 - s2) * h;
            for (int k = 0; k < 3; k++) {
                out[k] = a * p[i][k] + b * v[i][k] + c * p[i + 1][k] + d * v[i + 1][k];
                // Reported velocity is much less noisy than the slope between noisy positions.
                out[k + 3] = v[i][k] + s * (v[i + 1][k] - v[i][k]);
            }
            return true;
        }
    }

    /** CSV header: flight_id,time,lat,lon,alt_m,speed_mps,track_deg,vrate_mps (time: unix s or ISO-8601). */
    static List<FlightTrack> readCsv(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file);
        if (lines.isEmpty()) throw new IOException("Empty flight file: " + file);
        List<String> head = Arrays.stream(lines.get(0).replace("\uFEFF", "").split(",")).map(String::trim).toList();
        String[] names = {"flight_id", "time", "lat", "lon", "alt_m", "speed_mps", "track_deg", "vrate_mps"};
        int[] col = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            col[i] = head.indexOf(names[i]);
            if (col[i] < 0) throw new IOException("Missing column " + names[i] + " in " + file);
        }
        Map<String, List<Fix>> flights = new LinkedHashMap<>();
        for (int n = 1; n < lines.size(); n++) {
            if (lines.get(n).isBlank()) continue;
            String[] f = lines.get(n).split(",", -1);
            try {
                String ts = f[col[1]].trim();
                double time = ts.contains("T") ? seconds(Instant.parse(ts)) : Double.parseDouble(ts);
                double[] x = new double[8];
                for (int i = 2; i < 8; i++) {
                    x[i] = Double.parseDouble(f[col[i]].trim());
                    if (!Double.isFinite(x[i])) throw new NumberFormatException("not finite");
                }
                double trk = Math.toRadians(x[6]);
                flights.computeIfAbsent(f[col[0]].trim(), k -> new ArrayList<>())
                    .add(new Fix(time, x[2], x[3], x[4], x[5] * Math.sin(trk), x[5] * Math.cos(trk), x[7]));
            } catch (RuntimeException e) {
                throw new IOException("Bad flight data on line " + (n + 1) + ": " + e.getMessage(), e);
            }
        }
        return flights.entrySet().stream().filter(e -> e.getValue().size() > 1)
            .map(e -> new FlightTrack(e.getKey(), e.getValue())).toList();
    }

    static double seconds(Instant i) { return i.getEpochSecond() + i.getNano() / 1e9; }
}