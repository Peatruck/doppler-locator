package doppler;

import java.util.*;

/** Invents flights, landscapes and recordings with a known answer. The matcher sees only degraded data. */
final class Simulator {
    /**
     * turn: steady deg/s; wander: random deg/s; accel: random m/s2; hills: relief scale in m;
     * snrDb: tone against all noise below 500 Hz, for an aircraft 1 km away; timeError: one-sigma seconds.
     */
    record Setup(String name, double turn, double wander, double accel, double hills, double snrDb,
                 double timeError, int seconds, int decoys, boolean blocking) {}

    record Trial(FlightTrack actual, List<FlightTrack> reported, Terrain terrain, float[] audio, Doppler air, double claimedStart,
                 double lat, double lon) {}

    static final double LAT = 52, LON = -1.5, START = 1_760_000_000;

    static Trial make(Setup s, long seed) {
        Random r = new Random(seed);
        LocalFrame frame = new LocalFrame(LAT, LON);
        Terrain land = hills(s.hills, new Random(seed + 1), s.decoys > 0 ? 48_000 : 18_000);
        double mid = START + s.seconds / 2.0;
        FlightTrack actual = fly("TARGET", s, frame, mid, 0, 0, new Random(seed + 2));
        List<FlightTrack> reported = new ArrayList<>();
        reported.add(report(actual, new Random(seed + 3)));
        for (int i = 0; i < s.decoys; i++) {
            Random q = new Random(seed + 10 + i);
            reported.add(report(fly("OTHER" + (i + 1), s, frame, mid, 60000 * (q.nextDouble() - 0.5),
                60000 * (q.nextDouble() - 0.5), q), q));
        }

        // Put the listener level with the aircraft's position within 10 s of the middle of the clip.
        double[] p = new double[7];
        new FlightTrack.Path3(actual, frame).at(mid - 5 + 20 * (r.nextDouble() - 0.5), p);
        double side = (r.nextBoolean() ? 1 : -1) * (300 + 3200 * r.nextDouble()), v = Math.hypot(p[3], p[4]);
        double[] ll = frame.toLatLon(p[0] + side * p[4] / v, p[1] - side * p[3] / v);
        double claimed = START + s.timeError * r.nextGaussian();
        Random q = new Random(seed + 4);
        // The real air differs from the matcher's assumption of still air at 340 m/s.
        Doppler air = new Doppler(340 + 2 * q.nextGaussian(), 4 * q.nextGaussian(), 4 * q.nextGaussian());
        return new Trial(actual, reported, land, record(actual, frame, land, ll, s, air, q), air, claimed, ll[0], ll[1]);
    }

    private static FlightTrack fly(String id, Setup s, LocalFrame frame, double mid, double e, double n, Random r) {
        double head = 2 * Math.PI * r.nextDouble(), speed = 55 + 35 * r.nextDouble(), alt = 350 + 1000 * r.nextDouble();
        double turn = s.turn * (r.nextBoolean() ? 1 : -1), climb = s.wander == 0 ? 0 : 1.5 * r.nextGaussian();
        double dt = 0.5, wander = 0, accel = 0, x = 0, y = 0;
        int steps = (int) ((s.seconds + 160) / dt);
        double[][] a = new double[steps][];
        for (int i = 0; i < steps; i++) {
            a[i] = new double[] {x, y, alt, speed * Math.sin(head), speed * Math.cos(head), climb};
            // Random turning and acceleration that persist for about 10 s.
            wander += -wander * dt / 10 + s.wander * Math.sqrt(2 * dt / 10) * r.nextGaussian();
            accel += -accel * dt / 10 + s.accel * Math.sqrt(2 * dt / 10) * r.nextGaussian();
            double h2 = head + Math.toRadians(turn + wander) * dt, v2 = Math.max(45, Math.min(110, speed + accel * dt));
            x += dt / 2 * (speed * Math.sin(head) + v2 * Math.sin(h2));
            y += dt / 2 * (speed * Math.cos(head) + v2 * Math.cos(h2));
            alt += climb * dt;
            head = h2;
            speed = v2;
        }
        double[] c = a[steps / 2];
        List<FlightTrack.Fix> fixes = new ArrayList<>();
        for (int i = 0; i < steps; i++) {
            double[] q = a[i];
            double px = q[0] - c[0] + e, py = q[1] - c[1] + n;
            double[] ll = frame.toLatLon(px, py);
            fixes.add(new FlightTrack.Fix(mid + (i - steps / 2) * dt, ll[0], ll[1], q[2], q[3], q[4], q[5]));
        }
        return new FlightTrack(id, fixes);
    }

    /** ADS-B-like: a fix every 5 s, 10 m position noise, 25 ft altitude steps with an offset, rounded velocities. */
    private static FlightTrack report(FlightTrack f, Random r) {
        double offset = 20 * r.nextGaussian(), stamp = 0.3 * r.nextGaussian();
        List<FlightTrack.Fix> out = new ArrayList<>();
        for (int i = r.nextInt(10); i < f.fixes.size(); i += 10) {
            var x = f.fixes.get(i);
            out.add(new FlightTrack.Fix(x.time() + stamp, x.lat() + 10 * r.nextGaussian() / 111_200,
                x.lon() + 10 * r.nextGaussian() / 68_600, Math.round((x.alt() + offset) / 7.62) * 7.62,
                x.ve() + 0.3 * r.nextGaussian(), x.vn() + 0.3 * r.nextGaussian(), Math.round(x.vu() / 0.325) * 0.325));
        }
        return new FlightTrack(f.id, out);
    }

