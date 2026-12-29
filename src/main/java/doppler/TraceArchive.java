package doppler;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/** Reads the daily readsb "globe_history" archives published by adsb.lol. */
final class TraceArchive {
    private static final double KNOT = 1852.0 / 3600, FOOT = 0.3048;

    /** typeCode: ICAO type such as DH8C, or empty when unknown. */
    record Aircraft(String hex, String typeCode, List<FlightTrack.Fix> fixes) {}

    record Box(double south, double west, double north, double east) {
        boolean has(double lat, double lon) { return lat >= south && lat <= north && lon >= west && lon <= east; }
    }

    /** Streams every aircraft with fixes in the box, from an archive that may be split into parts. */
    static void read(List<Path> parts, Box box, Consumer<Aircraft> sink) throws IOException {
        List<InputStream> streams = new ArrayList<>();
        for (Path p : parts) streams.add(Files.newInputStream(p));
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 2);
        Semaphore room = new Semaphore(threads * 4);
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        try (var pool = Executors.newFixedThreadPool(threads);
             var in = new BufferedInputStream(new SequenceInputStream(Collections.enumeration(streams)), 1 << 20)) {
            byte[] h = new byte[512];
            while (errors.isEmpty() && in.readNBytes(h, 0, 512) == 512 && h[0] != 0) {
                String name = text(h, 0, 100);
                long size = (h[124] & 0x80) != 0 ? new java.math.BigInteger(1, Arrays.copyOfRange(h, 125, 136)).longValue()
                    : Long.parseLong(text(h, 124, 12).trim(), 8);
                long padded = (size + 511) / 512 * 512;
                if (h[156] != '0' && h[156] != 0 || !name.contains("trace_full_") || size > 200_000_000) {
                    in.skipNBytes(padded);
                    continue;
                }
                byte[] body = in.readNBytes((int) size);
                if (body.length < size) throw new EOFException("Archive ends early: " + parts);
                in.skipNBytes(padded - size);
                room.acquireUninterruptibly();
                pool.execute(() -> {
                    try {
                        Aircraft a = parse(body, box);
                        if (a != null) synchronized (sink) { sink.accept(a); }
                    } catch (Throwable e) {
                        errors.add(new IOException(name + ": " + e.getMessage(), e));
                    } finally {
                        room.release();
                    }
                });
            }
        }
        if (!errors.isEmpty()) throw new IOException(errors.get(0));
    }

    private static String text(byte[] b, int at, int len) {
        int n = 0;
        while (n < len && b[at + n] != 0) n++;
        return new String(b, at, n, StandardCharsets.UTF_8);
    }

    static Aircraft parse(byte[] body, Box box) throws IOException {
        if (body.length > 2 && body[0] == 0x1f && body[1] == (byte) 0x8b)
            try (var z = new GZIPInputStream(new ByteArrayInputStream(body), 1 << 16)) { body = z.readAllBytes(); }
        if (!(Json.parse(body) instanceof Map<?, ?> m) || !(m.get("trace") instanceof List<?> trace)
            || !(m.get("timestamp") instanceof Double start)) return null;
        List<FlightTrack.Fix> fixes = new ArrayList<>();
        double geoMinusBaro = Double.NaN;
        for (Object row : trace) {
            if (!(row instanceof List<?> p) || p.size() < 8) continue;
            double lat = num(p, 1), lon = num(p, 2), baro = num(p, 3), speed = num(p, 4), track = num(p, 5);
            double rate = num(p, 7), geo = num(p, 10), geoRate = num(p, 11);
            if (!Double.isNaN(geo) && !Double.isNaN(baro)) geoMinusBaro = geo - baro;
            if (!box.has(lat, lon) || ((int) num(p, 6) & 1) != 0) continue; // flag 1: stale position
            // GPS height suits the geometry; pressure height is shifted by the day's weather.
            double geoid = FlightStore.UK_GEOID / FOOT;
            double alt = !Double.isNaN(geo) ? geo - geoid : Double.isNaN(geoMinusBaro) ? baro : baro + geoMinusBaro - geoid;
            if (Double.isNaN(geoRate)) geoRate = Double.isNaN(rate) ? 0 : rate;
            if (Double.isNaN(alt + speed + track)) continue; // on the ground, or incomplete
            double a = Math.toRadians(track), v = speed * KNOT;
            fixes.add(new FlightTrack.Fix(start + num(p, 0), lat, lon, alt * FOOT, v * Math.sin(a), v * Math.cos(a), geoRate * FOOT / 60));
        }
        return fixes.size() < 2 ? null
            : new Aircraft(String.valueOf(m.get("icao")), m.get("t") instanceof String t ? t : "", fixes);
    }

    private static double num(List<?> p, int i) {
        return i < p.size() && p.get(i) instanceof Double d ? d : Double.NaN;
    }
}