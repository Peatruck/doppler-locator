package doppler;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Plain-Java tests, so the project needs no downloads. Run with: .\build.ps1 test */
public final class Tests {
    private interface Body { void run() throws Exception; }
    private static int failed;

    private static void test(String name, Body b) {
        try { b.run(); System.out.println("ok    " + name); }
        catch (Throwable e) { failed++; System.out.println("FAIL  " + name + ": " + e); }
    }
    private static void near(double want, double got, double tol) {
        if (!(Math.abs(want - got) <= tol)) throw new AssertionError("expected " + want + " but got " + got);
    }
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    private static void fails(String part, Body b) throws Exception {
        try { b.run(); } catch (IOException e) { check(e.getMessage().contains(part), "wrong message: " + e.getMessage()); return; }
        throw new AssertionError("expected an error about " + part);
    }

    /** Level flight past the origin at 80 m/s and 500 m, optionally turning. */
    private static FlightTrack flight(LocalFrame f, double turnDegPerSec) {
        List<FlightTrack.Fix> x = new ArrayList<>();
        double w = Math.toRadians(turnDegPerSec);
        for (int t = -100; t <= 100; t++) {
            double e = w == 0 ? 80 * t : 80 * Math.sin(w * t) / w, n = w == 0 ? 0 : 80 * (1 - Math.cos(w * t)) / w;
            double[] ll = f.toLatLon(e, n);
            x.add(new FlightTrack.Fix(t, ll[0], ll[1], 500 , 80 * Math.cos(w * t), 80 * Math.sin(w * t), 0));
        }
        return new FlightTrack("A", x);
    }

