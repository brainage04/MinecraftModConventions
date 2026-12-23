package io.github.brainage04.minecraftmodconventions;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.channels.WritableByteChannel;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;

public final class VideoWriterStallProbe implements WritableByteChannel {
    public static final boolean ENABLED = Boolean.parseBoolean(System.getenv("AUDIO_CLOCK_VIDEO_STALL"));
    private static final int STALL_AFTER_WORLD_TICK = 30;
    private static final long FAILURE_BOUND_SECONDS = 20;
    private static final long POLL_MS = 10;
    private static final AtomicBoolean STALLED = new AtomicBoolean();
    private final WritableByteChannel target;
    private final GameCapture capture;

    public VideoWriterStallProbe(WritableByteChannel target, GameCapture capture) {
        this.target = target;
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
    public int write(ByteBuffer pixels) throws IOException {
        beforeWrite();
        return target.write(pixels);
    }

    @Override
    public boolean isOpen() {
        return target.isOpen();
    }

    @Override
    public void close() throws IOException {
        target.close();
    }
}
