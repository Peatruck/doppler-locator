package doppler;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** One day of UK flights in a compact file, so the multi-gigabyte worldwide archive is read only once. */
final class FlightStore {
    static final TraceArchive.Box UK = new TraceArchive.Box(49.8, -8.2, 60.9, 1.8);
    /** GPS heights are above the WGS84 ellipsoid, which lies 45-57 m below sea level across the UK. */
    static final double UK_GEOID = 50;
    private static final int MAGIC = 0x464C5431;

    final List<TraceArchive.Aircraft> aircraft;

    FlightStore(List<TraceArchive.Aircraft> aircraft) { this.aircraft = aircraft; }

    static FlightStore fromArchive(List<Path> parts, TraceArchive.Box box) throws IOException {
        List<TraceArchive.Aircraft> all = new ArrayList<>();
        TraceArchive.read(parts, box, all::add);
        all.sort(Comparator.comparing(TraceArchive.Aircraft::hex));
        return new FlightStore(all);
    }

    void write(Path file) throws IOException {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (var o = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp), 1 << 20))) {
            o.writeInt(MAGIC);
            o.writeInt(aircraft.size());
            for (var a : aircraft) {
                o.writeUTF(a.hex());
                o.writeUTF(a.typeCode());
                o.writeInt(a.fixes().size());
                for (var f : a.fixes()) {
                    o.writeDouble(f.time());
                    o.writeInt((int) Math.round(f.lat() * 1e7));
                    o.writeInt((int) Math.round(f.lon() * 1e7));
                    o.writeFloat((float) f.alt());
                    o.writeFloat((float) f.ve());
                    o.writeFloat((float) f.vn());
                    o.writeFloat((float) f.vu());
                }
            }
        }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    static FlightStore read(Path file) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 1 << 20))) {
            if (in.readInt() != MAGIC) throw new IOException("Not a flight store: " + file);
            int n = in.readInt();
            List<TraceArchive.Aircraft> all = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                String hex = in.readUTF(), type = in.readUTF();
                int m = in.readInt();
                List<FlightTrack.Fix> fixes = new ArrayList<>(m);
                for (int k = 0; k < m; k++)
                    fixes.add(new FlightTrack.Fix(in.readDouble(), in.readInt() / 1e7, in.readInt() / 1e7,
                        in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat()));
                all.add(new TraceArchive.Aircraft(hex, type, fixes));
            }
            return new FlightStore(all);
        }
    }

    /** Tracks with data in the box during the time window. Names are "hex/type". */
    List<FlightTrack> query(TraceArchive.Box box, double from, double to) {
        List<FlightTrack> out = new ArrayList<>();
        for (var a : aircraft) {
            var f = a.fixes().stream().filter(x -> x.time() >= from && x.time() <= to).toList();
            if (f.size() > 1 && f.stream().anyMatch(x -> box.has(x.lat(), x.lon()))) out.add(new FlightTrack(a.hex() + "/" + a.typeCode(), f));
        }
        return out;
    }
}