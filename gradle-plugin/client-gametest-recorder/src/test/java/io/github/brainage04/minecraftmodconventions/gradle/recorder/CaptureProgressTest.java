package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaptureProgressTest {
    private static final long LIMIT = TimeUnit.SECONDS.toNanos(CaptureProgress.LIMIT_SECONDS);
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

    /** ffmpeg goes on writing while the game hangs, always with the same frame. */
    @Test
    void aFilmWithoutNewFramesReachesTheLimitAndALongOneDoesNot(@TempDir Path folder) throws IOException {
        Path progress = folder.resolve("progress.txt");
        CaptureProgress capture = new CaptureProgress(0);
        long now = 0;
        for (int frame = 1; frame <= 4; frame++) {
            now += LIMIT - SECOND;
            report(progress, frame);
            assertTrue(capture.advances(progress, now), "frame " + frame);
        }
        long still = now;
        for (now += SECOND; now < still + LIMIT; now += SECOND) {
            report(progress, 4);
            assertTrue(capture.advances(progress, now));
        }
        report(progress, 4);
        assertFalse(capture.advances(progress, now));
    }

    @Test
    void aGameThatNeverDrawsReachesTheLimit(@TempDir Path folder) throws IOException {
        CaptureProgress capture = new CaptureProgress(0);
        assertTrue(capture.advances(folder.resolve("missing.txt"), LIMIT - 1));
        assertFalse(capture.advances(folder.resolve("missing.txt"), LIMIT));
    }

    private static void report(Path progress, int frame) throws IOException {
        Files.writeString(progress, "\nframe=" + frame + "\nfps=60.00\nprogress=continue\n",
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}
