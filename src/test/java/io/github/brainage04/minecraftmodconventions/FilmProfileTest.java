package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.server.level.ParticleStatus;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The film profile's table: no client, so a reader sees what every film holds from the test. */
class FilmProfileTest {
    private static final List<String> REQUIRED = List.of("fov", "fovEffectScale", "bobView", "damageTiltStrength",
            "screenEffectScale", "darknessEffectScale", "cameraType", "guiScale", "renderDistance", "particles",
            "notificationDisplayTime", "hideGui", "showSubtitles");

    @Test
    void theProfileHoldsTheFramingAndTheOverlaySettingsByName() {
        Set<String> names = new HashSet<>();
        for (FilmProfile setting : FilmProfile.ALL) {
            names.add(setting.id());
        }
        assertTrue(names.containsAll(REQUIRED), "missing " + REQUIRED.stream().filter(name -> !names.contains(name)).toList());
        assertEquals(FilmProfile.COUNT, names.size(), "every setting has its own name");
    }

    @Test
    void theFramingIsFixedAtTheGamesDefaultLensAndNothingThatMovesTheCamera() {
        assertEquals(70, FilmProfile.FOV.value());
        assertEquals(0.0, Double.longBitsToDouble(FilmProfile.FOV_EFFECT_SCALE.value()));
        assertEquals(0, FilmProfile.BOB_VIEW.value());
        assertEquals("FIRST_PERSON", FilmProfile.CAMERA_TYPE.format(FilmProfile.CAMERA_TYPE.value()));
        assertFalse(FilmProfile.FOV.heldFromLaunch());
    }

    @Test
    void theSettingsTheOptionsFileAlreadyWritesAreHeldFromLaunchNotRestatedHere() {
        for (FilmProfile setting : List.of(FilmProfile.GUI_SCALE, FilmProfile.RENDER_DISTANCE, FilmProfile.PARTICLES,
                FilmProfile.CHUNK_SECTION_FADE_IN_TIME, FilmProfile.ENTITY_DISTANCE_SCALING, FilmProfile.CLOUD_STATUS,
                FilmProfile.SHOW_SUBTITLES, FilmProfile.ATTACK_INDICATOR)) {
            assertTrue(setting.heldFromLaunch(), setting.id());
        }
    }

    @Test
    void everySettingSaysWhyInOneLine() {
        for (FilmProfile setting : FilmProfile.ALL) {
            assertFalse(setting.reason().isBlank(), setting.id());
            assertFalse(setting.reason().contains("\n"), setting.id());
        }
    }

    @Test
    void anUnknownNameIsRejectedAndTheMessageListsTheKnownOnes() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> FilmProfile.forOptOut("fieldOfView", "a zoom"));

        assertTrue(failure.getMessage().contains("fieldOfView"), failure.getMessage());
        for (FilmProfile setting : FilmProfile.ALL) {
            assertTrue(failure.getMessage().contains(setting.id()), failure.getMessage());
        }
    }

    @Test
    void anOptOutNeedsAReason() {
        assertThrows(IllegalArgumentException.class, () -> FilmProfile.forOptOut("fov", ""));
        assertThrows(IllegalArgumentException.class, () -> FilmProfile.forOptOut("fov", "  \t"));
        assertThrows(IllegalArgumentException.class, () -> FilmProfile.forOptOut("fov", null));
    }

    @Test
    void aKnownNameWithAReasonIsTheSetting() {
        assertSame(FilmProfile.FOV, FilmProfile.forOptOut("fov", "the film is about the zoom"));
    }

    @Test
    void onlyRenderDistanceAndParticlesAreSentToTheServerInTheClientInformation() {
        for (FilmProfile setting : FilmProfile.ALL) {
            boolean expected = setting == FilmProfile.RENDER_DISTANCE || setting == FilmProfile.PARTICLES;
            assertEquals(expected, FilmProfile.sentToServer(1L << setting.ordinal()), setting.id());
        }
        assertFalse(FilmProfile.sentToServer(0));
    }

    @Test
    void valuesPrintTheWayAMessageShowsThem() {
        assertEquals("30", FilmProfile.FOV.format(30));
        assertEquals("0.5", FilmProfile.GAMMA.format(FilmProfile.encode(0.5)));
        assertEquals("true", FilmProfile.BOB_VIEW.format(FilmProfile.encode(true)));
        assertEquals("THIRD_PERSON_BACK", FilmProfile.CAMERA_TYPE.format(1));
    }

    @Test
    void anEnumSettingsLabelsAreTheGamesOwnConstantsInOrder() {
        assertArrayEquals(names(CameraType.values()), FilmProfile.CAMERA_TYPE.labels());
        assertArrayEquals(names(ParticleStatus.values()), FilmProfile.PARTICLES.labels());
        assertArrayEquals(names(CloudStatus.values()), FilmProfile.CLOUD_STATUS.labels());
        assertArrayEquals(names(AttackIndicatorStatus.values()), FilmProfile.ATTACK_INDICATOR.labels());
    }

    private static String[] names(Enum<?>[] constants) {
        return Arrays.stream(constants).map(Enum::name).toArray(String[]::new);
    }
}