    /** A gently curving flight passing off metres to one side of the frame's origin at time pass. */
    private static FlightTrack path(String id, LocalFrame f, double heading, double off, double pass, double speed, double curl) {
        List<FlightTrack.Fix> x = new ArrayList<>();
        for (int i = -900; i <= 900; i += 2) {
            double h = heading + curl * i, w = curl * speed == 0 ? 1e-9 : curl;
            double along = speed / w * (Math.sin(heading + w * i) - Math.sin(heading)), across = -speed / w * (Math.cos(heading + w * i) - Math.cos(heading));
            double[] ll = f.toLatLon(-Math.sin(heading) * off + along, Math.cos(heading) * off + across);
            x.add(new FlightTrack.Fix(pass + i, ll[0], ll[1], 600, speed * Math.cos(h), speed * Math.sin(h), 0));
        }
        return new FlightTrack(id, x);
    }
    public static void main(String[] args) throws Exception {
        LocalFrame f = new LocalFrame(52, -1.5);
        Doppler still = new Doppler(340, 0, 0);
        double[] s = new double[7];

        test("local frame round trip and known scale", () -> {
            double[] ll = f.toLatLon(7000, -4000), p = f.toEnu(ll[0], ll[1], 0);
            near(7000, p[0], 1e-3); near(-4000, p[1], 1e-3);
            near(111_267, f.toEnu(53, -1.5, 0)[1], 60); // one degree of latitude near 52 N
        });
        test("approaching and receding pitch match the textbook formula", () -> {
            var p = new FlightTrack.Path3(flight(f, 0), f);
            near(340 / (340 - 80.0), still.ratio(p, 7900, 0, 500, 0, s), 1e-3);
            near(340 / (340 + 80.0), still.ratio(p, -7900, 0, 500, 30, s), 1e-3);
        });
        test("unshifted pitch is heard one travel time after closest approach", () -> {
            var p = new FlightTrack.Path3(flight(f, 0), f);
            double r = Math.hypot(2000, 500);
            near(1, still.ratio(p, 0, 2000, 0, r / 340, s), 1e-4);
            near(r / 340, s[6], 1e-3);
        });
        test("pitch ratio equals the rate of change of emission time, with wind and a turn", () -> {
            var p = new FlightTrack.Path3(flight(f, 1), f);
            Doppler windy = new Doppler(338, 7, -4);
            for (double t = -20; t < 30; t += 7) {
                double r = windy.ratio(p, 900, 1500, 0, t, s), h = 0.05;
                windy.ratio(p, 900, 1500, 0, t + h, s); double b = t + h - s[6];
                windy.ratio(p, 900, 1500, 0, t - h, s); double a = t - h - s[6];
                near((b - a) / (2 * h), r, 2e-4);
            }
        });
        test("a straight flight sounds the same on both sides; a turning one does not", () -> {
            for (double turn : new double[] {0, 1}) {
                var p = new FlightTrack.Path3(flight(f, turn), f);
                double worst = 0;
                for (double t = -25; t < 35; t++)
                    worst = Math.max(worst, Math.abs(still.ratio(p, 0, 2000, 0, t, s) - still.ratio(p, 0, -2000, 0, t, s)));
                check(turn == 0 ? worst < 1e-3 : worst > 0.02, "turn " + turn + " differs by " + worst);
            }
        });
        test("a ridge blocks sound and open ground does not", () -> {
            Terrain ridge = (la, lo) -> Math.abs(lo + 1.49) < 0.002 ? 300 : 0;
            check(Terrain.blockingDb(ridge, 52, -1.5, 1.5, 52, -1.48, 200, 1372) > 10, "ridge should block");
            near(0, Terrain.blockingDb(ridge, 52, -1.5, 1.5, 52, -1.48, 2000, 1372), 0);
            near(0, Terrain.blockingDb((la, lo) -> 0, 52, -1.5, 1.5, 52, -1.48, 200, 1372), 0);
        });
        test("resampling keeps low tones and removes ones that would fold", () -> {
            for (double hz : new double[] {100, 900}) {
                float[] x = new float[16000];
                for (int i = 0; i < x.length; i++) x[i] = (float) Math.sin(2 * Math.PI * hz * i / 8000);
                float[] y = Audio.resample(x, 8000);
                double rms = 0;
                for (int i = 200; i < 1800; i++) rms += y[i] * y[i] / 1600;
                near(hz == 100 ? 0.707 : 0, Math.sqrt(rms), 0.01);
            }
        });

        Path dir = Files.createTempDirectory("doppler-test");
        try {
            test("DEM file: orientation, interpolation, edges and wrong units", () -> {
                Path d = dir.resolve("d.asc");
                String head = "ncols 2\nnrows 2\nxllcenter -2\nyllcenter 52\ncellsize 1\nNODATA_value -9999\n";
                Files.writeString(d, head + "10 20\n30 40\n");
                Terrain t = Terrain.readAsc(d);
                near(10, t.elevation(53, -2), 1e-6); near(40, t.elevation(52, -1), 1e-6); near(25, t.elevation(52.5, -1.5), 1e-6);
                check(Double.isNaN(t.elevation(54, -2)), "outside should be unknown");
                Files.writeString(d, head.replace("-2", "400000") + "1 2 3 4");
                fails("reproject", () -> Terrain.readAsc(d));
            });
            test("flight file: both time formats, headings, and bad rows", () -> {
                Path c = dir.resolve("f.csv");
                String head = "flight_id,time,lat,lon,alt_m,speed_mps,track_deg,vrate_mps\n";
                Files.writeString(c, head + "X,2026-01-01T00:00:01Z,52,-1,500,80,90,1\nX,1767225600,52,-1.1,490,80,90,1\n");
                var x = FlightTrack.readCsv(c).get(0).fixes;
                near(1, x.get(1).time() - x.get(0).time(), 1e-9); near(80, x.get(0).ve(), 1e-9); near(0, x.get(0).vn(), 1e-9);
                Files.writeString(c, head + "X,1,52,-1,,80,90,1\n");
                fails("line 2", () -> FlightTrack.readCsv(c));
            });
            test("turning flights are located closely from reloaded audio when air, time and track are known", () -> {
                var setup = new Simulator.Setup("t", 1, 0.1, 0.05, 100, -10, 0, 60, 0, true);
                for (long seed = 4242; seed < 4250; seed++) {
                    var t = Simulator.make(setup, seed);
                    Path w = dir.resolve("a.wav");
                    Audio.writeWav(w, t.audio());
                    var c = Matcher.Config.of(t.claimedStart(), 0);
                    var cfg = new Matcher.Config(c.clipStart(), 0, t.air(), c.minPitch(), c.maxPitch(), c.range(), c.grid(), true);
                    var m = new Matcher(new Spectrum(Audio.readWav(w)), t.terrain(), cfg).locate(List.of(t.actual()), 3);
                    double[] d = new LocalFrame(t.lat(), t.lon()).toEnu(m.get(0).lat(), m.get(0).lon(), 0);
                    double err = Math.hypot(d[0], d[1]);
                    System.out.printf("        seed %d: %.0f m%n", seed, err);
                    check(err <= 100, "seed " + seed + " is off by " + err + " m");
                }
            });
            test("split archive: heights, stale and ground rows, area filter, and store round trip", () -> {
                String json = "{\"icao\":\"40abcd\",\"t\":\"C208\",\"timestamp\":1000.5,\"trace\":["
                    + "[0,52,-2,3000,100,90,0,600,null,\"adsb\",3200,640,null,null],"
                    + "[5,52,-1.99,3100,100,90,1,600,null,\"adsb\",3300,640,null,null],"
                    + "[10,52,-1.98,\"ground\",10,90,0,null,null,\"adsb\",null,null,null,null],"
                    + "[15,52,-1.97,3200,100,90,0,600,null,\"adsb\",null,null,null,null],"
                    + "[20,10,-1.96,3200,100,90,0,600,null,\"adsb\",3400,640,null,null]]}";
                var gz = new java.io.ByteArrayOutputStream();
                try (var z = new java.util.zip.GZIPOutputStream(gz)) { z.write(json.getBytes()); }
                byte[] tar = new byte[512 + (gz.size() + 511) / 512 * 512 + 1024];
                byte[] name = "./traces/cd/trace_full_40abcd.json".getBytes(), size = String.format("%011o", gz.size()).getBytes();
                System.arraycopy(name, 0, tar, 0, name.length);
                System.arraycopy(size, 0, tar, 124, size.length);
                tar[156] = '0';
                System.arraycopy(gz.toByteArray(), 0, tar, 512, gz.size());
                Path a = dir.resolve("p.aa"), b = dir.resolve("p.ab"), s1 = dir.resolve("s.flights");
                Files.write(a, Arrays.copyOf(tar, 300));
                Files.write(b, Arrays.copyOfRange(tar, 300, tar.length));
                FlightStore.fromArchive(List.of(a, b), FlightStore.UK).write(s1);
                var x = FlightStore.read(s1).aircraft;
                check(x.size() == 1 && x.get(0).fixes().size() == 2, "expected one aircraft with two usable fixes");
                var f0 = x.get(0).fixes().get(0);
                near(3200 * 0.3048 - 50, f0.alt(), 0.01); near(3400 * 0.3048 - 50, x.get(0).fixes().get(1).alt(), 0.01);
                near(1000.5, f0.time(), 1e-9); near(51.444, f0.ve(), 0.01); near(640 * 0.3048 / 60, f0.vu(), 1e-4);
                check(FlightStore.read(s1).query(FlightStore.UK, 2000, 3000).isEmpty(), "outside the time window");
            });
            test("mains hum is matched to the right second of a grid file, and noise is not called hum", () -> {
                Random g = new Random(5);
                long day = java.time.LocalDate.of(2026, 1, 2).toEpochDay() * 86400;
                double[] f1 = new double[7200];
                double v = 0;
                for (int i = 0; i < f1.length; i++) { v = 0.995 * v + 0.004 * g.nextGaussian(); f1[i] = 50 + v; }
                StringBuilder csv = new StringBuilder("dtm,f\n"); // starts an hour before midnight, which is written as just a date
                var form = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(java.time.ZoneOffset.UTC);
                for (int i = 0; i < f1.length; i++) {
                    String at = form.format(java.time.Instant.ofEpochSecond(day - 3600 + i));
                    csv.append(at.endsWith("00:00:00") ? at.substring(0, 10) : at).append(',').append(String.format(Locale.ROOT, "%.3f", f1[i])).append('\n');
                }
                Path c = dir.resolve("g.csv");
                Files.writeString(c, csv);
                float[] x = new float[150_000], noise = new float[150_000];
                double phase = 0;
                for (int i = 0; i < x.length; i++) {
                    phase += 2 * Math.PI * f1[4000 + i / 1000] * 1.00005 / 1000;
                    noise[i] = (float) g.nextGaussian();
                    x[i] = (float) (0.3 * Math.sin(2 * phase) + 0.2 * Math.sin(4 * phase) + 0.2 * Math.sin(6 * phase)) + noise[i];
                }
                check(!Hum.measure(noise).audible(), "noise was called hum");
                var h = Hum.measure(x);
                check(h.audible(), "hum was missed");
                var best = Hum.match(h, Hum.Grid.read(List.of(c), day - 3600, day + 3600), 3).get(0);
                near(day - 3600 + 4000, best.start(), 2);
                near(0.0025, best.offset(), 0.001);
                check(best.clear(), "should be a clear match");
            });
            test("Doppler passes and cuts are counted, and noise has neither", () -> {
                Random g = new Random(6);
                float[] x = new float[200_000], noise = new float[200_000];
                double phase = 0;
                for (int i = 0; i < x.length; i++) {
                    double t = i / 1000.0;
                    double hz = 90 - 12 * Math.tanh((t - 50) / 8) + (t > 100 ? 14 : 0) - (t > 100 ? 10 * Math.tanh((t - 150) / 8) : 0); // two aircraft, cut at 100 s
                    phase += 2 * Math.PI * hz / 1000;
                    noise[i] = (float) g.nextGaussian();
                    x[i] = (float) (0.6 * Math.sin(phase) + 0.4 * Math.sin(2 * phase) + 0.3 * Math.sin(3 * phase)) + noise[i];
                }
                var r = Scan.run(x);
                check(r.passes() == 2, "expected 2 passes, got " + r.passes());
                check(r.cuts().size() == 1, "expected 1 cut, got " + r.cuts());
                near(100, r.cuts().get(0), 1.5);
                var q = Scan.run(noise);
                check(q.passes() == 0 && q.cuts().isEmpty(), "noise gave passes or cuts");
            });
            test("two passing aircraft give the place and time without hum; the wrong flights give no match", () -> {
                LocalFrame at = new LocalFrame(52.3, -1.2);
                double t0 = 1_780_000_000.0;
                List<FlightTrack> real = new ArrayList<>(), wrong = new ArrayList<>();
                Random g = new Random(7);
                for (int k = 0; k < 2; k++) {
                    double heading = 0.4 + 1.9 * k, off = k == 0 ? 900 : -1300, pass = t0 + 60 + 110 * k;
                    real.add(path("r" + k + "/C172", at, heading, off, pass, 55 + 10 * k, 0.0006 * (k + 1)));
                }
                for (int k = 0; k < 25; k++)
                    wrong.add(path("w" + k + "/P28A", new LocalFrame(51 + 3 * g.nextDouble(), -3 + 3 * g.nextDouble()), 6 * g.nextDouble(),
                        1000, t0 + 1200 * g.nextDouble() - 600, 45 + 25 * g.nextDouble(), 0.002 * g.nextGaussian()));
                List<Scan.Tone> tones = new ArrayList<>();
                for (int k = 0; k < 2; k++) {
                    var p3 = new FlightTrack.Path3(real.get(k), at);
                    double[] c = new double[70], q = new double[7];
                    for (int i = 0; i < c.length; i++) c[i] = Math.log((90 + 8 * k) * still.ratio(p3, 0, 0, 101.5, t0 + 25 + 110 * k + i, q)) + 0.002 * g.nextGaussian();
                    tones.add(new Scan.Tone(25 + 110 * k, c, 0, Scan.passes(c, 25 + 110 * k), 4));
                }
                List<FlightTrack> all = new ArrayList<>(wrong);
                all.addAll(real);
                Terrain flat = (la, lo) -> 100;
                var places = new Locator(tones, all, flat, still, t0 - 600, t0 + 600).solve(20).places();
                var best = places.get(0);
                System.out.printf("        off by %.0f m and %.1f s%n", Locator.metres(best.lat(), best.lon(), 52.3, -1.2), best.start() - t0);
                near(0, Locator.metres(best.lat(), best.lon(), 52.3, -1.2), 150);
                near(t0, best.start(), 2.5);
                check(Finder.judge(places) == Finder.Verdict.STRONG, "should be a strong match");
                var none = new Locator(tones, wrong, flat, still, t0 - 600, t0 + 600).solve(20).places();
                check(Finder.judge(none) == Finder.Verdict.NONE, "unrelated flights should not match");
            });
            test("National Grid lines are drawn in the right place", () -> {
                double[] c = Report.latLon(651409.903, 313177.270); // Ordnance Survey's worked example, OSGB36
                near(52 + 39 / 60.0 + 27.2531 / 3600, c[0], 1e-6); near(1 + 43 / 60.0 + 4.5177 / 3600, c[1], 1e-6);
            });
            test("aircraft, place and start time are found together when the clock is minutes out", () -> {
                // A varied flight: on a perfect circle, a later start is the same as standing further round it.
                for (long seed : new long[] {99, 109, 110}) {
                    var t = Simulator.make(new Simulator.Setup("t", 0.3, 0.8, 0.3, 0, -5, 0, 120, 2, true), seed);
                    double[] c = CurveSearch.trace(new Spectrum(t.audio()), 55, 170);
                    var hit = new CurveSearch(c, Simulator.START - 60, Simulator.START + 60, t.terrain(), t.air())
                        .search(t.reported(), 5000, 6000, 500, 3).get(0);
                    double[] d = new LocalFrame(t.lat(), t.lon()).toEnu(hit.lat(), hit.lon(), 0);
                    System.out.printf("        seed %d: off by %.0f m and %.1f s%n", seed, Math.hypot(d[0], d[1]), hit.start() - Simulator.START);
                    check(hit.flight().id.equals("TARGET"), "wrong aircraft");
                    near(0, Math.hypot(d[0], d[1]), 200); near(Simulator.START, hit.start(), 4);
                }
            });
        } finally {
            try (var files = Files.list(dir)) { for (Path p : files.toList()) Files.delete(p); }
            Files.delete(dir);
        }
        System.out.println(failed == 0 ? "All tests passed" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}