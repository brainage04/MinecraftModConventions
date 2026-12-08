package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RecordingViewTest {
    private static final int ROOF_TOP_Y = 128;

    @AfterEach
    void reset() {
        RecordingView.clearClip();
        RecordingView.setForced(false);
    }

    @Test
    void aPlainClientDrawsEveryHeightWhateverTheClip() {
        RecordingView.clipBelow(ROOF_TOP_Y);

        assertFalse(RecordingView.clips(0));
        assertFalse(RecordingView.clips(ROOF_TOP_Y - 1));
    }

    @Test
    void aRecordingDrawsNothingBelowTheClipAndEverythingFromIt() {
        RecordingView.setForced(true);
        RecordingView.clipBelow(ROOF_TOP_Y);

        assertTrue(RecordingView.clips(ROOF_TOP_Y - 1));
        assertTrue(RecordingView.clips(Integer.MIN_VALUE + 1));
        assertFalse(RecordingView.clips(ROOF_TOP_Y));
        assertFalse(RecordingView.clips(ROOF_TOP_Y + 1));
    }

    @Test
    void aRecordingWithNoClipDrawsEveryHeight() {
        RecordingView.setForced(true);

        assertFalse(RecordingView.clips(Integer.MIN_VALUE + 1));
        RecordingView.clipBelow(ROOF_TOP_Y);
        RecordingView.clearClip();
        assertFalse(RecordingView.clips(0));
    }

    @Test
    void theHeightOfNoClipIsRefused() {
        assertThrows(
                IllegalArgumentException.class, () -> RecordingView.clipBelow(RecordingView.NO_CLIP));
    }
}
