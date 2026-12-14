package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GalleryPresetTest {
    private static final String PLUGIN_OPTIONS =
            "gradle-plugin/production-gametests/src/main/java/io/github/brainage04/minecraftmodconventions/gradle/production/ClientGameTestOptions.java";
    private static final int SUNSET_GLOW_FIRST_TICK = 12_732;
    private static final int SUNSET_GLOW_LAST_TICK = 12_841;
    private static final int SUNRISE_GLOW_FIRST_TICK = 23_159;
    private static final int SUNRISE_GLOW_LAST_TICK = 23_272;
    private static final int NOON_TICK = 6_000;

    @Test
    void theVanillaPartOfTheDistanceIsTheLargestOneTheGameAccepts() {
        assertEquals(SharedConstants.MAX_RENDER_DISTANCE, GalleryPreset.VANILLA_DISTANCE_CHUNKS);
        assertEquals(64, GalleryPreset.VISIBLE_DISTANCE_CHUNKS);
        assertEquals(GalleryPreset.VANILLA_DISTANCE_CHUNKS, GalleryPreset.LOD_INNER_RADIUS_CHUNKS);
    }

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

    @Test
    void theGradlePluginWritesTheSameValuesTheRuntimeApplies() throws IOException {
        String plugin = Files.readString(Path.of(PLUGIN_OPTIONS));

        assertEquals(GalleryPreset.VISIBLE_DISTANCE_CHUNKS, integer(plugin, "GALLERY_VISIBLE_DISTANCE_CHUNKS"));
        assertEquals(GalleryPreset.VANILLA_DISTANCE_CHUNKS, integer(plugin, "GALLERY_VANILLA_DISTANCE_CHUNKS"));
        assertEquals(GalleryPreset.SIMULATION_DISTANCE_CHUNKS, integer(plugin, "GALLERY_SIMULATION_DISTANCE_CHUNKS"));
        assertEquals(GalleryPreset.CHAT_WIDTH, Double.parseDouble(string(plugin, "GALLERY_CHAT_WIDTH")));
        assertEquals(GalleryPreset.BIOME_BLEND_RADIUS, Integer.parseInt(string(plugin, "GALLERY_BIOME_BLEND_RADIUS")));
        assertEquals(GalleryPreset.MIPMAP_LEVELS, Integer.parseInt(string(plugin, "GALLERY_MIPMAP_LEVELS")));
        assertEquals(GalleryPreset.ENTITY_DISTANCE_SCALING,
                Double.parseDouble(string(plugin, "GALLERY_ENTITY_DISTANCE_SCALING")));
        assertEquals(GalleryPreset.GUI_SCALE, Integer.parseInt(string(plugin, "SHOWCASE_GUI_SCALE")));
    }

    private static int integer(String source, String name) {
        return Integer.parseInt(group(source, "int " + name + " = (\\d+);"));
    }

    private static String string(String source, String name) {
        return group(source, "String " + name + " = \"([^\"]+)\";");
    }

    private static String group(String source, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(source);
        assertTrue(matcher.find(), "no match for " + regex);
        return matcher.group(1);
    }
}
