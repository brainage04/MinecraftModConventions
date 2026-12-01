package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The overlay's own event handling, without a client: a press is kept whether or not a screen had
 * the keyboard, and each press and release is drawn by a frame.
 */
class InputOverlayTest {
    private static final InputConstants.Key W = InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_W);

    @BeforeEach
    void enableTheOverlay() {
        // The overlay draws only in a recording, and a unit test has none.
        InputOverlay.setEnabled(true);
    }

    @AfterEach
    void clearTheOverlay() {
        InputOverlay.clear();
    }

    @Test
    void aPressAndReleaseInOnePhaseIsDrawnLitThenDark() {
        // A viewer must see a key go up before it goes down again: the cap is lit while the key is
        // down, and the fade after the release is the cap's own, not a held-on lit state.
        InputOverlay.onKey(W, InputConstants.PRESS);
        InputOverlay.onKey(W, InputConstants.RELEASE);

        assertTrue(draw().lit());
        assertFalse(draw().lit());
        assertFalse(draw().lit());
    }

    @Test
    void aHeldKeyStaysLitForAsLongAsItIsDown() {
        InputOverlay.onKey(W, InputConstants.PRESS);
        InputOverlay.onKey(W, InputConstants.REPEAT);

        for (int frame = 0; frame < 10; frame++) {
            assertTrue(draw().lit());
        }
    }

    @Test
    void aKeyReleasedWhileTheOverlayIsHiddenIsDarkOnceShown() {
        InputOverlay.onKey(W, InputConstants.PRESS);
        InputOverlay.setEnabled(false);
        InputOverlay.onKey(W, InputConstants.RELEASE);
        InputOverlay.setEnabled(true);

        assertTrue(draw().lit());
        assertFalse(draw().lit());
        assertFalse(draw().lit());
    }

    /** What the next frame draws for W, from a dark cap. */
    private static InputOverlayState.Frame draw() {
        InputOverlayState.Frame drawn = new InputOverlayState.Frame();
        InputOverlay.STATE.frame(W.getName(), true, drawn);
        return drawn;
    }

    @Test
    void aCapDrawnLitInAFrameCountsThatFrameAndADarkCapDoesNot() {
        int[] counts = new int[3];

        InputOverlay.countLitFrames(counts, new float[] {0.0F, 0.4F, 1.0F}, 3);
        InputOverlay.countLitFrames(counts, new float[] {0.0F, 0.0F, 0.2F}, 3);

        assertEquals(0, counts[0]);
        assertEquals(1, counts[1]);
        assertEquals(2, counts[2]);
    }

    @Test
    void aCapsLitFramesAreLookedUpByItsId() {
        java.util.List<InputOverlay.Cap> caps = InputOverlay.caps(text -> 6);
        int[] counts = new int[caps.size()];
        int attack = InputOverlay.capIndex(caps, "attack");
        counts[attack] = 3;

        assertEquals(3, InputOverlay.litFramesOf(caps, counts, "attack"));
        assertEquals(0, InputOverlay.litFramesOf(caps, counts, "use"));
        assertEquals(0, InputOverlay.litFramesOf(caps, counts, "no such cap"));
    }
}
