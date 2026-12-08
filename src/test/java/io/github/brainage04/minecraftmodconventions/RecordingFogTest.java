package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.world.level.material.FogType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RecordingFogTest {
    private static final float START = 10f;
    private static final float END = 96f;
    private static final float RENDER_START = 120f;
    private static final float RENDER_END = 128f;
    private static final float SKY_END = 100f;
    private static final float CLOUD_END = 200f;

    @AfterEach
    void unforce() {
        RecordingView.setForced(false);
    }

    private static FogData fog() {
        final FogData data = new FogData();
        data.environmentalStart = START;
        data.environmentalEnd = END;
        data.renderDistanceStart = RENDER_START;
        data.renderDistanceEnd = RENDER_END;
        data.skyEnd = SKY_END;
        data.cloudEnd = CLOUD_END;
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
    void aPlainClientKeepsItsFog() {
        assertFalse(RecordingView.active(), "no recording flag is set in the unit tests");
        final FogData data = fog();

        RecordingFog.apply(data, FogType.ATMOSPHERIC);

        assertFogKept(data);
    }

    @Test
    void aRecordingRemovesEveryAtmosphericDistance() {
        final FogData data = fog();
        data.color.set(0.5f, 0.25f, 0.75f, 1f);

        RecordingFog.remove(data, FogType.ATMOSPHERIC);

        assertEquals(RecordingFog.OUT_OF_REACH, data.environmentalStart);
        assertEquals(RecordingFog.OUT_OF_REACH, data.environmentalEnd);
        assertEquals(RecordingFog.OUT_OF_REACH, data.renderDistanceStart);
        assertEquals(RecordingFog.OUT_OF_REACH, data.renderDistanceEnd);
        assertEquals(RecordingFog.OUT_OF_REACH, data.skyEnd);
        assertEquals(RecordingFog.OUT_OF_REACH, data.cloudEnd);
        assertEquals(0.75f, data.color.z, "the fog colour is left to the sky");
    }

    @Test
    void aRecordingKeepsWaterLavaAndPowderSnowFog() {
        for (final FogType type : new FogType[] {FogType.WATER, FogType.LAVA, FogType.POWDER_SNOW}) {
            final FogData data = fog();

            RecordingFog.remove(data, type);

            assertFogKept(data);
        }
    }

    @Test
    void forcingRemovesTheFogWithoutARecording() {
        RecordingView.setForced(true);
        assertTrue(RecordingView.active());
        final FogData data = fog();

        RecordingFog.apply(data, FogType.ATMOSPHERIC);

        assertEquals(RecordingFog.OUT_OF_REACH, data.environmentalEnd);

        RecordingView.setForced(false);
        assertFalse(RecordingView.active());
    }
}
