package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClientGameTestAdvancementsTest {
    @Test
    void aLongerTextStaysLonger() {
        assertEquals(14, ClientGameTestAdvancements.readingTicks("Ice Skates"));
        assertEquals(32, ClientGameTestAdvancements.readingTicks("On Thin Ice  Skate over a lake\nand come back dry "));
    }
}
