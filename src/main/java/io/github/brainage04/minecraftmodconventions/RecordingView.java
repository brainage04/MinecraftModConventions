package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;

public final class RecordingView {
    public static final String PROPERTY = "minecraftmodconventions.recordingView";

    public static final int NO_CLIP = Integer.MIN_VALUE;

    private static boolean active =
            GameTestRecorderEnvironment.isFilm() || Boolean.getBoolean(PROPERTY);

    private static volatile int requestedClipBelowY = NO_CLIP;

    private static volatile int clipBelowY = NO_CLIP;

    private RecordingView() {}

    public static boolean active() {
        return active;
    }

    static void activate(final boolean shown) {
        active = shown;
    }

    public static void clipBelow(final int y) {
        if (y == NO_CLIP) {
            throw new IllegalArgumentException("Clip height " + y + " is the height of no clip");
        }
        requestedClipBelowY = y;
    }

    public static void clearClip() {
        requestedClipBelowY = NO_CLIP;
    }

    public static boolean clips(final int y) {
        return y < clipBelowY;
    }

    public static boolean clipsSection(final int sectionY) {
        return clips(SectionPos.sectionToBlockCoord(sectionY, SectionPos.SECTION_MAX_INDEX));
    }

    static boolean publish() {
        final int requested = requestedClipBelowY;
        if (requested == clipBelowY) {
            return false;
        }
        clipBelowY = requested;
        return true;
    }

    public static void tick(final Minecraft client) {
        if (active && publish()) {
            client.levelExtractor.allChanged();
        }
    }
}
