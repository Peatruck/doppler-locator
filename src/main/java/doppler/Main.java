package doppler;

import java.nio.file.*;
import java.time.Instant;
import java.util.*;

public final class Main {
    private static final String USAGE = """
        find video.mp4 [--from 2026-01-01T12:00:00Z --to 2026-01-01T13:00:00Z | --date 2026-01-01]
               [--data folder] [--report video-report.html] [--temperature 18]
               say what can be heard in a video or sound file, and where in the UK it was recorded;
               --from and --to bound when the recording started, --date is the UK day, and with neither
               all the data held is searched; writes a report with maps;
               --data is doppler-data/uk beside this project unless given
        import --archive part.aa,part.ab --out day.flights
               keep the UK flights from an adsb.lol daily archive
        search --wav clip.wav --from 2026-01-01T12:00:00Z --to 2026-01-01T13:00:00Z --flights day.flights
               [--skip 0] [--length 200] [--dem dem.asc] [--max-altitude 5000] [--temperature 20]
               find aircraft, place and time together when the start (between --from and --to) is only roughly known;
               --skip and --length pick an unedited stretch of the clip, in seconds
        locate --wav clip.wav --start 2026-01-01T12:00:00Z --flights flights.csv
               [--dem dem.asc] [--time-error 1] [--min-pitch 70] [--max-pitch 130] [--range 8000]
               [--temperature 14] [--wind-east 0] [--wind-north 0]
               flights.csv columns: flight_id,time,lat,lon,alt_m,speed_mps,track_deg,vrate_mps
               dem.asc: Esri ASCII grid in WGS84 degrees; its heights and alt_m must share a datum
        simulate [trials]     measure accuracy on invented flights with known answers""";

