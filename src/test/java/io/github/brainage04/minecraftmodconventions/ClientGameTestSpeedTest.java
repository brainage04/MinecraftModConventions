package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ClientGameTestSpeedTest {
    @ParameterizedTest
    @CsvSource({
        "true, false, false, 100, true",
        "true, false, false, 20, false",
        "true, true, false, 100, false",
        "true, false, true, 100, false",
        "false, false, false, 100, false"
    })
    void onlyAPlainClientGameTestChangesSpeed(
            boolean clientGameTest, boolean film, boolean vanillaServer, int ticksPerSecond, boolean expected) {
        assertEquals(
                expected,
                ClientGameTestSpeed.changesSpeed(clientGameTest, film, vanillaServer, ticksPerSecond));
    }

    @Test
    void aHoldKeepsItsNumberOfTicks() {
        assertEquals(20, ClientGameTestWaits.holdTicks(1000));
        assertEquals(21, ClientGameTestWaits.holdTicks(1001));
        assertEquals(0, ClientGameTestWaits.holdTicks(0));
    }
}
