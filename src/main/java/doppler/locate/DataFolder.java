package doppler.locate;

import doppler.flight.UnixTime;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The folder that holds flights, grid frequency and ground heights. */
public record DataFolder(Path root) {
    private static final Pattern FLIGHTS_FILE_NAME = Pattern.compile("uk-(\\d{4}-\\d\\d-\\d\\d)[.]flights");
    private static final Pattern GRID_FILE_NAME = Pattern.compile("fnew-(\\d{4})-(\\d+)[.]csv");

    /** A file with the period that it covers, as Unix times. The end is exclusive. */
    record DatedFile(Path path, long start, long end) {}

    public Path terrainFile() {
        return root.resolve("terrain.bin.gz");
    }

    Path gridFolder() {
        return root.resolve("neso");
    }

    /** Daily flight files that a recording made within the window may need, by name. */
    List<DatedFile> flightDays(SearchWindow window) throws IOException {
        return datedFiles(root, FLIGHTS_FILE_NAME, window, (name, path) -> {
            LocalDate day = LocalDate.parse(name.group(1));
            return new DatedFile(path, UnixTime.startOf(day), UnixTime.startOf(day.plusDays(1)));
        });
    }

    /** Monthly grid frequency files that a recording made within the window may need, by name. */
    List<DatedFile> gridMonths(SearchWindow window) throws IOException {
        if (!Files.isDirectory(gridFolder())) {
            return List.of();
        }
        return datedFiles(gridFolder(), GRID_FILE_NAME, window, (name, path) -> {
            YearMonth month = YearMonth.of(Integer.parseInt(name.group(1)), Integer.parseInt(name.group(2)));
            return new DatedFile(path, UnixTime.startOf(month.atDay(1)),
                UnixTime.startOf(month.plusMonths(1).atDay(1)));
        });
    }

    private interface DateReader {
        DatedFile read(Matcher name, Path path);
    }

    private static List<DatedFile> datedFiles(Path folder, Pattern fileName, SearchWindow window, DateReader reader)
        throws IOException {
        Function<Path, Stream<DatedFile>> toDatedFile = path -> {
            Matcher name = fileName.matcher(path.getFileName().toString());
            return name.matches() ? Stream.of(reader.read(name, path)) : Stream.empty();
        };
        try (Stream<Path> files = Files.list(folder)) {
            return files.sorted().flatMap(toDatedFile).filter(file -> window.overlaps(file.start, file.end)).toList();
        }
    }
}
