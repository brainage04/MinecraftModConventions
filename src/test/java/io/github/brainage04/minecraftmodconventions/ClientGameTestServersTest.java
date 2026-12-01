package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClientGameTestServersTest {
    @Test
    void aFilmThatFailsKeepsItsOwnFailureAndTheStopFailureIsSuppressed() {
        IllegalStateException film = new IllegalStateException("the scenario failed");
        IllegalStateException stop = new IllegalStateException("R2 FAIL: the film ended before its end marker");

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> ClientGameTestServers.runThenStop(() -> { throw film; }, () -> { throw stop; }));

        assertSame(film, thrown);
        assertArrayEquals(new Throwable[] {stop}, thrown.getSuppressed());
    }

    @Test
    void aFilmThatPassesStillFailsOnItsStopFailure() {
        IllegalStateException stop = new IllegalStateException("R1 FAIL");

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> ClientGameTestServers.runThenStop(() -> { }, () -> { throw stop; }));

        assertSame(stop, thrown);
    }
}
