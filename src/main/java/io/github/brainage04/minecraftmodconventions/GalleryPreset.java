package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Options;

import java.util.Properties;

public final class GalleryPreset {
    public static final int VISIBLE_DISTANCE_CHUNKS = 64;
    public static final int VANILLA_DISTANCE_CHUNKS = SharedConstants.MAX_RENDER_DISTANCE;
    public static final int LOD_INNER_RADIUS_CHUNKS = VANILLA_DISTANCE_CHUNKS;
    public static final int SIMULATION_DISTANCE_CHUNKS = 8;
    public static final int GUI_SCALE = ShowcaseStandard.SHOWCASE_GUI_SCALE;
    public static final int FOV = ShowcaseStandard.DEFAULT_FOV;
    public static final double CHAT_WIDTH = 1.0;
    public static final int BIOME_BLEND_RADIUS = 2;
    public static final int MIPMAP_LEVELS = 4;
    public static final double ENTITY_DISTANCE_SCALING = 1.0;

    public enum TimeOfDay {
        // The sunrise and sunset glow (SUNRISE_SUNSET_COLOR) peaks (alpha 254) between ticks 23159 and 23272 and between
        // 12732 and 12841 (Timelines.java:106-107, 120-121 in the 26.3 sources). The data-driven timeline is not read
        // here because a GameTest sets one tick with `time set`. DAYTIME is the vanilla noon marker (Timelines.java:48).
        SUNRISE(23_200),
        DAYTIME(6_000),
        SUNSET(12_800);

        private final int dayTime;

        TimeOfDay(int dayTime) {
            this.dayTime = dayTime;
        }

        public int dayTime() {
            return dayTime;
        }

        public String command() {
            return "time set " + dayTime;
        }
    }

    private GalleryPreset() {}

    public static void apply(Options options) {
        options.guiScale().set(GUI_SCALE);
        options.fov().set(FOV);
        // OptionInstance.set resets a value outside 2..32 to the default and logs an error (OptionInstance.java:150-154).
        options.renderDistance().set(VANILLA_DISTANCE_CHUNKS);
        options.simulationDistance().set(SIMULATION_DISTANCE_CHUNKS);
        options.chatWidth().set(CHAT_WIDTH);
        options.biomeBlendRadius().set(BIOME_BLEND_RADIUS);
        options.entityDistanceScaling().set(ENTITY_DISTANCE_SCALING);
        options.cloudStatus().set(CloudStatus.FANCY);
        options.mipmapLevels().set(MIPMAP_LEVELS);
    }

    public static void applyServerProperties(Properties properties) {
        // ChunkMap.setServerViewDistance clamps to 2..32 (ChunkMap.java:809).
        properties.setProperty("view-distance", Integer.toString(VANILLA_DISTANCE_CHUNKS));
        properties.setProperty("simulation-distance", Integer.toString(SIMULATION_DISTANCE_CHUNKS));
    }
}
