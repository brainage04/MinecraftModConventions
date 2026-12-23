package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordingPerformanceStatsTest {
    private static final long MB = 1024L * 1024L;
    private static final ServerTickWindow.Reading STEADY = new ServerTickWindow.Reading(20.0, 10.0, 12.0);

    @Test
    void theOverlayShowsTicksAndHeapButNotTheRecordingMachinesFrameRate() {
        assertEquals(List.of("TPS 20.0", "mspt 12.5", "max mspt 31.0", "heap 1400/4096 MB"),
                text(new ServerTickWindow.Reading(20.0, 12.5, 31.0), false, null));
        assertEquals("TPS -", text(null, false, null).get(0));
        assertEquals("TPS - (paused)", text(null, true, null).get(0));
    }

    @Test
    void aStillViewShowsTheFullRateBecauseEveryPictureHasItsOwnTime() {
        assertEquals(60, rateOf(60, 1));
    }

    @Test
    void picturesShownThreeTimesShowAThirdOfTheRate() {
        assertEquals(20, rateOf(60, 3));
    }

    @Test
    void theFirstPictureAlreadyShowsAFullSecond() {
        assertEquals(60, rateOf(1, 1));
    }

    @Test
    void droppedPicturesLowerTheRateForOneSecond() {
        var rate = new GameCapture.PictureRate(60);
        for (int frame = 0; frame < 60; frame++) {
            rate.presented(frame);
        }
        for (int frame = 0; frame < 15; frame++) {
            rate.dropped();
        }
        assertEquals(45, rate.fps());
        for (int frame = 60; frame < 120; frame++) {
            rate.presented(frame);
        }
        assertEquals(60, rate.fps());
    }

    private static int rateOf(final int pictures, final int timesShown) {
        var rate = new GameCapture.PictureRate(60);
        for (int picture = 0; picture < pictures; picture++) {
            rate.presented(picture / timesShown * 50L / 3L);
        }
        return rate.fps();
    }

    @Test
    void aStallTooLongForItsColumnShowsThatItIsLonger() {
        var stalled = RecordingPerformanceStats.overlayLines(
                new ServerTickWindow.Reading(0.1, 34_271.0, 34_271.0), false, MB, MB, null).get(1);
        assertEquals("mspt >9999", stalled.text());
        assertEquals(List.of("mspt", ">9999"),
                FixedNumbers.placed(stalled, 100, String::length).stream().map(FixedNumbers.Part::text).toList());
    }

    @Test
    void namesStandAtTheLeftEdgeAndValuesAtTheRight() {
        for (var line : RecordingPerformanceStats.overlayLines(STEADY, false, 900 * MB, 4096 * MB, "GPU llvmpipe")) {
            List<FixedNumbers.Part> parts = FixedNumbers.placed(line, 200, String::length);
            assertEquals(0, parts.getFirst().x(), line.name());
            assertEquals(200, parts.getLast().x() + parts.getLast().text().length(), line.name());
        }
    }

    private static List<String> text(ServerTickWindow.Reading server, boolean paused, String renderer) {
        return RecordingPerformanceStats.overlayLines(server, paused, 1400 * MB, 4096 * MB, renderer).stream()
                .map(RecordingPerformanceStats.OverlayLine::text).toList();
    }

    @Test
    void theOverlayAddsAGpuRendererLineAndTagsSoftwareRasterizers() {
        String nvidiaLine = RecordingPerformanceStats.formatRendererLine("NVIDIA GeForce RTX 3080 / PCIe / SSE2", false);
        assertEquals("GPU NVIDIA GeForce RTX 3080", nvidiaLine);
        assertEquals("GPU NVIDIA GeForce GTX 1070",
                RecordingPerformanceStats.formatRendererLine("NVIDIA GeForce GTX 1070/PCIe/SSE2", false));
        assertEquals("GPU NVIDIA GeForce RTX 4090 Laptop GPU",
                RecordingPerformanceStats.formatRendererLine("NVIDIA GeForce RTX 4090 Laptop GPU/PCIe/SSE2", false));
        assertEquals("GPU AMD Radeon R7/R9 Graphics",
                RecordingPerformanceStats.formatRendererLine("AMD Radeon R7/R9 Graphics", false));

        String llvmpipeLine = RecordingPerformanceStats.formatRendererLine("llvmpipe (LLVM 21.1.8, 256 bits)", true);
        assertEquals("GPU llvmpipe (SOFTWARE)", llvmpipeLine);

        assertEquals("GPU llvmpipe (SOFTWARE)", text(STEADY, false, llvmpipeLine).get(4));

        assertTrue(RecordingPerformanceStats.isSoftwareRenderer("llvmpipe (LLVM 21.1.8, 256 bits)"));
        assertTrue(RecordingPerformanceStats.isSoftwareRenderer("Mesa Offscreen"));
        assertTrue(RecordingPerformanceStats.isSoftwareRenderer("softpipe"));
        assertTrue(RecordingPerformanceStats.isSoftwareRenderer("Microsoft Basic Render Driver"));
        assertFalse(RecordingPerformanceStats.isSoftwareRenderer("NVIDIA GeForce RTX 3080"));
        assertNull(RecordingPerformanceStats.formatRendererLine("   ", false));
        assertEquals("GPU CPU (SOFTWARE)", RecordingPerformanceStats.formatRendererLine("   ", true));
    }

    @Test
    void midRecordingSettingsDriftIsPreservedEvenWhenRestoredLater() {
        RecordingPerformanceStats stats = new RecordingPerformanceStats();
        stats.recordEnvironment("NVIDIA GeForce RTX 3080", false, 3, 1920, 1080, 70, 0.0);
        stats.add(60, 16.0, STEADY, MB, MB, 0);
        stats.recordEnvironment("NVIDIA GeForce RTX 3080", false, 2, 1920, 1080, 90, 0.0);
        stats.add(60, 16.0, STEADY, MB, MB, 1);
        stats.recordEnvironment("NVIDIA GeForce RTX 3080", false, 3, 1920, 1080, 70, 0.0);
        stats.add(60, 16.0, STEADY, MB, MB, 2);

        Properties summary = stats.summary();
        assertEquals("false", summary.getProperty("perfSettingsConsistent"));
        assertTrue(summary.getProperty("perfSettingsDrift").contains("guiScale:3->2"),
                summary.getProperty("perfSettingsDrift"));
        assertTrue(summary.getProperty("perfSettingsDrift").contains("fov:70->90"),
                summary.getProperty("perfSettingsDrift"));
    }

    @Test
    void blankSoftwareDeviceStillEmitsSoftwareRendererDiagnostics() {
        RecordingPerformanceStats stats = new RecordingPerformanceStats();
        stats.recordEnvironment("", true, 3, 1920, 1080, 70, 0.0);
        stats.add(30, 33.3, STEADY, MB, MB, 0);

        Properties summary = stats.summary();
        assertEquals("CPU", summary.getProperty("perfRenderer"));
        assertEquals("true", summary.getProperty("perfSoftwareRenderer"));
        assertEquals("true", summary.getProperty("perfSettingsConsistent"));
    }

    @Test
    void aLongGpuNameIsShownWholeWithoutItsDriver() {
        assertEquals("GPU AMD Radeon RX 7900 XTX Super Ultra Edition Extra Long Name",
                RecordingPerformanceStats.formatRendererLine(
                        "AMD Radeon RX 7900 XTX Super Ultra Edition Extra Long Name (radeonsi, navi31, LLVM 21.1.8)",
                        false));
    }

    @Test
    void theSummaryKeepsMeansPercentilesPeaksAndEnvironmentDiagnostics() {
        RecordingPerformanceStats stats = new RecordingPerformanceStats();
        stats.recordEnvironment("NVIDIA GeForce RTX 3080", false, 3, 1920, 1080, 70, 0.0);
        for (int frame = 0; frame < 95; frame++) {
            stats.add(100, 8.4, STEADY, 1000 * MB, 4096 * MB, 0);
        }
        for (int frame = 0; frame < 5; frame++) {
            stats.add(40, 30.2, new ServerTickWindow.Reading(16.7, 60.0, 60.0), 1500 * MB, 4096 * MB, 0);
        }
        Properties summary = stats.summary();

        assertEquals("97.00", summary.getProperty("perfFpsMean"));
        assertEquals("40", summary.getProperty("perfFpsMin"));
        assertEquals("9", summary.getProperty("perfFrameTimeP50Ms"));
        assertEquals("9", summary.getProperty("perfFrameTimeP95Ms"));
        assertEquals("30.20", summary.getProperty("perfFrameTimeMaxMs"));
        assertEquals("12.50", summary.getProperty("perfMsptMean"));
        assertEquals("60.00", summary.getProperty("perfMsptMax"));
        assertEquals("16.70", summary.getProperty("perfTpsMin"));
        assertEquals("1500.00", summary.getProperty("perfMemoryMaxMb"));
        assertEquals("4096.00", summary.getProperty("perfMemoryLimitMb"));
        assertEquals("NVIDIA GeForce RTX 3080", summary.getProperty("perfRenderer"));
        assertEquals("false", summary.getProperty("perfSoftwareRenderer"));
        assertEquals("3", summary.getProperty("perfGuiScale"));
        assertEquals("1920", summary.getProperty("perfWindowWidth"));
        assertEquals("1080", summary.getProperty("perfWindowHeight"));
        assertEquals("70", summary.getProperty("perfFov"));
        assertEquals("0.00", summary.getProperty("perfFovEffectScale"));
        assertEquals(ShowcaseStandard.OVERLAY_STANDARD_VERSION, summary.getProperty("perfOverlayStandardVersion"));
    }

    @Test
    void eachSecondKeepsItsLowestTicksPerSecondAndItsLongestTick() {
        RecordingPerformanceStats stats = new RecordingPerformanceStats();
        stats.add(60, 5, STEADY, MB, MB, -1);
        stats.add(60, 5, STEADY, MB, MB, 0);
        stats.add(60, 5, new ServerTickWindow.Reading(9.8, 512.0, 512.0), MB, MB, 2);
        stats.add(60, 5, new ServerTickWindow.Reading(1.0, 1000.0, 1000.0), MB, MB, 2);
        stats.add(60, 5, STEADY, MB, MB, 3);

        Properties summary = stats.summary();
        assertEquals("20.0 - 1.0 20.0", summary.getProperty("perfTpsMinPerSecond"));
        assertEquals("12.0 - 1000.0 12.0", summary.getProperty("perfMsptMaxPerSecond"));
        assertEquals("1000.00", summary.getProperty("perfMsptMax"));
        assertEquals("1.00", summary.getProperty("perfTpsMin"));
    }

    @Test
    void aClientWithoutAServerInReachKeepsNoServerNumbers() {
        RecordingPerformanceStats stats = new RecordingPerformanceStats();
        stats.add(60, 5.0, null, MB, MB, 0);

        Properties summary = stats.summary();
        assertTrue(summary.containsKey("perfFpsMean"));
        assertFalse(summary.containsKey("perfMsptMean"));
        assertFalse(summary.containsKey("perfTpsMinPerSecond"));
        assertTrue(new RecordingPerformanceStats().summary().isEmpty());
    }
}
