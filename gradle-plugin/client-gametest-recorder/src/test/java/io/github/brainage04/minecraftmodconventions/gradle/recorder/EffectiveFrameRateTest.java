package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EffectiveFrameRateTest {
    @Test
    void parseProgressFramesReadsTheFinalFrameCounter() {
        String progress = String.join("\n",
                "frame=12",
                "fps=0.0",
                "progress=continue",
                "frame=147",
                "progress=end",
                "");
        assertEquals(147L, EffectiveFrameRate.parseProgressFrames(progress));
        assertThrows(IllegalArgumentException.class, () -> EffectiveFrameRate.parseProgressFrames(""));
        assertThrows(IllegalArgumentException.class, () -> EffectiveFrameRate.parseProgressFrames("progress=end\n"));
    }

    @Test
    void softwareCrawlFailsUniqueFpsGateWhileSmoothShowcasePasses() {
        EffectiveFrameRate.Measurement crawl = EffectiveFrameRate.compute(300, 48, 10.0);
        assertEquals(4.8, crawl.effectiveUniqueFps());
        assertEquals(30.0, crawl.nominalFps());
        assertEquals(0.16, crawl.uniqueFrameRatio());

        String crawlFailure = EffectiveFrameRate.uniqueFpsFailure(
                crawl, EffectiveFrameRate.DEFAULT_SHOWCASE_MIN_UNIQUE_FPS);
        assertNotNull(crawlFailure);
        assertTrue(crawlFailure.contains("4.80"), crawlFailure);
        assertTrue(crawlFailure.contains("48/300"), crawlFailure);

        EffectiveFrameRate.Measurement smooth = EffectiveFrameRate.compute(300, 285, 10.0);
        assertEquals(28.5, smooth.effectiveUniqueFps());
        assertNull(EffectiveFrameRate.uniqueFpsFailure(
                smooth, EffectiveFrameRate.DEFAULT_SHOWCASE_MIN_UNIQUE_FPS));
    }

    @Test
    void parseMinUniqueFpsAcceptsOffValuesAndRejectsGarbage() {
        assertNull(EffectiveFrameRate.parseMinUniqueFps(null));
        assertNull(EffectiveFrameRate.parseMinUniqueFps(""));
        assertNull(EffectiveFrameRate.parseMinUniqueFps("false"));
        assertNull(EffectiveFrameRate.parseMinUniqueFps("off"));
        assertNull(EffectiveFrameRate.parseMinUniqueFps("0"));
        assertEquals(12.0, EffectiveFrameRate.parseMinUniqueFps("12.0"));
        assertThrows(GradleException.class, () -> EffectiveFrameRate.parseMinUniqueFps("-5"));
        assertThrows(GradleException.class, () -> EffectiveFrameRate.parseMinUniqueFps("fast"));
    }

    @Test
    void mpdecimateDistinguishesTrue30FpsFromDuplicated5FpsCrawl(@TempDir Path dir)
            throws IOException, InterruptedException {
        Path smoothVideo = dir.resolve("smooth.mp4");
        Path crawlVideo = dir.resolve("crawl.mp4");

        run(List.of(
                "ffmpeg", "-v", "error", "-y",
                "-f", "lavfi", "-i", "testsrc2=s=160x90:r=30:d=2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-crf", "18",
                smoothVideo.toString()
        ));
        // 5 unique frames/sec duplicated into a 30fps container, mimicking a software-crawl take.
        run(List.of(
                "ffmpeg", "-v", "error", "-y",
                "-f", "lavfi", "-i", "testsrc2=s=160x90:r=5:d=2",
                "-vf", "fps=30",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-crf", "18",
                crawlVideo.toString()
        ));

        EffectiveFrameRate.Measurement smooth = measure(smoothVideo);
        EffectiveFrameRate.Measurement crawl = measure(crawlVideo);

        assertTrue(smooth.effectiveUniqueFps() >= 25.0,
                "Expected smooth 30fps video >= 25 unique fps, got " + smooth);
        assertTrue(crawl.effectiveUniqueFps() <= 6.5,
                "Expected 5fps-in-30fps crawl video <= 6.5 unique fps, got " + crawl);
        assertNull(EffectiveFrameRate.uniqueFpsFailure(
                smooth, EffectiveFrameRate.DEFAULT_SHOWCASE_MIN_UNIQUE_FPS));
        assertNotNull(EffectiveFrameRate.uniqueFpsFailure(
                crawl, EffectiveFrameRate.DEFAULT_SHOWCASE_MIN_UNIQUE_FPS));
    }

    private static EffectiveFrameRate.Measurement measure(Path video) throws IOException, InterruptedException {
        long total = Long.parseLong(run(EffectiveFrameRate.frameCountCommand(video.toString())).strip());
        double duration = Double.parseDouble(run(EffectiveFrameRate.durationCommand(video.toString())).strip());
        long unique = EffectiveFrameRate.parseProgressFrames(
                run(EffectiveFrameRate.mpdecimateCommand(video.toString())));
        return EffectiveFrameRate.compute(total, unique, duration);
    }

    private static String run(List<String> command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int status = process.waitFor();
        assertEquals(0, status, "Command failed: " + command + "\n" + output);
        return output;
    }
}
