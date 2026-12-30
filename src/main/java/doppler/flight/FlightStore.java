package doppler.flight;

import doppler.geo.GeoBox;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** One day of flights in a compact file, so the multi-gigabyte worldwide archive is read only once. */
public final class FlightStore {
    /** First four bytes of every store: "FLT1". */
    private static final int FILE_SIGNATURE = 0x464C5431;
    private static final int BUFFER_BYTES = 1 << 20;
    /** Latitudes and longitudes are stored as whole numbers of this fraction of a degree, about 1 cm. */
    private static final double STEPS_PER_DEGREE = 1e7;

    private final List<Aircraft> aircraft;

    private FlightStore(List<Aircraft> aircraft) {
        this.aircraft = aircraft;
    }

    /** Keeps the flights inside the box from a daily archive, which may be split into parts. */
    public static FlightStore fromArchive(List<Path> parts, GeoBox box) throws IOException {
        List<Aircraft> aircraft = new ArrayList<>();
        TraceArchive.read(parts, box, aircraft::add);
        aircraft.sort(Comparator.comparing(Aircraft::hex));
        return new FlightStore(aircraft);
    }

    public static FlightStore read(Path file) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), BUFFER_BYTES))) {
            if (in.readInt() != FILE_SIGNATURE) {
                throw new IOException("Not a flight store: " + file);
            }
            int aircraftCount = in.readInt();
            List<Aircraft> aircraft = new ArrayList<>(aircraftCount);
            for (int i = 0; i < aircraftCount; i++) {
                aircraft.add(readAircraft(in));
            }
            return new FlightStore(aircraft);
        }
    }

    private static Aircraft readAircraft(DataInputStream in) throws IOException {
        String hex = in.readUTF();
        String typeCode = in.readUTF();
        int fixCount = in.readInt();
        List<AircraftFix> fixes = new ArrayList<>(fixCount);
        for (int i = 0; i < fixCount; i++) {
            fixes.add(new AircraftFix(in.readDouble(), in.readInt() / STEPS_PER_DEGREE, in.readInt() / STEPS_PER_DEGREE,
                in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat()));
        }
        return new Aircraft(hex, typeCode, fixes);
    }

    public void write(Path file) throws IOException {
        Path unfinished = file.resolveSibling(file.getFileName() + ".tmp");
        try (var out = new DataOutputStream(
            new BufferedOutputStream(Files.newOutputStream(unfinished), BUFFER_BYTES))) {
            out.writeInt(FILE_SIGNATURE);
            out.writeInt(aircraft.size());
            for (Aircraft one : aircraft) {
                writeAircraft(out, one);
            }
        }
        Files.move(unfinished, file, StandardCopyOption.REPLACE_EXISTING);
    }

    private static void writeAircraft(DataOutputStream out, Aircraft aircraft) throws IOException {
        out.writeUTF(aircraft.hex());
        out.writeUTF(aircraft.typeCode());
        out.writeInt(aircraft.fixes().size());
        for (AircraftFix fix : aircraft.fixes()) {
            out.writeDouble(fix.time());
            out.writeInt((int) Math.round(fix.latitude() * STEPS_PER_DEGREE));
            out.writeInt((int) Math.round(fix.longitude() * STEPS_PER_DEGREE));
            out.writeFloat((float) fix.altitude());
            out.writeFloat((float) fix.velocityEast());
            out.writeFloat((float) fix.velocityNorth());
            out.writeFloat((float) fix.velocityUp());
        }
    }

    public List<Aircraft> aircraft() {
        return aircraft;
    }

    /** Tracks with data in the box during the time window. */
    public List<FlightTrack> query(GeoBox box, double from, double to) {
        List<FlightTrack> tracks = new ArrayList<>();
        for (Aircraft one : aircraft) {
            List<AircraftFix> inWindow = one.fixes().stream().filter(fix -> fix.time() >= from && fix.time() <= to)
                .toList();
            if (inWindow.size() > 1
                && inWindow.stream().anyMatch(fix -> box.contains(fix.latitude(), fix.longitude()))) {
                tracks.add(new FlightTrack(one.flightId(), inWindow));
            }
        }
        return tracks;
    }
}
