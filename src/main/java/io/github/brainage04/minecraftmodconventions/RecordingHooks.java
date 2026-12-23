package io.github.brainage04.minecraftmodconventions;

import java.util.Objects;

public final class RecordingHooks {
    public static final int NO_CAPTION = 0;

    public interface IRecordingSource {
        int consumeDrawnCaptionId();

        String caption();

        int pairedServerTick();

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

    static boolean installed() {
        return source != NONE;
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
