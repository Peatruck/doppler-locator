package doppler.flight;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads flights from a CSV file. Times may be seconds since 1970 or ISO-8601, and columns may be in any order. */
public final class FlightCsv {
    private static final String BYTE_ORDER_MARK = "\uFEFF";

    private enum Column {
        FLIGHT_ID("flight_id"), TIME("time"), LATITUDE("lat"), LONGITUDE("lon"), ALTITUDE("alt_m"),
        SPEED("speed_mps"), TRACK("track_deg"), VERTICAL_RATE("vrate_mps");

        final String title;

        Column(String title) {
            this.title = title;
        }
    }

    private FlightCsv() {}

    public static List<FlightTrack> read(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file);
        if (lines.isEmpty()) {
            throw new IOException("Empty flight file: " + file);
        }
        int[] positions = columnPositions(lines.get(0), file);
        Map<String, List<AircraftFix>> fixesByFlight = new LinkedHashMap<>();
        for (int i = 1; i < lines.size(); i++) {
            if (lines.get(i).isBlank()) {
                continue;
            }
            try {
                Row row = new Row(lines.get(i).split(",", -1), positions);
                fixesByFlight.computeIfAbsent(row.text(Column.FLIGHT_ID), id -> new ArrayList<>()).add(row.toFix());
            } catch (RuntimeException e) {
                throw new IOException("Bad flight data on line " + (i + 1) + ": " + e.getMessage(), e);
            }
        }
        return fixesByFlight.entrySet().stream()
            .filter(flight -> flight.getValue().size() > 1)
            .map(flight -> new FlightTrack(flight.getKey(), flight.getValue()))
            .toList();
    }

    private static int[] columnPositions(String header, Path file) throws IOException {
        List<String> titles = Arrays.stream(header.replace(BYTE_ORDER_MARK, "").split(",")).map(String::trim).toList();
        int[] positions = new int[Column.values().length];
        for (Column column : Column.values()) {
            int position = titles.indexOf(column.title);
            if (position < 0) {
                throw new IOException("Missing column " + column.title + " in " + file);
            }
            positions[column.ordinal()] = position;
        }
        return positions;
    }

    private record Row(String[] cells, int[] positions) {
        String text(Column column) {
            return cells[positions[column.ordinal()]].trim();
        }

        double number(Column column) {
            double value = Double.parseDouble(text(column));
            if (!Double.isFinite(value)) {
                throw new NumberFormatException("not finite");
            }
            return value;
        }

        double time() {
            String time = text(Column.TIME);
            return time.contains("T") ? UnixTime.of(Instant.parse(time)) : Double.parseDouble(time);
        }

        AircraftFix toFix() {
            double speed = number(Column.SPEED);
            double track = Math.toRadians(number(Column.TRACK));
            return new AircraftFix(time(), number(Column.LATITUDE), number(Column.LONGITUDE), number(Column.ALTITUDE),
                speed * Math.sin(track), speed * Math.cos(track), number(Column.VERTICAL_RATE));
        }
    }
}
