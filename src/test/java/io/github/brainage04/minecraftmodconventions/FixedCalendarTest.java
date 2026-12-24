package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.MonthDay;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FixedCalendarTest {
    @ParameterizedTest
    @ValueSource(strings = {"--12-24", "--12-25", "--12-26", "--10-31"})
    void aDayThatChangesThePictureIsRefused(String day) {
        assertThrows(IllegalStateException.class, () -> FixedCalendar.requireOrdinaryDay(MonthDay.parse(day)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"--12-23", "--12-27", "--06-15"})
    void anyOtherDayIsFine(String day) {
        assertDoesNotThrow(() -> FixedCalendar.requireOrdinaryDay(MonthDay.parse(day)));
    }
}
