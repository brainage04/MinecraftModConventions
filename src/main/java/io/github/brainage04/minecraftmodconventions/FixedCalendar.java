package io.github.brainage04.minecraftmodconventions;

import java.time.LocalDate;
import java.time.Month;
import java.time.MonthDay;
import java.time.ZoneId;
import java.util.Date;
import net.minecraft.util.SpecialDates;

/** The day the game sees in a client GameTest, so that chests are no presents in a film made on 25 December. */
public final class FixedCalendar {
    private static final boolean CLIENT_GAMETEST = System.getProperty("fabric.client.gametest") != null;
    // No special day of SpecialDates and SplashManager
    private static final LocalDate DAY = LocalDate.of(2026, Month.JUNE, 15);

    private FixedCalendar() {}

    public static MonthDay day(final MonthDay today) {
        return CLIENT_GAMETEST ? MonthDay.from(DAY) : today;
    }

    public static Date date(final Date now) {
        return CLIENT_GAMETEST ? Date.from(DAY.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant()) : now;
    }

    /** Fails a film or a gallery that would show what the game only shows on this day. */
    static void requireOrdinaryDay() {
        requireOrdinaryDay(SpecialDates.dayNow());
    }

    static void requireOrdinaryDay(final MonthDay seen) {
        if (SpecialDates.CHRISTMAS_RANGE.contains(seen) || SpecialDates.HALLOWEEN.equals(seen)) {
            throw new IllegalStateException("The game sees " + seen
                    + ": chests are presents at Christmas and mobs wear pumpkins on Halloween. Record with the"
                    + " fixed date of a Fabric client GameTest, or on another day.");
        }
    }
}
