package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChatAboveIconsTest {
    @Test
    void theChatStandsAboveEveryRowOfIcons() {
        assertEquals(0, ChatAboveIcons.lift(20.0F, 0, 0), "one row of hearts ends below the chat");
        assertEquals(0, ChatAboveIcons.lift(0.0F, 0, 0), "no health has no row to stand above");
        assertEquals(10, ChatAboveIcons.lift(20.0F, 0, 1), "armor adds a row");
        assertEquals(10, ChatAboveIcons.lift(20.0F, 4, 0), "a golden apple's hearts add a row");
        assertEquals(20, ChatAboveIcons.lift(20.0F, 4, 20), "both");
        assertEquals(24, ChatAboveIcons.lift(80.0F, 0, 0), "four rows stand closer together");
    }
}
