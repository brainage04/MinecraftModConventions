package io.github.brainage04.minecraftmodconventions;

import java.time.LocalDate;
import java.time.Month;
import java.time.MonthDay;
import java.time.ZoneId;
import java.util.Date;

/** The day the game sees in a client GameTest, so that chests are no presents in a film made on 25 December. */
public final class FixedCalendar {
    private static final boolean CLIENT_GAMETEST = System.getProperty("fabric.client.gametest") != null;
    // No special day of SpecialDates and SplashManager
    private static final LocalDate DAY = LocalDate.of(2026, Month.JUNE, 15);

    private FixedCalendar() {}

    public static MonthDay day(MonthDay today) {
        return CLIENT_GAMETEST ? MonthDay.from(DAY) : today;
    }

    public static Date date(Date now) {
        return CLIENT_GAMETEST ? Date.from(DAY.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant()) : now;
    }
}
