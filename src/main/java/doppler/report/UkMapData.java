package doppler.report;

import doppler.geo.GeoBox;
import doppler.geo.GeoPoint;
import doppler.geo.NationalGrid;
import doppler.geo.UkMapPixels;
import doppler.geo.UkTerrain;
import doppler.locate.Place;
import doppler.report.Markup.JsonObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;

/** The map of the whole UK, with the best place in each 20 km square, over the National Grid. */
final class UkMapData {
    /**
     * Size of the squares in degrees. A degree of longitude is shorter, by about this ratio in the middle of the UK.
     */
    private static final double SQUARE_LATITUDE = 20_000 / 111_250.0;
    private static final double LONGITUDE_RATIO = 1.75;
    private static final double SQUARE_LONGITUDE = SQUARE_LATITUDE * LONGITUDE_RATIO;

    /** Squares of the National Grid that are drawn, each 100 km across. */
    private static final int GRID_SQUARES_EAST = 7;
    private static final int GRID_SQUARES_NORTH = 12;
    /** Grid lines curve on this map, so each is drawn as this many short pieces. */
    private static final int PIECES_PER_LINE = 24;
    /** Where a square's name goes, in metres from its south-west corner. */
    private static final double NAME_EAST = 9_000;
    private static final double NAME_NORTH = 82_000;

    private record Square(int north, int east) {
        static Square of(GeoPoint point) {
            return new Square((int) Math.floor(point.latitude() / SQUARE_LATITUDE),
                (int) Math.floor(point.longitude() / SQUARE_LONGITUDE));
        }
    }

    private final MapView view;

    private UkMapData(MapView view) {
        this.view = view;
    }

    static JsonObject toJson(List<Place> places, UkTerrain terrain) throws IOException {
        MapView view = MapView.of(UkMapPixels.x(GeoBox.UK.west()), UkMapPixels.y(GeoBox.UK.north()),
            UkMapPixels.x(GeoBox.UK.east()), UkMapPixels.y(GeoBox.UK.south()));
        UkMapData data = new UkMapData(view);
        JsonObject json = view.toJson(terrain)
            .json("gridLines", data.gridLines())
            .json("gridNames", data.gridNames())
            .json("squares", data.squares(places));
        if (!places.isEmpty()) {
            json.json("best", view.pagePoint(places.get(0).point()));
        }
        return json;
    }

    private String squares(List<Place> places) {
        Map<Square, Place> bestInSquare = new LinkedHashMap<>();
        for (Place place : places) {
            bestInSquare.merge(Square.of(place.point()), place,
                (kept, other) -> kept.misfit() <= other.misfit() ? kept : other);
        }
        return Markup.array(bestInSquare.entrySet().stream().map(entry -> square(entry.getKey(), entry.getValue())));
    }

    private String square(Square square, Place best) {
        double south = square.north * SQUARE_LATITUDE;
        double west = square.east * SQUARE_LONGITUDE;
        double x = view.x(west);
        double y = view.y(south + SQUARE_LATITUDE);
        return new JsonObject()
            .number("x", x)
            .number("y", y)
            .number("width", view.x(west + SQUARE_LONGITUDE) - x)
            .number("height", view.y(south) - y)
            .number("misfit", 100 * best.misfit())
            .text("place", String.format(Locale.ROOT, "%.4f, %.4f", best.point().latitude(), best.point().longitude()))
            .text("flights", ReportText.flights(best))
            .toString();
    }

    /** The datum shift of about 100 m is ignored: it is invisible at this scale. */
    private String gridLines() {
        List<String> lines = new ArrayList<>();
        for (int east = 0; east <= GRID_SQUARES_EAST; east++) {
            lines.add(gridLine(east, 0, east, GRID_SQUARES_NORTH));
        }
        for (int north = 0; north <= GRID_SQUARES_NORTH; north++) {
            lines.add(gridLine(0, north, GRID_SQUARES_EAST, north));
        }
        return Markup.array(lines.stream());
    }

    /** A line between two corners, counted in grid squares from the origin. */
    private String gridLine(int fromEast, int fromNorth, int toEast, int toNorth) {
        return Markup.array(IntStream.rangeClosed(0, PIECES_PER_LINE).mapToObj(i -> {
            double fraction = i / (double) PIECES_PER_LINE;
            return view.pagePoint(NationalGrid.toGeo(
                (fromEast + (toEast - fromEast) * fraction) * NationalGrid.SQUARE_SIZE,
                (fromNorth + (toNorth - fromNorth) * fraction) * NationalGrid.SQUARE_SIZE));
        }));
    }

    private String gridNames() {
        List<String> names = new ArrayList<>();
        for (int east = 0; east < GRID_SQUARES_EAST; east++) {
            for (int north = 0; north < GRID_SQUARES_NORTH; north++) {
                GeoPoint position = NationalGrid.toGeo(
                    east * NationalGrid.SQUARE_SIZE + NAME_EAST, north * NationalGrid.SQUARE_SIZE + NAME_NORTH);
                names.add(new JsonObject()
                    .number("x", view.x(position.longitude()))
                    .number("y", view.y(position.latitude()))
                    .text("name", NationalGrid.squareName(east, north))
                    .toString());
            }
        }
        return Markup.array(names.stream());
    }
}
