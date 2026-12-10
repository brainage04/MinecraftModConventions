package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RecordingViewTest {
    private static final int ROOF_TOP_Y = 128;
    private static final int ROOF_SECTION = 8;
    private static final int SECTION_HEIGHT = 16;

    @AfterEach
    void reset() {
        RecordingView.clearClip();
        RecordingView.publish();
    }

    private static void clip(final int y) {
        RecordingView.clipBelow(y);
        RecordingView.publish();
    }

    @Test
    void aClipDrawsNothingBelowItAndEverythingFromIt() {
        clip(ROOF_TOP_Y);

        assertTrue(RecordingView.clips(ROOF_TOP_Y - 1));
        assertTrue(RecordingView.clips(Integer.MIN_VALUE + 1));
        assertFalse(RecordingView.clips(ROOF_TOP_Y));
        assertFalse(RecordingView.clips(ROOF_TOP_Y + 1));
    }

    @Test
    void noClipDrawsEveryHeight() {
        assertFalse(RecordingView.clips(Integer.MIN_VALUE + 1));
        clip(ROOF_TOP_Y);
        RecordingView.clearClip();
        RecordingView.publish();
        assertFalse(RecordingView.clips(0));
    }

    @Test
    void aSectionIsSkippedOnlyWhenItsLastBlockIsBelowTheClip() {
        clip(ROOF_TOP_Y);
        assertTrue(RecordingView.clipsSection(ROOF_SECTION - 1), "its last block is y 127");
        assertFalse(RecordingView.clipsSection(ROOF_SECTION));

        clip(ROOF_TOP_Y + SECTION_HEIGHT - 1);
        assertFalse(RecordingView.clipsSection(ROOF_SECTION), "its last block, y 143, is drawn");
        clip(ROOF_TOP_Y + SECTION_HEIGHT);
        assertTrue(RecordingView.clipsSection(ROOF_SECTION), "every block of it is below 144");
    }

    @Test
    void sectionsBelowZeroAreClippedByTheirOwnHeights() {
        clip(0);
        assertTrue(RecordingView.clipsSection(-1));
        assertFalse(RecordingView.clipsSection(0));
    }

    @Test
    void aRequestedClipReachesTheCompilerOnlyWhenPublished() {
        RecordingView.clipBelow(ROOF_TOP_Y);
        assertFalse(RecordingView.clips(0), "a scenario's call changes nothing mid-frame");

        assertTrue(RecordingView.publish());
        assertTrue(RecordingView.clips(0));
        assertFalse(RecordingView.publish(), "an unchanged clip rebuilds nothing");
    }

    @Test
    void theHeightOfNoClipIsRefused() {
        assertThrows(
                IllegalArgumentException.class, () -> RecordingView.clipBelow(RecordingView.NO_CLIP));
    }

    @Test
    void theMixinsApplyOnlyToARecordingRun() {
        final RecordingViewMixinPlugin plugin = new RecordingViewMixinPlugin();
        final boolean before = RecordingView.active();
        try {
            RecordingView.activate(false);
            assertFalse(plugin.shouldApplyMixin("target", "mixin"));
            RecordingView.activate(true);
            assertTrue(plugin.shouldApplyMixin("target", "mixin"));
        } finally {
            RecordingView.activate(before);
        }
    }
}
