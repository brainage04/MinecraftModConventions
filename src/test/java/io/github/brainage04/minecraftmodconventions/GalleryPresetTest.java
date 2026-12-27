package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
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
    void theGalleryUsesTheClientAndServerSettingsCheckedByTheScripts() throws IOException {
        Properties expected = new Properties();
        try (InputStream input = GalleryPresetTest.class.getResourceAsStream("/gallery-runtime.txt")) {
            expected.load(input);
        }
        Properties settings = new Properties();
        GalleryPreset.applyServerProperties(settings);
        settings.setProperty("guiScale", Integer.toString(GalleryPreset.GUI_SCALE));
        settings.setProperty("fov", Integer.toString(GalleryPreset.FOV));
        settings.setProperty("chatWidth", Double.toString(GalleryPreset.CHAT_WIDTH));
        settings.setProperty("biomeBlendRadius", Integer.toString(GalleryPreset.BIOME_BLEND_RADIUS));
        settings.setProperty("mipmapLevels", Integer.toString(GalleryPreset.MIPMAP_LEVELS));
        settings.setProperty("entityDistanceScaling", Double.toString(GalleryPreset.ENTITY_DISTANCE_SCALING));
        assertEquals(expected, settings);
    }
}
