package doppler.report;

import doppler.audio.Spectrogram;
import doppler.locate.LocationResult;
import doppler.report.Markup.ImageType;
import doppler.report.Markup.JsonObject;
import doppler.tone.Tone;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/** The chart of heard and predicted pitch, drawn over the spectrogram. */
final class ToneChartData {
    /** Range of the chart in Hz: a little wider than the band in which tones are looked for. */
    private static final double LOWEST_FREQUENCY = 45;
    private static final double HIGHEST_FREQUENCY = 180;
    private static final int FIRST_BIN = (int) Spectrogram.binPosition(LOWEST_FREQUENCY);
    private static final int BINS = Spectrogram.binsBetween(LOWEST_FREQUENCY, HIGHEST_FREQUENCY);

    /** Long recordings have several frames averaged into each column, to keep the image about this wide. */
    private static final int TYPICAL_COLUMNS = 1200;
    private static final int BINS_PER_ROW = 2;
    /** Sound is drawn in this grey, more solid where it is brighter, so that it suits light and dark pages. */
    private static final int GREY = 0x777777;
    private static final int OPACITY_SHIFT = 24;
    private static final float OPACITY_PER_BRIGHTNESS = 42;
    private static final float MAX_OPACITY = 230;

    private ToneChartData() {}

    static JsonObject toJson(LocationResult result) throws IOException {
        int framesPerColumn = Math.max(1, result.spectrogram().frames() / TYPICAL_COLUMNS);
        BufferedImage image = draw(result.spectrogram(), framesPerColumn);
        return new JsonObject()
            .number("lowestFrequency", LOWEST_FREQUENCY)
            .number("highestFrequency", HIGHEST_FREQUENCY)
            .number("imageStart", Spectrogram.frameTime(0))
            .number("imageEnd", Spectrogram.frameTime(image.getWidth() * framesPerColumn))
            .number("duration", result.scan().seconds())
            .text("image", Markup.dataUrl(image, ImageType.PNG))
            .json("cuts", Markup.numbers(result.scan().cuts().stream().mapToDouble(Double::doubleValue)))
            .json("heard", heard(result.scan().tones()))
            .json("predicted", predicted(result));
    }

    private static String heard(List<Tone> tones) {
        return Markup.array(tones.stream().map(tone -> new JsonObject()
            .number("start", tone.start())
            .json("values", Markup.numbers(Arrays.stream(tone.logPitch()).map(Math::exp)))
            .toString()));
    }

    private static String predicted(LocationResult result) {
        return Markup.array(result.explained().stream().map(explained -> new JsonObject()
            .number("start", result.scan().tones().get(explained.tone()).start())
            .text("flight", explained.flight())
            .json("values", Markup.numbers(Arrays.stream(explained.pitch())))
            .toString()));
    }

    private static BufferedImage draw(Spectrogram spectrogram, int framesPerColumn) {
        int columns = spectrogram.frames() / framesPerColumn;
        int rows = BINS / BINS_PER_ROW;
        BufferedImage image = new BufferedImage(columns, rows, BufferedImage.TYPE_INT_ARGB);
        for (int column = 0; column < columns; column++) {
            for (int row = 0; row < rows; row++) {
                float brightness = meanBrightness(
                    spectrogram, column * framesPerColumn, framesPerColumn, FIRST_BIN + BINS_PER_ROW * row);
                int opacity = (int) Math.max(0, Math.min(MAX_OPACITY, brightness * OPACITY_PER_BRIGHTNESS));
                image.setRGB(column, rows - 1 - row, opacity << OPACITY_SHIFT | GREY);
            }
        }
        return image;
    }

    private static float meanBrightness(Spectrogram spectrogram, int firstFrame, int frames, int firstBin) {
        float sum = 0;
        for (int frame = firstFrame; frame < firstFrame + frames; frame++) {
            for (int bin = firstBin; bin < firstBin + BINS_PER_ROW; bin++) {
                sum += spectrogram.brightness(frame, bin);
            }
        }
        return sum / (BINS_PER_ROW * frames);
    }
}
