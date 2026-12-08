package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;

/**
 * What a recording leaves out of the picture. It applies to a film, a film rehearsal and a client
 * that {@linkplain #setForced forces} it, and to no other client: a player's client keeps its fog
 * and every chunk section.
 *
 * <p>{@link RecordingFog} removes the atmospheric fog. {@link #clipBelow} removes the blocks below
 * a height, so a structure on the nether roof is shot without the nether under it, the way a
 * cubic-chunks world ends at its lowest loaded cube.
 *
 * <p>The class refers to no loader API, so it ships with the NeoForge recording runtime.
 */
public final class RecordingView {
    /** The clip height of a view with no clip: no block is below it. */
    public static final int NO_CLIP = Integer.MIN_VALUE;

    private static final int SECTION_LAST_BLOCK = 15;

    private static final boolean FILM = GameTestRecorderEnvironment.isFilm();

    private static volatile boolean forced;
    private static volatile int clipBelowY = NO_CLIP;
    private static volatile boolean redrawPending;

    private RecordingView() {}

    /**
     * Applies the recording view to this client whether or not a recording runs. For a tool that
     * renders its own pictures. Call {@link #clearClip} first when a clip should not outlive it.
     */
    public static void setForced(final boolean forcedView) {
        forced = forcedView;
        redraw();
    }

    /** Whether this client shows the recording view. */
    public static boolean active() {
        return forced || FILM;
    }

    /**
     * Draws no block, fluid or block entity below {@code y} (a block height, so {@code y} itself is
     * drawn) while {@link #active()}, builds no mesh for a chunk section wholly below it, and rebuilds every chunk section that was already drawn on the next client tick. Call
     * it from a scenario's setup, and {@link #clearClip} when the scenario ends. Entities are not
     * clipped.
     */
    public static void clipBelow(final int y) {
        if (y == NO_CLIP) {
            throw new IllegalArgumentException("Clip height " + y + " is the height of no clip");
        }
        setClip(y);
    }

    /** Ends the clip of {@link #clipBelow}. */
    public static void clearClip() {
        setClip(NO_CLIP);
    }

    /** Whether the block at height {@code y} is left out of this client's picture. */
    public static boolean clips(final int y) {
        return y < clipBelowY && active();
    }

    /**
     * Whether every block of the chunk section {@code sectionY} is left out of this client's
     * picture, so the section needs no mesh: it is neither copied nor compiled.
     */
    public static boolean clipsSection(final int sectionY) {
        return clips(SectionPos.sectionToBlockCoord(sectionY, SECTION_LAST_BLOCK));
    }

    private static void setClip(final int y) {
        if (clipBelowY != y) {
            clipBelowY = y;
            redraw();
        }
    }

    private static void redraw() {
        redrawPending = true;
    }

    /**
     * Rebuilds the chunk sections once after a change of the view. Called from the client tick, so
     * a scenario's thread, which may not touch the client, only sets the clip.
     */
    public static void tick(final Minecraft client) {
        if (redrawPending) {
            redrawPending = false;
            client.levelExtractor.allChanged();
        }
    }
}