    public static void main(String[] a) throws Exception {
        try {
            if (a.length > 1 && a[0].equals("find")) find(a);
            else if (a.length > 0 && a[0].equals("locate")) locate(a);
            else if (a.length > 0 && a[0].equals("import")) importDay(a);
            else if (a.length > 0 && a[0].equals("search")) search(a);
            else if (a.length > 0 && a[0].equals("simulate")) Experiment.run(a.length > 1 ? Integer.parseInt(a[1]) : 40);
            else System.out.println(USAGE);
        } catch (IllegalArgumentException | java.io.IOException e) {
            System.err.println("Error: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void find(String[] a) throws Exception {
        var o = options(Arrays.copyOfRange(a, 1, a.length), Set.of("--from", "--to", "--date", "--data", "--report", "--temperature"), List.of());
        if (o.containsKey("--from") != o.containsKey("--to")) throw new IllegalArgumentException("--from and --to go together");
        double from = Double.NaN, to = Double.NaN;
        try {
            if (o.containsKey("--from")) {
                from = FlightTrack.seconds(Instant.parse(o.get("--from")));
                to = FlightTrack.seconds(Instant.parse(o.get("--to")));
                if (to <= from) throw new IllegalArgumentException("--to must be later than --from");
            } else if (o.containsKey("--date")) {
                var day = java.time.LocalDate.parse(o.get("--date"));
                var london = java.time.ZoneId.of("Europe/London");
                from = day.atStartOfDay(london).toEpochSecond();
                to = day.plusDays(1).atStartOfDay(london).toEpochSecond();
            }
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException("Dates look like 2026-01-31, and times like 2026-01-31T12:00:00Z");
        }
        Path file = Path.of(a[1]), home = Path.of(System.getProperty("doppler.home", ".")).toAbsolutePath().normalize();
        Path data = o.containsKey("--data") ? Path.of(o.get("--data")) : home.resolveSibling("doppler-data").resolve("uk");
        if (!Files.isDirectory(data)) throw new IllegalArgumentException("No data folder at " + data.toAbsolutePath());
        Path report = Path.of(o.getOrDefault("--report", file.getFileName().toString().replaceFirst("[.][^.]*$", "") + "-report.html"));
        long t = System.nanoTime();
        var land = UkTerrain.load(data.resolve("terrain.bin.gz"));
        var r = new Finder(data, land, new Doppler(331.3 + 0.606 * num(o, "--temperature", 18), 0, 0)).run(file, from, to);
        Report.write(report, r, land);
        System.out.println(Report.summary(r));
        String made = Media.created(file);
        if (Double.isNaN(from) && made != null) System.out.println("The file says it was made at " + made + "; try that day with --date.");
        System.out.printf(Locale.ROOT, "Report: %s  (%.0f s)%n", report.toAbsolutePath(), (System.nanoTime() - t) / 1e9);
    }

    private static void importDay(String[] a) throws Exception {
        var o = options(a, Set.of("--archive", "--out"), List.of("--archive", "--out"));
        var store = FlightStore.fromArchive(Arrays.stream(o.get("--archive").split(",")).map(Path::of).toList(), FlightStore.UK);
        store.write(Path.of(o.get("--out")));
        System.out.println("Kept " + store.aircraft.size() + " aircraft seen over the UK.");
    }

    private static void search(String[] a) throws Exception {
        var o = options(a, Set.of("--wav", "--from", "--to", "--flights", "--skip", "--length", "--dem", "--max-altitude", "--temperature"),
            List.of("--wav", "--from", "--to", "--flights"));
        double from = FlightTrack.seconds(Instant.parse(o.get("--from"))), to = FlightTrack.seconds(Instant.parse(o.get("--to")));
        if (to <= from) throw new IllegalArgumentException("--to must be later than --from");
        float[] x = Audio.readWav(Path.of(o.get("--wav")));
        int skip = (int) num(o, "--skip", 0), len = (int) num(o, "--length", x.length / Audio.RATE - skip);
        if (skip < 0 || len < 30 || (skip + len) * Audio.RATE > x.length) throw new IllegalArgumentException("Need at least 30 s of audio inside the clip");
        double[] curve = CurveSearch.trace(new Spectrum(Arrays.copyOfRange(x, skip * Audio.RATE, (skip + len) * Audio.RATE)), 55, 170);
        Terrain land = o.containsKey("--dem") ? Terrain.readAsc(Path.of(o.get("--dem"))) : (la, ln) -> 80;
        double top = num(o, "--max-altitude", 5000), late = CurveSearch.FIRST_SECOND;
        var flights = FlightStore.read(Path.of(o.get("--flights"))).query(FlightStore.UK, from - 60, to + len + 60).stream()
            .filter(f -> f.fixes.stream().anyMatch(q -> q.alt() < top)).toList();
        System.out.println("Comparing with " + flights.size() + " UK flights...");
        var hits = new CurveSearch(curve, from + late, to + late, land, new Doppler(331.3 + 0.606 * num(o, "--temperature", 20), 0, 0))
            .search(flights, top, 8000, 1000, 5);
        for (var h : hits)
            System.out.printf(Locale.ROOT, "misfit %.2f%%  %.5f, %.5f  flight %s  stretch starts %s  pitch %.1f Hz%n", 100 * h.misfit(), h.lat(), h.lon(),
                h.flight().id, Instant.ofEpochSecond(Math.round(h.start() - late)), h.pitch());
    }

    private static void locate(String[] a) throws Exception {
        var o = options(a, Set.of("--wav", "--start", "--flights", "--dem", "--time-error", "--min-pitch", "--max-pitch",
            "--range", "--temperature", "--wind-east", "--wind-north"), List.of("--wav", "--start", "--flights"));
        double lo = num(o, "--min-pitch", 70), hi = num(o, "--max-pitch", 130), err = num(o, "--time-error", 1);
        if (!(lo >= 30 && hi > lo && hi <= 300 && err >= 0)) throw new IllegalArgumentException("Need 30 <= min-pitch < max-pitch <= 300 and time-error >= 0");
        if (!o.containsKey("--dem")) System.out.println("No --dem given: assuming ground at 0 m everywhere, which will bias the result.");
        Terrain land = o.containsKey("--dem") ? Terrain.readAsc(Path.of(o.get("--dem"))) : (la, ln) -> 0;
        Doppler air = new Doppler(331.3 + 0.606 * num(o, "--temperature", 14), num(o, "--wind-east", 0), num(o, "--wind-north", 0));
        var cfg = new Matcher.Config(FlightTrack.seconds(Instant.parse(o.get("--start"))), err, air, lo, hi, num(o, "--range", 8000), 200, true);
        var found = new Matcher(new Spectrum(Audio.readWav(Path.of(o.get("--wav")))), land, cfg)
            .locate(FlightTrack.readCsv(Path.of(o.get("--flights"))), 5);
        if (found.isEmpty()) System.out.println("No flight in the file covers this clip and terrain.");
        for (var m : found)
            System.out.printf(Locale.ROOT, "%.5f, %.5f  score %.1f  flight %s  pitch %.1f Hz  slant range %.0f m  clock %+.2f s%n",
                m.lat(), m.lon(), m.score(), m.flight().id, m.pitch(), m.slantRange(), m.clockShift());
        if (found.size() > 1) System.out.printf(Locale.ROOT, "Lead over runner-up: %.1f. A small lead means the answer is ambiguous.%n",
            found.get(0).score() - found.get(1).score());
    }

    private static Map<String, String> options(String[] a, Set<String> known, List<String> needed) {
        Map<String, String> o = new HashMap<>();
        for (int i = 1; i < a.length; i += 2) {
            if (!known.contains(a[i]) || i + 1 == a.length) throw new IllegalArgumentException("Bad option " + a[i] + "\n" + USAGE);
            o.put(a[i], a[i + 1]);
        }
        for (String k : needed) if (!o.containsKey(k)) throw new IllegalArgumentException("Missing " + k + "\n" + USAGE);
        return o;
    }

    private static double num(Map<String, String> o, String k, double otherwise) {
        return o.containsKey(k) ? Double.parseDouble(o.get(k)) : otherwise;
    }
}