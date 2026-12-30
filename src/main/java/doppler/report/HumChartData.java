package doppler.report;

import doppler.hum.HumMatch;
import doppler.hum.HumTrack;
import doppler.locate.HumTiming;
import doppler.report.Markup.JsonObject;
import java.util.Arrays;
import java.util.stream.IntStream;

/** The chart of the hum's frequency against the grid's. */
final class HumChartData {
    private HumChartData() {}

    /** Only for hum that was matched to a time. */
    static JsonObject toJson(HumTiming hum) {
        HumMatch match = hum.bestMatch();
        float[] grid = hum.gridFrequency();
        return new JsonObject()
            .number("start", hum.stretchStart() + HumTrack.WINDOW_SECONDS / 2.0)
            .json("heard", Markup.preciseNumbers(
                Arrays.stream(hum.track().frequency()).map(frequency -> frequency - match.clockOffset())))
            .json("grid", Markup.preciseNumbers(IntStream.range(0, grid.length).mapToDouble(i -> grid[i])))
            .text("recordingStart", ReportText.time(hum.recordingStart()))
            .preciseNumber("difference", match.difference())
            .preciseNumber("nextDifference", match.nextDifference());
    }
}
