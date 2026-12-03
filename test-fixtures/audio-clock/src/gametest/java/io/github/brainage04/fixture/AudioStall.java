package io.github.brainage04.fixture;

public final class AudioStall {
    private static final long STALL_MS = 800L;
    public static volatile boolean requested;

    private AudioStall() {}

    public static void beforeRender() {
        if (requested) {
            requested = false;
            System.out.println("AUDIO_CLOCK_STALL_BEGIN " + System.currentTimeMillis());
            try {
                Thread.sleep(STALL_MS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
            System.out.println("AUDIO_CLOCK_STALL_END " + System.currentTimeMillis());
        }
    }
}
