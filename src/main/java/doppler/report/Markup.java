package doppler.report;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.stream.Collectors;
import java.util.stream.DoubleStream;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

/** Writes values as HTML and JSON. */
final class Markup {
    enum ImageType {
        JPEG("jpg", "image/jpeg"), PNG("png", "image/png");

        final String formatName;
        final String mediaType;

        ImageType(String formatName, String mediaType) {
            this.formatName = formatName;
            this.mediaType = mediaType;
        }
    }

    private Markup() {}

    static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** A JSON number with up to two decimal places, or null for NaN. */
    static String number(double value) {
        return Double.isNaN(value) ? "null" : String.format(Locale.ROOT, "%.2f", value).replaceAll("\\.?0+$", "");
    }

    /** A JSON number with four decimal places, or null for NaN. */
    static String preciseNumber(double value) {
        return Double.isNaN(value) ? "null" : String.format(Locale.ROOT, "%.4f", value);
    }

    static String numbers(DoubleStream values) {
        return array(values.mapToObj(Markup::number));
    }

    static String preciseNumbers(DoubleStream values) {
        return array(values.mapToObj(Markup::preciseNumber));
    }

    /** A JSON array of items that are already JSON. */
    static String array(Stream<String> items) {
        return items.collect(Collectors.joining(",", "[", "]"));
    }

    /** An image as a data address, so that the page needs no other files. */
    static String dataUrl(BufferedImage image, ImageType type) throws IOException {
        var bytes = new ByteArrayOutputStream();
        if (!ImageIO.write(image, type.formatName, bytes)) {
            throw new IOException("Cannot write " + type.formatName);
        }
        return "data:" + type.mediaType + ";base64," + Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    /** Builds a JSON object member by member. */
    static final class JsonObject {
        private final StringJoiner members = new StringJoiner(",", "{", "}");

        /** Adds a value that is already JSON. */
        JsonObject json(String name, String value) {
            members.add("\"" + name + "\":" + value);
            return this;
        }

        JsonObject number(String name, double value) {
            return json(name, Markup.number(value));
        }

        JsonObject preciseNumber(String name, double value) {
            return json(name, Markup.preciseNumber(value));
        }

        /** Adds text, escaped so that the page can insert it as HTML. */
        JsonObject text(String name, String value) {
            return json(name, "\"" + escapeHtml(value).replace("\\", "\\\\") + "\"");
        }

        @Override
        public String toString() {
            return members.toString();
        }
    }
}
