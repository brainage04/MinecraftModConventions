package io.github.brainage04.minecraftmodconventions;

import java.time.MonthDay;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FixedCalendarTest {
    @Test
    void daysThatChangeThePictureAreRefused() {
        for (String day : List.of("--12-24", "--12-25", "--12-26", "--10-31")) {
            assertThrows(IllegalStateException.class,
                    () -> FixedCalendar.requireOrdinaryDay(MonthDay.parse(day)), day);
        }
    }

    @Test
    void otherDaysAreFine() {
        for (String day : List.of("--12-23", "--12-27", "--06-15")) {
            assertDoesNotThrow(() -> FixedCalendar.requireOrdinaryDay(MonthDay.parse(day)), day);
        }
    }
}
