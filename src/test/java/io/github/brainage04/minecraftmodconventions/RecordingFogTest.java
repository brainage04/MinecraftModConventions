package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.client.renderer.fog.FogData;
import org.junit.jupiter.api.Test;

class RecordingFogTest {
    private static final float START = 10f;
    private static final float END = 96f;
    private static final float RENDER_START = 120f;
    private static final float RENDER_END = 128f;
    private static final float SKY_END = 100f;
    private static final float CLOUD_END = 200f;
    private static final float COLOUR = 0.75f;

    private static FogData fog() {
        final FogData data = new FogData();
        data.environmentalStart = START;
        data.environmentalEnd = END;
        data.renderDistanceStart = RENDER_START;
        data.renderDistanceEnd = RENDER_END;
        data.skyEnd = SKY_END;
        data.cloudEnd = CLOUD_END;
        data.color.set(0.5f, 0.25f, COLOUR, 1f);
        return data;
    }

    private static void assertFogKept(final FogData data) {
        assertEquals(START, data.environmentalStart);
        assertEquals(END, data.environmentalEnd);
        assertEquals(RENDER_START, data.renderDistanceStart);
        assertEquals(RENDER_END, data.renderDistanceEnd);
        assertEquals(SKY_END, data.skyEnd);
        assertEquals(CLOUD_END, data.cloudEnd);
    }

    @Test
    void theAtmosphericEnvironmentLosesEveryDistanceAndKeepsItsColour() {
        final FogData data = fog();

        RecordingFog.environmentRan(true);
        RecordingFog.apply(data);

        assertEquals(RecordingFog.OUT_OF_REACH, data.environmentalStart);
        assertEquals(RecordingFog.OUT_OF_REACH, data.environmentalEnd);
        assertEquals(RecordingFog.OUT_OF_REACH, data.renderDistanceStart);
        assertEquals(RecordingFog.OUT_OF_REACH, data.renderDistanceEnd);
        assertEquals(RecordingFog.OUT_OF_REACH, data.skyEnd);
        assertEquals(RecordingFog.OUT_OF_REACH, data.cloudEnd);
        assertEquals(COLOUR, data.color.z);
    }

    @Test
    void anyOtherEnvironmentKeepsItsFog() {
        final FogData data = fog();

        RecordingFog.environmentRan(false);
        RecordingFog.apply(data);

        assertFogKept(data);
    }
}
