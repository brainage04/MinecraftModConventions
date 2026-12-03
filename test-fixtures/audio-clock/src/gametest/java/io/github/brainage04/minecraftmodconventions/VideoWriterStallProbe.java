package io.github.brainage04.minecraftmodconventions;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;

public final class VideoWriterStallProbe extends FileOutputStream {
    public static final boolean ENABLED = Boolean.parseBoolean(System.getenv("AUDIO_CLOCK_VIDEO_STALL"));
    private static final int STALL_AFTER_WORLD_TICK = 30;
    private static final long FAILURE_BOUND_SECONDS = 20;
    private static final long POLL_MS = 10;
    private static final AtomicBoolean STALLED = new AtomicBoolean();
    private final GameCapture capture;

    public VideoWriterStallProbe(File file, GameCapture capture) throws FileNotFoundException {
        super(file);
        this.capture = capture;
    }

    private Object field(String name) throws IOException {
        try {
            Field field = GameCapture.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(capture);
        } catch (ReflectiveOperationException failure) {
            throw new IOException(failure);
        }
    }

    private void beforeWrite() throws IOException {
        var level = Minecraft.getInstance().level;
        if (level == null || level.getGameTime() < STALL_AFTER_WORLD_TICK || !STALLED.compareAndSet(false, true)) return;
        System.out.println("[VIDEO_STALL_BEGIN]");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(FAILURE_BOUND_SECONDS);
        while (true) {
            String failure = (String) field("failure");
            if (failure != null) {
                System.out.println("[VIDEO_STALL_RELEASE] " + failure);
                return;
            }
            if (System.nanoTime() - deadline >= 0) throw new IOException("Video guard did not report its timeout");
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException(interrupted);
            }
        }
    }

    @Override
    public void write(byte[] bytes) throws IOException {
        beforeWrite();
        super.write(bytes);
    }

    @Override
    public void write(byte[] bytes, int offset, int length) throws IOException {
        beforeWrite();
        super.write(bytes, offset, length);
    }

    @Override
    public void close() throws IOException {
        try {
            super.close();
        } finally {
            GameCapture.FrameRing spare = (GameCapture.FrameRing) field("spare");
            GameCapture.FrameRing frames = (GameCapture.FrameRing) field("frames");
            System.out.printf("[VIDEO_STREAM_CLOSED] accounted_frames=%d expected_frames=%d%n", spare.size() + frames.size(),
                    GameCapture.QUEUED_FRAMES + GameCapture.POOL_EXTRA_FRAMES);
        }
    }
}
