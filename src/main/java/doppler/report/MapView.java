package doppler.report;

import doppler.geo.GeoPoint;
import doppler.geo.ReliefMap;
import doppler.geo.UkMapPixels;
import doppler.geo.UkTerrain;
import doppler.report.Markup.ImageType;
import doppler.report.Markup.JsonObject;
import java.awt.image.BufferedImage;
import java.io.IOException;

/**
 * A rectangle of the UK map as it is drawn on the page.
 *
 * @param left  edge of the area in {@link UkMapPixels}, as are the other edges
 * @param scale page units for each map pixel
 */
record MapView(double left, double top, double right, double bottom, double scale) {
    /** Width of every map in page units. */
    private static final double WIDTH = 460;
    /** Twice the width on the page, so that maps look sharp on fine screens. */
    private static final int IMAGE_WIDTH = 920;

    static MapView of(double left, double top, double right, double bottom) {
        return new MapView(left, top, right, bottom, WIDTH / (right - left));
    }

    double x(double longitude) {
        return (UkMapPixels.x(longitude) - left) * scale;
    }

    double y(double latitude) {
        return (UkMapPixels.y(latitude) - top) * scale;
    }

    /** A point as a JSON pair of page coordinates. */
    String pagePoint(GeoPoint point) {
        return "[" + Markup.number(x(point.longitude())) + "," + Markup.number(y(point.latitude())) + "]";
    }

    /** Starts the description of a map with its size and background. */
    JsonObject toJson(UkTerrain terrain) throws IOException {
        BufferedImage relief = ReliefMap.draw(terrain, left, top, right, bottom, IMAGE_WIDTH);
        return new JsonObject()
            .number("width", WIDTH)
            .number("height", (bottom - top) * scale)
            .text("image", Markup.dataUrl(relief, ImageType.JPEG));
    }
}
