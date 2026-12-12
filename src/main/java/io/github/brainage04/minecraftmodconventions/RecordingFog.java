package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.renderer.fog.FogData;

public final class RecordingFog {
    static final float OUT_OF_REACH = Float.MAX_VALUE;

    private static boolean atmosphericRan;

    private RecordingFog() {}

    public static void environmentRan(final boolean atmospheric) {
        atmosphericRan = atmospheric;
    }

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
