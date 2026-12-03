package io.github.brainage04.minecraftmodconventions;

import java.util.Objects;

/**
 * What the recording runtime reads from the client side that only some loaders provide: the caption
 * the HUD drew, the server tick the client's tick paired with, and the end of a world. Fabric
 * installs its HUD and film checks here. A loader that has neither, such as NeoForge, keeps the
 * defaults: no caption, no paired server tick, nothing to do when the world is cleared. The class
 * refers to no loader API, so it ships with the NeoForge recording runtime.
 */
public final class RecordingHooks {
    /** The id of a frame in which no caption was drawn; every caption has an id of 1 or more. */
    public static final int NO_CAPTION = 0;

    /** The client side a loader supplies. */
    public interface IRecordingSource {
        /** The id of the caption this frame drew, or {@link #NO_CAPTION}, and forgets it. */
        int consumeDrawnCaptionId();

        /** The caption on screen, or empty. */
        String caption();

        /**
         * The server tick the client's latest tick started on, or {@link
         * RecordingEventLog#NO_SERVER_TICK}.
         */
        int pairedServerTick();

        /** The client left its world. */
        void worldCleared();
    }

    private static final IRecordingSource NONE =
            new IRecordingSource() {
                @Override
                public int consumeDrawnCaptionId() {
                    return NO_CAPTION;
                }

                @Override
                public String caption() {
                    return "";
                }

                @Override
                public int pairedServerTick() {
                    return RecordingEventLog.NO_SERVER_TICK;
                }

                @Override
                public void worldCleared() {}
            };

    private static volatile IRecordingSource source = NONE;

    private RecordingHooks() {}

    public static void install(final IRecordingSource installed) {
        source = Objects.requireNonNull(installed, "installed");
    }

    static int consumeDrawnCaptionId() {
        return source.consumeDrawnCaptionId();
    }

    static String caption() {
        return source.caption();
    }

    static int pairedServerTick() {
        return source.pairedServerTick();
    }

    public static void worldCleared() {
        source.worldCleared();
    }
}
