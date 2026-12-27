package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Tells a hanging take from a long one by the frames that ffmpeg counts. */
final class CaptureProgress {
    static final long LIMIT_SECONDS = 300L;

    private static final long LIMIT_NANOS = TimeUnit.SECONDS.toNanos(LIMIT_SECONDS);
    private static final long READ_NANOS = TimeUnit.SECONDS.toNanos(1);
    private static final int TAIL_BYTES = 2048;
    private static final String FRAME = "\nframe=";

    private String frame = "";
    private long changedNanos;
    private long readNanos;

    CaptureProgress(long now) {
        this.changedNanos = now;
        this.readNanos = now - READ_NANOS;
    }

    /** Whether the film has grown within the limit. {@code progress} is the file of ffmpeg's -progress option. */
    boolean advances(Path progress, long now) throws IOException {
        if (now - this.readNanos >= READ_NANOS) {
            this.readNanos = now;
            String latest = lastFrame(progress);
            if (!latest.equals(this.frame)) {
                this.frame = latest;
                this.changedNanos = now;
            }
        }
        return now - this.changedNanos < LIMIT_NANOS;
    }

    private static String lastFrame(Path progress) throws IOException {
        if (!Files.isRegularFile(progress)) {
            return "";
        }
        String tail;
        try (RandomAccessFile file = new RandomAccessFile(progress.toFile(), "r")) {
            byte[] bytes = new byte[(int) Math.min(TAIL_BYTES, file.length())];
            file.seek(file.length() - bytes.length);
            file.readFully(bytes);
            tail = new String(bytes, StandardCharsets.US_ASCII);
        }
        int start = tail.lastIndexOf(FRAME);
        int end = tail.indexOf('\n', start + 1);
        return start < 0 || end < 0 ? "" : tail.substring(start + FRAME.length(), end);
    }
}
