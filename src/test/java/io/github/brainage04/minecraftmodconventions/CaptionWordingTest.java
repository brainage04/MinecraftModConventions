package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaptionWordingTest {
    @Test
    void aCaptionInBritishEnglishFails() {
        for (String word : new String[] {"armoured", "discoloured", "greyed", "customised", "centred"}) {
            Exception failure = assertThrows(IllegalArgumentException.class,
                    () -> CaptionWording.requireWording("Its " + word + " text"));
            assertTrue(failure.getMessage().contains('"' + word + '"'), failure.getMessage());
        }
    }

    @Test
    void americanAndLikeLookingWordsPass() {
        assertDoesNotThrow(() -> CaptionWording.requireWording("Vanilla behavior (the armor's color is gray)"));
        assertDoesNotThrow(() -> CaptionWording.requireWording("Enter the parameter, an optimistic organism, a greyhound"));
    }
}
