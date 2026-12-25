package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextEntryTest {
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
    void oneCharacterATickPasses() {
        for (String after : new String[] {"/s", "/sm", "/sma"}) {
            RuntimeChecks.startClientTick();
            TextEntry.typed();
            TextEntry.changed(after.substring(0, after.length() - 1), after);
        }
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aWordTypedInOneTickFails() {
        TextEntry.typed();
        TextEntry.typed();
        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
        assertTrue(failure.getMessage().startsWith("R26 FAIL 2 characters are typed at once"), failure.getMessage());
    }

    @Test
    void aSuggestionNeedsAReason() {
        TextEntry.changed("", "/smarttrades filter ");
        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
        assertTrue(failure.getMessage().contains("/smarttrades filter"), failure.getMessage());

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        TextEntry.allow();
        TextEntry.changed("", "/smarttrades filter ");
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
    }

    @Test
    void onlyNewCharactersCount() {
        assertEquals(1, TextEntry.insertedCharacters("aa", "aaa"));
        assertEquals(1, TextEntry.insertedCharacters("hme", "home"));
        assertEquals(0, TextEntry.insertedCharacters("home", ""));
        assertEquals(0, TextEntry.insertedCharacters("home", "hme"));
        assertEquals(3, TextEntry.insertedCharacters("base", "home"));
        assertEquals(1, TextEntry.insertedCharacters("", "\uD83D\uDE00"));
    }
}
