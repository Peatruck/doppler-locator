package doppler.report;

import doppler.geo.GeoPoint;
import doppler.geo.UkMapPixels;
import doppler.geo.UkTerrain;
import doppler.locate.LocationResult;
import doppler.locate.MisfitCell;
import doppler.report.Markup.JsonObject;
import java.io.IOException;

/** The map of the 10 km around the best place, with the misfit in each 250 m square and the flights' paths. */
final class CloseUpMapData {
    private static final double KILOMETRES_TO_EDGE = 5;
    private static final double METRES_PER_KILOMETRE = 1000;
    /** Squares with a larger misfit are left blank. */
    private static final double MAX_DRAWN_MISFIT = 0.0125;
    /** The map's scale is measured over this many degrees of latitude, which are this many kilometres. */
    private static final double SCALE_DEGREES = 0.1;
    private static final double SCALE_KILOMETRES = 11.125;

    private CloseUpMapData() {}

    static JsonObject toJson(LocationResult result, UkTerrain terrain) throws IOException {
        GeoPoint best = result.places().get(0).point();
        double x = UkMapPixels.x(best.longitude());
        double y = UkMapPixels.y(best.latitude());
        double pixelsPerKilometre = (y - UkMapPixels.y(best.latitude() + SCALE_DEGREES)) / SCALE_KILOMETRES;
        double reach = KILOMETRES_TO_EDGE * pixelsPerKilometre;
        MapView view = MapView.of(x - reach, y - reach, x + reach, y + reach);
        double unitsPerKilometre = pixelsPerKilometre * view.scale();
        return view.toJson(terrain)
            .number("unitsPerKilometre", unitsPerKilometre)
            .number("cellSize", MisfitCell.SIZE / METRES_PER_KILOMETRE * unitsPerKilometre)
            .json("cells", cells(result, view))
            .json("tracks", tracks(result, view));
    }

    private static String cells(LocationResult result, MapView view) {
        return Markup.array(result.cells().stream()
            .filter(cell -> cell.misfit() <= MAX_DRAWN_MISFIT)
            .map(cell -> new JsonObject()
                .number("x", view.x(cell.centre().longitude()))
                .number("y", view.y(cell.centre().latitude()))
                .number("misfit", 100 * cell.misfit())
                .toString()));
    }

    private static String tracks(LocationResult result, MapView view) {
        return Markup.array(result.explained().stream().map(tone -> new JsonObject()
            .text("flight", tone.flight())
            .json("points", Markup.array(tone.track().stream().map(view::pagePoint)))
            .toString()));
    }
}
