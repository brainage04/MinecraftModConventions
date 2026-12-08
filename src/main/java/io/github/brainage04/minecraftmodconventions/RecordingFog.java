package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.world.level.material.FogType;

/**
 * Takes the atmospheric fog out of a film. {@code FogRenderer.setupFog} fills a {@link FogData}
 * from the environment attributes of the camera's position (the fog start and end, the sky and
 * cloud fog end of the dimension and biome, weather) and then sets the render-distance fog for every
 * fog type. Pushing every distance out of reach leaves the fog colour, which the sky and clear colour
 * still read.
 *
 * <p>Only {@link FogType#ATMOSPHERIC} is touched: water, lava, powder snow, blindness and darkness
 * fog are states a film may show on purpose, and in them the fog is the subject.
 *
 * <p>The class refers to no loader API, so it ships with the NeoForge recording runtime.
 */
public final class RecordingFog {
    /**
     * Fog starts and ends here. A shader's {@code linear_fog_value} returns 0 up to its start, so a
     * start this far out never mixes in any fog.
     */
    static final float OUT_OF_REACH = Float.MAX_VALUE;

    private static volatile boolean forced;

    private RecordingFog() {}

    /**
     * Removes the atmospheric fog from every frame of this client, as a recording does, whether or
     * not one is running. For a tool that renders its own pictures.
     */
    public static void setForced(final boolean removed) {
        forced = removed;
    }

    /** Whether atmospheric fog is removed: during a film or recording, or while forced. */
    public static boolean removed() {
        return forced || GameTestRecorderEnvironment.isFilm();
    }

    /** Pushes every distance of {@code data} out of reach when {@code type} is atmospheric. */
    static void remove(final FogData data, final FogType type) {
        if (type != FogType.ATMOSPHERIC) {
            return;
        }
        data.environmentalStart = OUT_OF_REACH;
        data.environmentalEnd = OUT_OF_REACH;
        data.renderDistanceStart = OUT_OF_REACH;
        data.renderDistanceEnd = OUT_OF_REACH;
        data.skyEnd = OUT_OF_REACH;
        data.cloudEnd = OUT_OF_REACH;
    }

    /** {@link #remove} when {@link #removed()}; what the mixin calls once per frame. */
    public static void apply(final FogData data, final FogType type) {
        if (removed()) {
            remove(data, type);
        }
    }
}
