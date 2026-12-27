package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GalleryPresetTest {
    private static final int CHECK_TIMEOUT_SECONDS = 30;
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
    void theGalleryCheckerAcceptsTheClientAndServerPreset() throws IOException, InterruptedException {
        Properties properties = new Properties();

        GalleryPreset.applyServerProperties(properties);
        assertEquals("32", properties.getProperty("view-distance"));
        assertEquals("8", properties.getProperty("simulation-distance"));

        Process check = new ProcessBuilder("python3", "-c", """
                import gallery_check, sys
                for option in sys.argv[1:]:
                    key, value = option.split('=')
                    problem = gallery_check.difference(key, value)
                    if problem:
                        sys.exit(f'{key} {problem}')
                """, "view-distance=" + properties.getProperty("view-distance"),
                "simulation-distance=" + properties.getProperty("simulation-distance"),
                "renderDistance=" + GalleryPreset.VANILLA_DISTANCE_CHUNKS,
                "simulationDistance=" + GalleryPreset.SIMULATION_DISTANCE_CHUNKS,
                "guiScale=" + GalleryPreset.GUI_SCALE, "fov=" + GalleryPreset.FOV,
                "chatWidth=" + GalleryPreset.CHAT_WIDTH, "biomeBlendRadius=" + GalleryPreset.BIOME_BLEND_RADIUS,
                "mipmapLevels=" + GalleryPreset.MIPMAP_LEVELS,
                "entityDistanceScaling=" + GalleryPreset.ENTITY_DISTANCE_SCALING)
                .directory(new File("scripts")).redirectErrorStream(true).start();
        if (!check.waitFor(CHECK_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            check.destroyForcibly();
            throw new AssertionError("The gallery checker timed out");
        }
        assertEquals(0, check.exitValue(), new String(check.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    }
}
