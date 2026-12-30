package doppler.report;

import static doppler.report.Markup.escapeHtml;

import doppler.geo.UkTerrain;
import doppler.locate.HeardTone;
import doppler.locate.LocationResult;
import doppler.locate.Place;
import doppler.locate.SearchWindow;
import doppler.locate.Verdict;
import doppler.report.Markup.JsonObject;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Writes the findings as one self-contained web page with maps. The page itself is in this package's resources. */
public final class HtmlReport {
    private static final int PLACES_IN_TABLE = 10;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(\\w+)}}");

    private HtmlReport() {}

    public static void write(Path file, LocationResult result, UkTerrain terrain) throws IOException {
        Badge badge = Badge.of(result.verdict());
        Map<String, String> values = Map.ofEntries(
            Map.entry("style", readResource("report.css")),
            Map.entry("script", readResource("report.js")),
            Map.entry("data", chartData(result, terrain)),
            Map.entry("fileName", escapeHtml(result.file().getFileName().toString())),
            Map.entry("category", escapeHtml(ReportText.category(result))),
            Map.entry("badgeStyle", badge.style),
            Map.entry("badgeIcon", badge.icon),
            Map.entry("badgeText", badge.text),
            Map.entry("headline", escapeHtml(ReportText.headline(result))),
            Map.entry("detail", escapeHtml(ReportText.detail(result))),
            Map.entry("notes", notes(result)),
            Map.entry("tiles", tiles(result)),
            Map.entry("searched", escapeHtml(searched(result))),
            Map.entry("placeRows", placeRows(result.places())));
        Files.writeString(file, fillIn(readResource("report.html"), values));
    }

    private static String readResource(String name) throws IOException {
        try (InputStream in = HtmlReport.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new FileNotFoundException("The program is missing its file " + name
                    + "; run it with build.ps1, or add src/main/resources to the class path");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Replaces every {{name}} in one go, so that text which looks like a placeholder in a value is left alone. */
    private static String fillIn(String template, Map<String, String> values) {
        return PLACEHOLDER.matcher(template)
            .replaceAll(match -> Matcher.quoteReplacement(values.get(match.group(1))));
    }

    private static String chartData(LocationResult result, UkTerrain terrain) throws IOException {
        JsonObject data = new JsonObject().json("ukMap", UkMapData.toJson(result.places(), terrain).toString());
        if (!result.places().isEmpty() && !result.cells().isEmpty()) {
            data.json("closeUp", CloseUpMapData.toJson(result, terrain).toString());
        }
        data.json("tones", ToneChartData.toJson(result).toString());
        if (result.hum().isTimed()) {
            data.json("hum", HumChartData.toJson(result.hum()).toString());
        }
        // A closing tag inside the data would end the page's script early.
        return data.toString().replace("</", "<\\/");
    }

    private record Badge(String style, String icon, String text) {
        static Badge of(Verdict verdict) {
            return switch (verdict) {
                case STRONG -> new Badge("good", "✓", "Strong match");
                case SEVERAL -> new Badge("warn", "!", "Ambiguous");
                case NONE, NOT_SEARCHED -> new Badge("bad", "×", "Not placed");
            };
        }
    }

    private static String notes(LocationResult result) {
        if (!result.wasSearched()) {
            return ""; // already given as the detail
        }
        return result.notes().stream().map(note -> "<p class=sub>" + escapeHtml(note) + "</p>")
            .collect(Collectors.joining());
    }

    private static String tiles(LocationResult result) {
        int passes = result.scan().passCount();
        String passNote = switch (passes) {
            case 0 -> "No aircraft went by";
            case 1 -> "A known time helps";
            default -> "Enough without hum";
        };
        boolean humAudible = result.hum().track().audible();
        String timingNote = result.hum().isTimed() ? "Matched to the grid" : "No clear match in time";
        List<Double> cuts = result.scan().cuts();
        String cutNote = cuts.isEmpty() ? "Sounds continuous"
            : "At " + cuts.stream().map(cut -> Math.round(cut) + " s").collect(Collectors.joining(", "));
        String bestMisfit = result.places().isEmpty() ? "–" : ReportText.percent(result.places().get(0).misfit());
        return tile("Doppler passes heard", String.valueOf(passes), passNote)
            + tile("Mains hum", humAudible ? "Audible" : "Not audible",
                humAudible ? timingNote : "Cannot time the clip")
            + tile("Likely cuts", String.valueOf(cuts.size()), cutNote)
            + tile("Misfit of best place", bestMisfit,
                "Under " + Markup.number(100 * Verdict.MAX_STRONG_MISFIT) + "% is a good fit");
    }

    private static String tile(String label, String value, String note) {
        return "<div class=tile><div class=label>" + label + "</div><div class=value>" + escapeHtml(value)
            + "</div><div class=note>" + escapeHtml(note) + "</div></div>";
    }

    private static String searched(LocationResult result) {
        if (!result.wasSearched()) {
            return "";
        }
        SearchWindow window = result.window();
        String period = window.isKnown()
            ? ", for starts from " + ReportText.time(window.from()) + " to " + ReportText.time(window.to()) + "."
            : ", all days held.";
        return String.format(Locale.UK, "Searched %,d points beside UK flights", result.pointsTried()) + period;
    }

    private static String placeRows(List<Place> places) {
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < Math.min(PLACES_IN_TABLE, places.size()); i++) {
            Place place = places.get(i);
            long explained = place.tones().stream().filter(HeardTone::isExplained).count();
            rows.append("<tr>")
                .append(cell(String.valueOf(i + 1)))
                .append(cell(ReportText.coordinates(place)))
                .append(cell(ReportText.time(place.start())))
                .append(cell(ReportText.percent(place.misfit())))
                .append(cell(explained + " of " + place.tones().size()))
                .append(cell(String.valueOf(place.silentAircraft())))
                .append(cell(ReportText.flights(place)))
                .append("</tr>");
        }
        return rows.toString();
    }

    private static String cell(String text) {
        return "<td>" + escapeHtml(text) + "</td>";
    }
}
