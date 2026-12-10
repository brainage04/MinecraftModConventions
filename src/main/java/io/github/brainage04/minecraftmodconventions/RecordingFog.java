package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.renderer.fog.FogData;

/**
 * Takes the atmospheric fog out of a film. {@code FogRenderer.setupFog} runs the first fog
 * environment that applies (lava, powder snow, blindness, darkness, water, then atmospheric) and
 * then sets the render-distance fog. When the environment that ran is the atmospheric one, every
 * distance of the {@link FogData} goes out of reach. The fog colour stays, which the sky and clear
 * colour still read.
 *
 * <p>Blindness and darkness apply in open air, so they win over the atmospheric environment and
 * keep their fog with the others: they are states a film may show on purpose.
 *
 * <p>The class refers to no loader API, so it ships with the NeoForge recording runtime.
 */
public final class RecordingFog {
    /**
     * Fog starts and ends here: the value the game's own empty fog buffer holds ({@code
     * FogRenderer.<init>}), which no shader turns into a fog value.
     */
    static final float OUT_OF_REACH = Float.MAX_VALUE;

    /** Written and read by the render thread only. */
    private static boolean atmosphericRan;

    private RecordingFog() {}

    /** Records whether the fog environment that just ran was the atmospheric one. */
    public static void environmentRan(final boolean atmospheric) {
        atmosphericRan = atmospheric;
    }

    /** Pushes every distance of {@code data} out of reach when the atmospheric environment ran. */
    public static void apply(final FogData data) {
        if (!atmosphericRan) {
            return;
        }
        data.environmentalStart = OUT_OF_REACH;
        data.environmentalEnd = OUT_OF_REACH;
        data.renderDistanceStart = OUT_OF_REACH;
        data.renderDistanceEnd = OUT_OF_REACH;
        data.skyEnd = OUT_OF_REACH;
        data.cloudEnd = OUT_OF_REACH;
    }
}
