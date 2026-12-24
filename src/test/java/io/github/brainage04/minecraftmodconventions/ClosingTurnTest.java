package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClosingTurnTest {
    private static final String STAGE = "scene";

    @BeforeEach
    void open() {
        RuntimeChecks.reset();
        RuntimeChecks.beginFilm();
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
    }

    @AfterEach
    void close() {
        RuntimeChecks.reset();
    }

    @Test
    void aTurnBeforeTheLastInputPassesAndOneAfterItFails() {
        ClosingTurn.turned(40.0D);
        ClosingTurn.input();
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        ClosingTurn.input();
        ClosingTurn.turned(60.0D);
        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
        assertTrue(failure.getMessage().startsWith("R22 FAIL the camera turns by 60.0 degrees"), failure.getMessage());
    }

    @Test
    void theDegreesReadTheSameInEveryLocale() {
        Locale locale = Locale.getDefault(Locale.Category.FORMAT);
        Locale.setDefault(Locale.Category.FORMAT, Locale.GERMANY);
        try {
            ClosingTurn.turned(60.0D);
            assertTrue(ClosingTurn.fault().contains("60.0 degrees"), ClosingTurn.fault());
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, locale);
        }
    }

    @Test
    void anExceptionNeedsANameAndAReason() {
        ClientGameTestContext game = (ClientGameTestContext) Proxy.newProxyInstance(
                ClientGameTestContext.class.getClassLoader(),
                new Class<?>[] {ClientGameTestContext.class},
                (_, method, _) -> {
                    throw new AssertionError("Reached the game: " + method.getName());
                });
        assertThrows(IllegalArgumentException.class, () -> ClientGameTestStages.allowClosingTurn(game, " ", "reason"));
        assertThrows(IllegalArgumentException.class, () -> ClientGameTestStages.allowClosingTurn(game, "name", " "));
    }

    @Test
    void anAllowedTurnCountsForItsOwnStageOnly() {
        RuntimeChecks.allowClosingTurn("back of the armor", "only a turn shows the back of the armor");
        ClosingTurn.turned(60.0D);
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        ClosingTurn.turned(60.0D);
        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    private static final String SNEAK = "key.keyboard.c";

    private static void afterTurn(String key, int action) {
        ClosingTurn.turned(60.0D);
        InputOverlay.noteForClosingTurn(key, action, SNEAK);
    }

    @Test
    void lettingGoOfTheSneakKeyIsNoInputAndEveryOtherKeyIs() {
        afterTurn(SNEAK, InputConstants.RELEASE);
        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        afterTurn("key.mouse.left", InputConstants.REPEAT);
        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        for (Runnable input : List.<Runnable>of(
                () -> afterTurn(SNEAK, InputConstants.PRESS),
                () -> afterTurn("key.mouse.left", InputConstants.PRESS),
                () -> afterTurn("key.mouse.left", InputConstants.RELEASE),
                () -> afterTurn("key.keyboard.left.shift", InputConstants.RELEASE),
                () -> {
                    ClosingTurn.turned(60.0D);
                    InputOverlay.onScroll(1.0D);
                })) {
            RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
            input.run();
            assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
        }
    }

    @Test
    void aTurnBetweenStagesIsSetup() {
        RuntimeChecks.close(STAGE);
        ClosingTurn.turned(60.0D);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
    }
}
