package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientGameTestCommandsTest {
    private static final double DELTA = 1.0e-9D;

    /** A chat line fades out 200 client ticks after its message arrived (ChatComponent.AlphaCalculator.timeBased). */
    private static final int CHAT_LINE_LIFETIME_TICKS = 200;

    @Test
    void aThreeLineChatMessageIsThreeVisibleLines() {
        int[] addedTimes = {100, 100, 100};

        assertEquals(3, ClientGameTestCommands.visibleChatLines(addedTimes, 10, 105, false));
    }

    @Test
    void aChatLineStopsCountingOnceItsMessageIsTwoHundredTicksOldUnlessTheChatIsOpen() {
        int[] addedTimes = {300, 100};
        int tick = 100 + CHAT_LINE_LIFETIME_TICKS;

        assertEquals(2, ClientGameTestCommands.visibleChatLines(addedTimes, 10, tick - 1, false));
        assertEquals(1, ClientGameTestCommands.visibleChatLines(addedTimes, 10, tick, false));
        assertEquals(2, ClientGameTestCommands.visibleChatLines(addedTimes, 10, tick, true));
    }

    @Test
    void theChatPanelDrawsOnlyItsLinesPerPageNewestFirst() {
        int[] addedTimes = {50, 50, 50, 50, 50, 50};

        assertEquals(4, ClientGameTestCommands.visibleChatLines(addedTimes, 4, 60, false));
        assertEquals(0, ClientGameTestCommands.visibleChatLines(new int[0], 4, 60, false));
    }

    @Test
    void theNewestVisibleChatLineSetsTheAgeOfTheChat() {
        int[] addedTimes = {95, 95, 40};

        ClientGameTestCommands.VisibleChat chat = ClientGameTestCommands.visibleChat(addedTimes, 10, 100, false);

        assertEquals(3, chat.lines());
        assertEquals(5, chat.newestAgeTicks());
    }

    @Test
    void aLineThatHasFadedDoesNotSetTheAgeAndAnEmptyChatHasNoText() {
        int[] addedTimes = {250, 100};

        assertEquals(50, ClientGameTestCommands.visibleChat(addedTimes, 10, 300, false).newestAgeTicks());
        assertEquals(1, ClientGameTestCommands.visibleChat(addedTimes, 10, 300, false).lines());
        assertEquals(StepPacing.NO_TEXT, ClientGameTestCommands.visibleChat(addedTimes, 10, 460, false).newestAgeTicks());
        assertEquals(0, ClientGameTestCommands.visibleChat(addedTimes, 10, 460, false).lines());
        assertEquals(StepPacing.NO_TEXT, ClientGameTestCommands.visibleChat(new int[0], 10, 100, false).newestAgeTicks());
        assertEquals(0, ClientGameTestCommands.visibleChat(new int[0], 10, 100, false).lines());
    }

    @Test
    void anOpenChatCountsAnOldLineAndItsAge() {
        ClientGameTestCommands.VisibleChat chat =
                ClientGameTestCommands.visibleChat(new int[] {10}, 10, 500, true);

        assertEquals(1, chat.lines());
        assertEquals(490, chat.newestAgeTicks());
    }

    @Test
    void aStepCountsOnlyChatAtOrAfterItsCaptionBoundary() {
        ClientGameTestCommands.VisibleChat chat =
                ClientGameTestCommands.visibleChat(new int[] {105, 100, 99}, 10, 110, false, 100);

        assertEquals(2, chat.lines());
        assertEquals(5, chat.newestAgeTicks());
    }

    @Test
    void anOpenChatStillExcludesLinesFromBeforeTheStep() {
        ClientGameTestCommands.VisibleChat chat =
                ClientGameTestCommands.visibleChat(new int[] {105, 100, 99}, 10, 500, true, 100);

        assertEquals(2, chat.lines());
        assertEquals(395, chat.newestAgeTicks());
    }

    @Test
    void aStepWithOnlyEarlierChatUsesOnlyItsCaptionForPacing() {
        ClientGameTestCommands.VisibleChat chat =
                ClientGameTestCommands.visibleChat(new int[] {99}, 10, 110, true, 100);

        assertEquals(0, chat.lines());
        assertEquals(StepPacing.NO_TEXT, chat.newestAgeTicks());
        assertEquals(20, ClientGameTestStages.stepHoldTicks(
                2, 10, chat.lines(), chat.newestAgeTicks(), 0));
    }

    @Test
    void aCommandIsSentWithoutItsSlash() {
        assertEquals("home", ClientGameTestCommands.commandWithoutSlash("home"));
        assertEquals("home", ClientGameTestCommands.commandWithoutSlash("/home"));
        assertEquals("homeof Steve", ClientGameTestCommands.commandWithoutSlash("  /homeof Steve  "));
    }

    @Test
    void anEmptyCommandIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> ClientGameTestCommands.commandWithoutSlash(""));
        assertThrows(IllegalArgumentException.class, () -> ClientGameTestCommands.commandWithoutSlash("   "));
        assertThrows(IllegalArgumentException.class, () -> ClientGameTestCommands.commandWithoutSlash("/"));
        assertThrows(NullPointerException.class, () -> ClientGameTestCommands.commandWithoutSlash(null));
    }

    @Test
    void theCommandTreeCheckUsesTheRootNameOfAnArgumentedCommand() {
        assertEquals("homeof", ClientGameTestCommands.commandName("homeof"));
        assertEquals("homeof", ClientGameTestCommands.commandName("/homeof Steve"));
        assertEquals("tpaccept", ClientGameTestCommands.commandName("tpaccept Player"));
    }

    @Test
    void aChatWaitNeedsEveryTextButNotOnOneLine() {
        List<String> messages = List.of("SimpleHomes: Home set", "Read-only home of Steve");

        assertTrue(ClientGameTestCommands.containsAll(messages, List.of("Home set")));
        assertTrue(ClientGameTestCommands.containsAll(messages, List.of("SimpleHomes", "Steve")));
        assertFalse(ClientGameTestCommands.containsAll(messages, List.of("Home deleted")));
        assertTrue(ClientGameTestCommands.containsAll(messages, List.of()));
    }

    @Test
    void aGuiPointIsScaledToTheWindow() {
        // 1920x1080 at GUI scale 3 is a 640x360 GUI, so each GUI pixel is 3 window pixels and the
        // point is the centre of the GUI pixel.
        double[] point = ClientGameTestCommands.screenPoint(10, 20, 640, 360, 1920, 1080);

        assertEquals(31.5D, point[0], DELTA);
        assertEquals(61.5D, point[1], DELTA);
    }

    @Test
    void theWindowPointScalesWithADifferentGuiSize() {
        double[] point = ClientGameTestCommands.screenPoint(0, 0, 427, 240, 854, 480);

        assertEquals(1.0D, point[0], DELTA);
        assertEquals(1.0D, point[1], DELTA);
    }

    @Test
    void anEmptyGuiIsRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> ClientGameTestCommands.screenPoint(1, 1, 0, 360, 1920, 1080));
        assertThrows(
                IllegalArgumentException.class,
                () -> ClientGameTestCommands.screenPoint(1, 1, 640, 0, 1920, 1080));
    }

    @Test
    void aChatTimeoutIsPositive() {
        assertThrows(
                IllegalArgumentException.class,
                () -> ClientGameTestCommands.awaitChat(new RecordingTestContext(), 0, "Home set"));
    }
}
