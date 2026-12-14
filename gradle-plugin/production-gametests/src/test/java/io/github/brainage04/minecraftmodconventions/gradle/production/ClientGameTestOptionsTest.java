package io.github.brainage04.minecraftmodconventions.gradle.production;

import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientGameTestOptionsTest {
    private static Map<String, String> options(ClientGameTestOptions.Profile profile, String screen) {
        return ClientGameTestOptions.options(profile, "sink", true, screen, false, ClientGameTestOptions.DEFAULT_CAPTURE_FPS);
    }

    @Test
    void showcaseIsTheTestProfileWithViewGraphicsSoundAndScaleChanges() {
        Map<String, String> test = options(ClientGameTestOptions.Profile.TEST, "1920x1080");
        Map<String, String> showcase = options(ClientGameTestOptions.Profile.SHOWCASE, "1920x1080");

        assertEquals(test.keySet().stream().toList(), showcase.keySet().stream().toList());
        Map<String, String> changed = new TreeMap<>();
        showcase.forEach((key, value) -> {
            if (!value.equals(test.get(key))) {
                changed.put(key, value);
            }
        });
        Map<String, String> expected = new TreeMap<>(Map.ofEntries(
                // Every recording uses the overlay standard: 1920x1080 at GUI scale 3.
                Map.entry("guiScale", "3"),
                Map.entry("overrideWidth", "1920"),
                Map.entry("overrideHeight", "1080"),
                Map.entry("renderDistance", "12"),
                Map.entry("graphicsPreset", "\"fancy\""),
                Map.entry("ao", "true"),
                Map.entry("cutoutLeaves", "true"),
                Map.entry("entityShadows", "true"),
                Map.entry("particles", "0"),
                // The hotbar draws the attack cooldown in every perspective, the crosshair only in first person.
                Map.entry("attackIndicator", "2"),
                Map.entry("soundDevice", "\"sink\""),
                Map.entry("soundCategory_master", "0.7"),
                Map.entry("soundCategory_record", "1.0"),
                Map.entry("soundCategory_weather", "1.0"),
                Map.entry("soundCategory_block", "1.0"),
                Map.entry("soundCategory_hostile", "1.0"),
                Map.entry("soundCategory_neutral", "1.0"),
                Map.entry("soundCategory_player", "1.0"),
                Map.entry("soundCategory_ambient", "1.0"),
                Map.entry("soundCategory_voice", "1.0"),
                Map.entry("soundCategory_ui", "1.0")
        ));
        assertEquals(expected, changed);
    }

    @Test
    void theTestProfileIsSilentWhateverTheSoundDevice() {
        Map<String, String> test = options(ClientGameTestOptions.Profile.TEST, "1920x1080");

        assertEquals("\"\"", test.get("soundDevice"));
        test.forEach((key, value) -> {
            if (key.startsWith("soundCategory_")) {
                assertEquals("0.0", value, key);
            }
        });
    }

    @Test
    void aTestRunKeepsTheSmallWindowAndItsOwnGuiScale() {
        Map<String, String> test = options(ClientGameTestOptions.Profile.TEST, "2560x1440x24");

        assertEquals(List.of("854", "480"), List.of(test.get("overrideWidth"), test.get("overrideHeight")));
        assertEquals("2", test.get("guiScale"));
        assertEquals("false", test.get("fullscreen"));
    }

    @Test
    void aRecordingOnACardDrawsAtTheCaptureRate() {
        Map<String, String> software = ClientGameTestOptions.options(
                ClientGameTestOptions.Profile.SHOWCASE, "sink", true, "1920x1080", false, 30);
        Map<String, String> card = ClientGameTestOptions.options(
                ClientGameTestOptions.Profile.SHOWCASE, "sink", true, "1920x1080", true, 30);
        Map<String, String> card60 = ClientGameTestOptions.options(
                ClientGameTestOptions.Profile.SHOWCASE, "sink", true, "1920x1080", true, 60);

        assertEquals("30", software.get("maxFps"));
        assertEquals("30", card.get("maxFps"));
        assertEquals("60", card60.get("maxFps"));
        assertEquals(software.keySet(), card.keySet());
    }

    @Test
    void theFrameCapStaysWithinWhatTheClientAccepts() {
        assertEquals(240, ClientGameTestOptions.frameCap(true, 240));
        assertEquals(260, ClientGameTestOptions.frameCap(true, 300));
        assertEquals(30, ClientGameTestOptions.frameCap(false, 60));
    }

    @Test
    void theCaptureRateIsAPositiveWholeNumber() {
        assertEquals(60, ClientGameTestOptions.parseCaptureFrameRate(" 60 "));
        for (String rate : new String[] {"0", "-30", "sixty", "29.97"}) {
            assertThrows(GradleException.class, () -> ClientGameTestOptions.parseCaptureFrameRate(rate), rate);
        }
    }

    @Test
    void aGameCaptureMustPresentAtLeastOncePerNormalClientTick() {
        assertEquals(20, ClientGameTestOptions.gameCaptureFrameRate("20"));
        assertEquals(30, ClientGameTestOptions.gameCaptureFrameRate("30"));
        for (String rate : new String[] {"1", "10", "19"}) {
            GradleException failure = assertThrows(GradleException.class,
                    () -> ClientGameTestOptions.gameCaptureFrameRate(rate));
            assertTrue(failure.getMessage().contains("one tick per rendered frame"), failure.getMessage());
            assertTrue(failure.getMessage().contains("20 TPS"), failure.getMessage());
        }
    }

    @Test
    void onlyAClientOnTheCardReadsTheCaptureRate() {
        assertEquals(60, ClientGameTestOptions.captureFrameRate(true, "60"));
        assertEquals(30, ClientGameTestOptions.captureFrameRate(true, ""));
        assertThrows(GradleException.class, () -> ClientGameTestOptions.captureFrameRate(true, "sixty"));
        // A plain test run ignores the rate, so a bad value fails only the recording that reads it.
        assertEquals(30, ClientGameTestOptions.captureFrameRate(false, "sixty"));
        assertEquals(30, ClientGameTestOptions.captureFrameRate(false, "29.97"));
    }

    @Test
    void aRecordingIsShowcaseEvenWhenAGameTakeNamesNoAudioDevice() {
        // The recorder marks its runs; a game take renders its own sound and names no sink, and its options must
        // still be the showcase recording profile, not the silent test one.
        assertEquals("showcase", ClientGameTestOptions.profileId(true, ""));
        assertEquals("showcase", ClientGameTestOptions.profileId(true, "gametest_recorder_1"));
        assertEquals("showcase", ClientGameTestOptions.profileId(false, "gametest_recorder_1"));
        assertEquals("test", ClientGameTestOptions.profileId(false, ""));
    }

    @Test
    void profilesAreNamedTestAndShowcase() {
        assertEquals(ClientGameTestOptions.Profile.TEST, ClientGameTestOptions.Profile.named("test"));
        assertEquals(ClientGameTestOptions.Profile.SHOWCASE, ClientGameTestOptions.Profile.named("showcase"));
        assertThrows(GradleException.class, () -> ClientGameTestOptions.Profile.named("fancy"));
    }

    @Test
    void theShowcaseWindowCoversTheRecorderScreenWithOrWithoutDepth() {
        Map<String, String> hd = options(ClientGameTestOptions.Profile.SHOWCASE, "1280x720x24");
        Map<String, String> qhd = options(ClientGameTestOptions.Profile.SHOWCASE, "2560x1440");

        assertEquals(List.of("1280", "720"), List.of(hd.get("overrideWidth"), hd.get("overrideHeight")));
        assertEquals(List.of("2560", "1440"), List.of(qhd.get("overrideWidth"), qhd.get("overrideHeight")));
        assertEquals("false", hd.get("fullscreen"));
    }

    @Test
    void aBadRecorderScreenFailsOnlyTheShowcaseProfile() {
        for (String screen : new String[] {"wide", "0x0x24", "1920"}) {
            assertThrows(GradleException.class,
                    () -> options(ClientGameTestOptions.Profile.SHOWCASE, screen), screen);
            Map<String, String> test = options(ClientGameTestOptions.Profile.TEST, screen);
            assertEquals(List.of("854", "480"), List.of(test.get("overrideWidth"), test.get("overrideHeight")), screen);
        }
    }
    @Test
    void theGalleryIsTheShowcaseWithOneDistanceOneSkyAndOneChatWidth() {
        Map<String, String> expected = new TreeMap<>(ClientGameTestOptions.options(
                ClientGameTestOptions.Profile.SHOWCASE, "", true, "1920x1080", false,
                ClientGameTestOptions.DEFAULT_CAPTURE_FPS));
        expected.putAll(Map.of(
                "renderDistance", "32",
                "simulationDistance", "8",
                "renderClouds", "\"true\"",
                "biomeBlendRadius", "2",
                "entityDistanceScaling", "1.0",
                "mipmapLevels", "4",
                "chatWidth", "1.0",
                "preferredGraphicsBackend", "\"opengl\""));

        assertEquals(expected, new TreeMap<>(ClientGameTestOptions.galleryOptions(
                "1920x1080", false, ClientGameTestOptions.DEFAULT_CAPTURE_FPS)));
    }

    @Test
    void theGalleryKeepsTheOverlayStandardWindowScaleAndFrameCap() {
        Map<String, String> gallery = ClientGameTestOptions.galleryOptions("1920x1080", true, 60);

        assertEquals("3", gallery.get("guiScale"));
        assertEquals("1920", gallery.get("overrideWidth"));
        assertEquals("1080", gallery.get("overrideHeight"));
        assertEquals("60", gallery.get("maxFps"));
    }

    @Test
    void theGalleryAsksVanillaForNoMoreThanItsOwnMaximumAndLeavesTheRestToLods() {
        int vanilla = Integer.parseInt(ClientGameTestOptions.galleryOptions(
                "1920x1080", false, ClientGameTestOptions.DEFAULT_CAPTURE_FPS).get("renderDistance"));

        assertTrue(vanilla <= 32, "Options.renderDistance rejects more than 32");
        assertEquals(64, ClientGameTestOptions.GALLERY_VISIBLE_DISTANCE_CHUNKS);
        assertTrue(ClientGameTestOptions.GALLERY_VISIBLE_DISTANCE_CHUNKS > vanilla);
    }
}
