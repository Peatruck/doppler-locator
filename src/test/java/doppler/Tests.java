package doppler;

import doppler.acoustics.DopplerModelTest;
import doppler.acoustics.SoundBlockingTest;
import doppler.audio.ResamplerTest;
import doppler.flight.FlightCsvTest;
import doppler.flight.FlightStoreTest;
import doppler.geo.AsciiGridTerrainTest;
import doppler.geo.LocalFrameTest;
import doppler.geo.NationalGridTest;
import doppler.hum.HumTest;
import doppler.locate.PlaceSearchTest;
import doppler.search.CurveSearchTest;
import doppler.search.SpectrumMatcherTest;
import doppler.tone.ToneScannerTest;

/** Runs every test. Uses plain Java, so the project needs no downloads. Run with: .\build.ps1 test */
public final class Tests {
    private Tests() {}

    public static void main(String[] arguments) {
        TestRunner runner = new TestRunner();
        LocalFrameTest.addTo(runner);
        NationalGridTest.addTo(runner);
        AsciiGridTerrainTest.addTo(runner);
        DopplerModelTest.addTo(runner);
        SoundBlockingTest.addTo(runner);
        ResamplerTest.addTo(runner);
        FlightCsvTest.addTo(runner);
        FlightStoreTest.addTo(runner);
        HumTest.addTo(runner);
        ToneScannerTest.addTo(runner);
        SpectrumMatcherTest.addTo(runner);
        CurveSearchTest.addTo(runner);
        PlaceSearchTest.addTo(runner);
        System.exit(runner.finish() ? 0 : 1);
    }
}
