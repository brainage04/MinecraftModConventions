package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FilmMeasurementsTest {
    @Test
    void veinMinerPrefixesOnlyTheFirstLinePerCommandAndRecipient() {
        CommandReplies replies = new CommandReplies();
        Object run = new Object();
        replies.accept(run, "[Vein Miner] Status");
        replies.accept(run, "Tree mining enabled");
        new CommandReplies().accept(run, "[Vein Miner] Status");
        assertThrows(AssertionError.class, () -> replies.accept(run, "[Vein Miner] Settings"));
        replies.accept(new Object(), "[Vein Miner] Settings");
        assertThrows(AssertionError.class, () -> replies.accept(new Object(), "[Mod] Status\n[Mod] Enabled"));
    }

    @Test
    void acceleratedDamageCannotPromiseTenClicksAndShowSix() {
        assertThrows(IllegalArgumentException.class, () -> FilmMeasurements.requireUnmeasured("Diamond Sword, ten clicks a second"));
        assertThrows(IllegalArgumentException.class, () -> FilmMeasurements.requireUnmeasured("Bow, tapped twice a second"));
        FilmMeasurements.Clicks plan = new FilmMeasurements.Clicks(true, 10, 10);
        assertEquals("10 left clicks at 10 CPS", plan.caption());
        for (int tick = 0; tick < 20; tick += 2) {
            plan.press(tick);
        }
        assertThrows(AssertionError.class, () -> plan.finish(true));
        assertThrows(AssertionError.class, () -> plan.counter(6));
        plan.counter(10);
        plan.finish(true);
    }

    @Test
    void ordinaryCaptionsCannotSupplyNumbers() {
        for (String caption : new String[] {"5-second cooldown", "Speed: +20%", "Damage: +5", "thirty seconds",
                "Two players", "ninety-nine", "One hundred blocks", "x４", "Sharpness V", "Quick Charge III"}) {
            var failure = assertThrows(IllegalArgumentException.class, () -> FilmMeasurements.requireUnmeasured(caption));
            assertTrue(failure.getMessage().contains(caption));
        }
        FilmMeasurements.requireUnmeasured("Second step");
    }

    @Test
    void onlyTheNamedPartIsExemptAndTheCountMustAgree() {
        var context = new RecordingTestContext();
        try {
            for (String name : new String[] {"Sharpness V", "Minecraft 26.3", "Quick Charge III"}) {
                FilmMeasurements.showNamedStep(context, "test", name, "", "", name, "Name in the game");
                assertThrows(IllegalArgumentException.class,
                        () -> FilmMeasurements.showNamedStep(context, "test", name, "", "", name, " "));
                assertThrows(IllegalArgumentException.class,
                        () -> FilmMeasurements.showNamedStep(context, "test", name, "5 hits", "", name, "Name in the game"));
            }
            assertThrows(AssertionError.class, () -> FilmMeasurements.showValue(context, "hits", "Sword", "Hits", 10, () -> 6));
            assertThrows(IllegalArgumentException.class,
                    () -> FilmMeasurements.showValue(context, "hits", "Sword", "10 hits", 6, () -> 6));
            FilmMeasurements.showValue(context, "hits", "Sword", "Hits", 6, () -> 6);
            for (final int outside : new int[] {-1, 7}) {
                assertThrows(IllegalArgumentException.class,
                        () -> FilmMeasurements.showCounter(context, "hits", "Sword", "Hits", outside, 6, () -> outside));
            }
            assertEquals(2, ClientGameTestRecordingHud.captionTextLines());
        } finally {
            ClientGameTestRecordingHud.clear();
        }
    }

    @Test
    void bowTapsMustBeTenTicksApart() {
        FilmMeasurements.Clicks plan = new FilmMeasurements.Clicks(false, 2, 2);
        plan.press(1);
        assertThrows(AssertionError.class, () -> plan.press(12));
        assertThrows(AssertionError.class, () -> plan.finish(false));
        plan.press(11);
        plan.counter(2);
        plan.finish(true);
        assertThrows(IllegalArgumentException.class, () -> new FilmMeasurements.Clicks(false, 3, 3));
        assertThrows(IllegalArgumentException.class, () -> new FilmMeasurements.Clicks(false, 2, 1));
    }

    @Test
    void numbersOnScreenMustMatchTheMeasuredGameValue() {
        for (var quantity : FilmMeasurements.Quantity.values()) {
            assertThrows(AssertionError.class, () -> FilmMeasurements.checked(quantity, 10, 6));
        }
        assertEquals("Average horizontal speed: 10.00 blocks/s", FilmMeasurements.checked(FilmMeasurements.Quantity.SPEED, 10, 10));
        assertEquals("Health lost: 4.00 HP", FilmMeasurements.checked(FilmMeasurements.Quantity.DAMAGE, 4, 4));
        assertEquals("Elapsed: 0.50 seconds", FilmMeasurements.checked(FilmMeasurements.Quantity.TIME, 0.5, 0.5));
    }
}
