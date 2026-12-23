package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ClientGameTestSpeedTest {
    @Test
    void onlyAPlainClientGameTestChangesSpeed() {
        assertTrue(ClientGameTestSpeed.changesSpeed(true, false, false, 100));
        assertFalse(ClientGameTestSpeed.changesSpeed(true, false, false, 20), "normal speed");
        assertFalse(ClientGameTestSpeed.changesSpeed(true, true, false, 100), "a film");
        assertFalse(ClientGameTestSpeed.changesSpeed(true, false, true, 100), "against the vanilla server");
        assertFalse(ClientGameTestSpeed.changesSpeed(false, false, false, 100), "outside a client GameTest");
    }

    @Test
    void theClockLosesNoTimeToShortFramesOrAChangeOfSpeed() {
        ClientGameTestSpeed.Clock clock = new ClientGameTestSpeed.Clock();
        long start = clock.advance(1_000, 20);
        for (long now = 1_001; now <= 1_100; now++) {
            clock.advance(now, 30);
        }
        assertEquals(150, clock.advance(1_100, 30) - start);
        assertEquals(250, clock.advance(1_200, 20) - start);
    }

    @Test
    void aHoldKeepsItsNumberOfTicks() {
        assertEquals(20, ClientGameTestWaits.holdTicks(1000));
        assertEquals(21, ClientGameTestWaits.holdTicks(1001));
        assertEquals(0, ClientGameTestWaits.holdTicks(0));
    }
}
