package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;

/**
 * What a recording leaves out of the picture. The mixins that do it are applied only in a film, a
 * film rehearsal, or a run started with {@code -D}{@value #PROPERTY}{@code =true} (a tool that
 * renders its own pictures), by {@link RecordingViewMixinPlugin}. A player's client loads none of
 * them, so it keeps its fog and every chunk section and pays nothing per block.
 *
 * <p>{@link RecordingFog} removes the atmospheric fog. {@link #clipBelow} removes the blocks below
 * a height, so a structure on the nether roof is shot without the nether under it, the way a
 * cubic-chunks world ends at its lowest loaded cube.
 *
 * <p>The class refers to no loader API, so it ships with the NeoForge recording runtime.
 */
public final class RecordingView {
    /** The system property that applies the recording view to a run that is not a film. */
    public static final String PROPERTY = "minecraftmodconventions.recordingView";

    /** The clip height of a view with no clip: no block is below it. */
    public static final int NO_CLIP = Integer.MIN_VALUE;

    private static boolean active =
            GameTestRecorderEnvironment.isFilm() || Boolean.getBoolean(PROPERTY);

    /** What a scenario last asked for, from any thread. */
    private static volatile int requestedClipBelowY = NO_CLIP;

    /**
     * What the section compiler reads. Only {@link #tick} changes it, between two frames, so a
     * frame's section extraction and its compiles see one value and a compile never gets the
     * {@code null} region of a section that the clip changed under it.
     */
    private static volatile int clipBelowY = NO_CLIP;

    private RecordingView() {}

    /** Whether this run shows the recording view, which is what decides if the mixins apply. */
    public static boolean active() {
        return active;
    }

    /** For a test that needs the other state of {@link #active()}. */
    static void activate(final boolean shown) {
        active = shown;
    }

    /**
     * Draws no block, fluid or block entity below {@code y} (a block height, so {@code y} itself is
     * drawn), builds no mesh for a chunk section wholly below it, and rebuilds the sections already
     * drawn on the next client tick. Does nothing in a run that is not {@link #active()}. Call it
     * from a scenario's setup. The clip ends with {@link #clearClip}, when the recording stops and
     * when the client leaves its world. Entities and block entities that draw from anywhere (a
     * beacon, a structure block) are not clipped.
     */
    public static void clipBelow(final int y) {
        if (y == NO_CLIP) {
            throw new IllegalArgumentException("Clip height " + y + " is the height of no clip");
        }
        requestedClipBelowY = y;
    }

    /** Ends the clip of {@link #clipBelow}. */
    public static void clearClip() {
        requestedClipBelowY = NO_CLIP;
    }

    /** Whether the block at height {@code y} is left out of this client's picture. */
    public static boolean clips(final int y) {
        return y < clipBelowY;
    }

    /**
     * Whether every block of the chunk section {@code sectionY} is left out of this client's
     * picture, so the section needs no mesh: it is neither copied nor compiled.
     */
    public static boolean clipsSection(final int sectionY) {
        return clips(SectionPos.sectionToBlockCoord(sectionY, SectionPos.SECTION_MAX_INDEX));
    }

    /** Makes the requested clip the one the compiler reads; whether it changed. */
    static boolean publish() {
        final int requested = requestedClipBelowY;
        if (requested == clipBelowY) {
            return false;
        }
        clipBelowY = requested;
        return true;
    }

    /**
     * Called once per client tick: publishes the requested clip and rebuilds the chunk sections
     * that were built under the old one.
     */
    public static void tick(final Minecraft client) {
        if (active && publish()) {
            client.levelExtractor.allChanged();
        }
    }
}