    private static Terrain hills(double relief, Random r, double reach) {
        if (relief == 0) return (la, lo) -> 60;
        int n = 14;
        double[][] w = new double[n][];
        for (int i = 0; i < n; i++) {
            double len = 1500 * Math.pow(6, r.nextDouble()), dir = 2 * Math.PI * r.nextDouble();
            w[i] = new double[] {2 * Math.PI / len * Math.cos(dir) * 68_600, 2 * Math.PI / len * Math.sin(dir) * 111_200,
                2 * Math.PI * r.nextDouble(), relief * Math.sqrt(len / 9000) * Math.sqrt(2.0 / n)};
        }
        Terrain exact = (la, lo) -> {
            double z = 150;
            for (double[] k : w) z += k[3] * Math.sin(k[0] * (lo - LON) + k[1] * (la - LAT) + k[2]);
            return Math.max(0, z);
        };
        // Stored at 100 m spacing and interpolated, as real elevation data would be.
        int size = (int) (reach / 50) + 1;
        double dLat = 100 / 111_200.0, dLon = 100 / 68_600.0, half = (size - 1) / 2.0;
        float[] g = new float[size * size];
        for (int j = 0; j < size; j++)
            for (int i = 0; i < size; i++) g[j * size + i] = (float) exact.elevation(LAT + (j - half) * dLat, LON + (i - half) * dLon);
        return (la, lo) -> {
            double x = (lo - LON) / dLon + half, y = (la - LAT) / dLat + half;
            if (!(x >= 0 && y >= 0 && x < size - 1 && y < size - 1)) return exact.elevation(la, lo);
            int i = (int) x, j = (int) y, k = j * size + i;
            double a = x - i, b = y - j;
            return (1 - b) * ((1 - a) * g[k] + a * g[k + 1]) + b * ((1 - a) * g[k + size] + a * g[k + size + 1]);
        };
    }

    private static float[] record(FlightTrack f, LocalFrame frame, Terrain land, double[] ll, Setup s, Doppler air, Random r) {
        double ground = land.elevation(ll[0], ll[1]) + 1.5;
        double[] at = frame.toEnu(ll[0], ll[1], ground), st = new double[7];
        var path = new FlightTrack.Path3(f, frame);
        double grid = 0.05;
        int m = (int) (s.seconds / grid) + 2;
        double[] ratio = new double[m], amp = new double[m];
        for (int i = 0; i < m; i++) {
            ratio[i] = air.ratio(path, at[0], at[1], at[2], START + i * grid, st);
            if (Double.isNaN(ratio[i])) throw new IllegalStateException("Simulated flight too short");
            double[] src = frame.toLatLon(st[0], st[1]);
            double flat = Math.hypot(st[0] - at[0], st[1] - at[1]);
            double h = st[2] - frame.toEnu(src[0], src[1], 0)[2];
            double loss = Terrain.blockingDb(land, ll[0], ll[1], ground, src[0], src[1], h, Math.max(1, flat));
            amp[i] = 1000 / Math.hypot(flat, st[2] - at[2]) * Math.pow(10, -loss / 20);
        }
        float[] x = new float[s.seconds * Audio.RATE];
        double pitch = 80 + 40 * r.nextDouble(), tone = Math.sqrt(2) * Math.pow(10, s.snrDb / 20), drift = 0, phase = 0, rumble = 0;
        double hum = tone * (0.5 + r.nextDouble()), humPhase = 0, humOff = 0.03 * r.nextGaussian();
        for (int i = 0; i < x.length; i++) {
            double u = (double) i / Audio.RATE / grid;
            int k = (int) u;
            double a = amp[k] + (u - k) * (amp[k + 1] - amp[k]);
            // Engine speed wanders by about 0.1 %, which no flight data can predict.
            drift += -drift / (10.0 * Audio.RATE) + 0.001 * Math.sqrt(2 / (10.0 * Audio.RATE)) * r.nextGaussian();
            phase += 2 * Math.PI * pitch * (1 + drift) * (ratio[k] + (u - k) * (ratio[k + 1] - ratio[k])) / Audio.RATE;
            humPhase += 2 * Math.PI * (50 + humOff) / Audio.RATE;
            rumble = 0.97 * rumble + 0.12 * r.nextGaussian();
            x[i] = (float) (tone * a * (Math.sin(phase) + 0.6 * Math.sin(2 * phase) + 0.4 * Math.sin(3 * phase))
                + hum * (0.4 * Math.sin(humPhase) + Math.sin(2 * humPhase) + 0.3 * Math.sin(3 * humPhase))
                + 0.87 * r.nextGaussian() + rumble);
        }
        return x;
    }
}