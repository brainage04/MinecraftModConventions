package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.Options;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * {@link FilmProfileOptions} against a real {@link Options} built with no game. Writing needs a running game:
 * {@code OptionInstance.set} calls {@code Minecraft.getInstance().isRunning()}, so it is not tested here.
 */
class FilmProfileOptionsTest {
    private static final long UNREAD = Long.MIN_VALUE;

    @TempDir
    Path directory;

    @BeforeAll
    static void bootstrapTheGameRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private long[] read() {
        long[] values = new long[FilmProfile.COUNT];
        Arrays.fill(values, UNREAD);
        FilmProfileOptions.readOptions(new Options(null, directory.toFile()), values);
        return values;
    }

    @Test
    void everySettingTheOptionsHoldIsRead() {
        long[] values = read();

        for (FilmProfile setting : FilmProfile.ALL) {
            if (setting != FilmProfile.HIDE_GUI && setting != FilmProfile.SMART_CULL) {
                assertNotEquals(UNREAD, values[setting.ordinal()], setting.id());
            }
        }
    }

    @Test
    void aFreshOptionsHoldsTheGamesDefaultsTheProfileFixesAtTheSameValue() {
        long[] values = read();

        assertEquals(FilmProfile.FOV.value(), values[FilmProfile.FOV.ordinal()]);
        assertEquals(FilmProfile.GAMMA.value(), values[FilmProfile.GAMMA.ordinal()]);
        assertEquals(FilmProfile.CAMERA_TYPE.value(), values[FilmProfile.CAMERA_TYPE.ordinal()]);
        assertEquals(FilmProfile.encode(1.0), values[FilmProfile.SCREEN_EFFECT_SCALE.ordinal()]);
        assertEquals(AttackIndicatorStatus.CROSSHAIR.ordinal(), values[FilmProfile.ATTACK_INDICATOR.ordinal()]);
        assertEquals(FilmProfile.DAMAGE_TILT_STRENGTH.value(), values[FilmProfile.DAMAGE_TILT_STRENGTH.ordinal()]);
    }
}
