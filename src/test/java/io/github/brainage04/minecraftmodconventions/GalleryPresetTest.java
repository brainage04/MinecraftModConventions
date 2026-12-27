package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GalleryPresetTest {
    private static final int SUNSET_GLOW_FIRST_TICK = 12_732;
    private static final int SUNSET_GLOW_LAST_TICK = 12_841;
    private static final int SUNRISE_GLOW_FIRST_TICK = 23_159;
    private static final int SUNRISE_GLOW_LAST_TICK = 23_272;
    private static final int NOON_TICK = 6_000;

    @Test
    void theThreeTimesOfDayAreInsideTheirGlowOrAtNoon() {
        int sunrise = GalleryPreset.TimeOfDay.SUNRISE.dayTime();
        int sunset = GalleryPreset.TimeOfDay.SUNSET.dayTime();

        assertTrue(sunrise >= SUNRISE_GLOW_FIRST_TICK && sunrise <= SUNRISE_GLOW_LAST_TICK, "sunrise " + sunrise);
        assertTrue(sunset >= SUNSET_GLOW_FIRST_TICK && sunset <= SUNSET_GLOW_LAST_TICK, "sunset " + sunset);
        assertEquals(NOON_TICK, GalleryPreset.TimeOfDay.DAYTIME.dayTime());
        assertEquals("time set 23200", GalleryPreset.TimeOfDay.SUNRISE.command());
    }

    @Test
    void theServerGetsTheVanillaDistanceAndTheSimulationDistance() {
        Properties properties = new Properties();

        GalleryPreset.applyServerProperties(properties);

        assertEquals("32", properties.getProperty("view-distance"));
        assertEquals("8", properties.getProperty("simulation-distance"));
    }
}
