package io.github.brainage04.minecraftmodconventions.gradle.production;

import org.gradle.api.GradleException;
import org.gradle.api.provider.Provider;
import org.gradle.api.provider.ProviderFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

public final class ClientGameTestOptions {
    public static final String RECORDER_AUDIO_DEVICE_ENV = "GTR_RECORDING_AUDIO_DEVICE";
    public static final String RECORDING_SIGNAL_ENV = "CLIENT_GAMETEST_RECORDING_START_SIGNAL";
    public static final String RECORDER_SCREEN_ENV = "GTR_RECORDING_XVFB_SCREEN";
    public static final String DEFAULT_RECORDER_SCREEN = "1920x1080x24";
    public static final String CAPTURE_FPS_ENV = "GTR_RECORDING_FPS";
    public static final int DEFAULT_CAPTURE_FPS = 60;
    public static final int MAX_VIRTUAL_DISPLAY_FPS = 30;
    static final int UNLIMITED_FRAME_CAP = 260;
    public static final String SHOWCASE_GUI_SCALE = "3";
    public static final String TEST_GUI_SCALE = "2";
    public static final String OPTIONS_VERSION = "5023";
    public static final int GALLERY_VANILLA_DISTANCE_CHUNKS = 32;
    public static final int GALLERY_SIMULATION_DISTANCE_CHUNKS = 8;
    public static final String GALLERY_CHAT_WIDTH = "1.0";
    public static final String GALLERY_BIOME_BLEND_RADIUS = "2";
    public static final String GALLERY_MIPMAP_LEVELS = "4";
    public static final String GALLERY_ENTITY_DISTANCE_SCALING = "1.0";
    private static final List<String> SOUND_CATEGORIES = List.of(
            "master", "music", "record", "weather", "block", "hostile", "neutral", "player", "ambient", "voice", "ui"
    );

    public enum Profile {
        TEST,
        SHOWCASE;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Profile named(String id) {
            for (Profile profile : values()) {
                if (profile.id().equals(id)) {
                    return profile;
                }
            }
            throw new GradleException("Unknown client options profile '" + id + "'; expected test or showcase.");
        }
    }

    private ClientGameTestOptions() {
    }

    public static Provider<Boolean> recording(ProviderFactory providers) {
        return providers.environmentVariable(RECORDING_SIGNAL_ENV)
                .map(signal -> !signal.isBlank())
                .orElse(false);
    }

    public static Provider<String> profile(Provider<Boolean> recording, Provider<String> recorderSoundDevice) {
        return recording.zip(recorderSoundDevice, ClientGameTestOptions::profileId);
    }

    public static String profileId(boolean recording, String recorderSoundDevice) {
        return recording || !recorderSoundDevice.isBlank() ? Profile.SHOWCASE.id() : Profile.TEST.id();
    }

    public static Provider<String> recorderScreen(ProviderFactory providers) {
        return providers.environmentVariable(RECORDER_SCREEN_ENV)
                .filter(screen -> !screen.isBlank())
                .orElse(DEFAULT_RECORDER_SCREEN);
    }

    public static Provider<String> captureFrameRate(ProviderFactory providers) {
        return providers.environmentVariable(CAPTURE_FPS_ENV).orElse("");
    }

    public static int captureFrameRate(boolean gpuRendering, String rate) {
        if (!gpuRendering) {
            return MAX_VIRTUAL_DISPLAY_FPS;
        }
        return rate.isBlank() ? DEFAULT_CAPTURE_FPS : parseCaptureFrameRate(rate);
    }

    /** The rate of a recording. A film has at least {@value #DEFAULT_CAPTURE_FPS} frames a second (R23). */
    public static int recordingFrameRate(String rate) {
        if (rate == null || rate.isBlank()) {
            return DEFAULT_CAPTURE_FPS;
        }
        int parsed = parseCaptureFrameRate(rate);
        if (parsed < DEFAULT_CAPTURE_FPS) {
            throw new GradleException(CAPTURE_FPS_ENV + "=" + rate + " is below the " + DEFAULT_CAPTURE_FPS
                    + " frames a second that a recording needs. The client was not started.");
        }
        return parsed;
    }

    static int parseCaptureFrameRate(String rate) {
        int parsed;
        try {
            parsed = Integer.parseInt(rate.strip());
        } catch (NumberFormatException exception) {
            parsed = 0;
        }
        if (parsed <= 0) {
            throw new GradleException("Expected " + CAPTURE_FPS_ENV + " to be a positive whole number, not " + rate);
        }
        return parsed;
    }

    public static int frameCap(boolean gpuRendering, int captureFrameRate) {
        return gpuRendering ? Math.min(UNLIMITED_FRAME_CAP, captureFrameRate) : MAX_VIRTUAL_DISPLAY_FPS;
    }

    static String[] windowOfScreen(String screen) {
        String[] parts = screen.split("x");
        if (parts.length < 2 || !parts[0].matches("[1-9][0-9]*") || !parts[1].matches("[1-9][0-9]*")) {
            throw new GradleException("Expected " + RECORDER_SCREEN_ENV + " to look like 1920x1080x24, not " + screen);
        }
        return new String[] {parts[0], parts[1]};
    }

    public static Map<String, String> galleryOptions(String recorderScreen, boolean gpuRendering, int captureFrameRate) {
        Map<String, String> options = options(
                Profile.SHOWCASE, "", true, recorderScreen, gpuRendering, captureFrameRate);
        // Options.renderDistance accepts 2..32 on a client with 1 GB of heap; options.txt with a value outside that
        // range logs an error and leaves the default of 12 (Options.java:1503-1508, 1719-1722 in the 26.3 sources).
        options.put("renderDistance", Integer.toString(GALLERY_VANILLA_DISTANCE_CHUNKS));
        options.put("simulationDistance", Integer.toString(GALLERY_SIMULATION_DISTANCE_CHUNKS));
        options.put("renderClouds", "\"true\"");
        options.put("biomeBlendRadius", GALLERY_BIOME_BLEND_RADIUS);
        options.put("entityDistanceScaling", GALLERY_ENTITY_DISTANCE_SCALING);
        options.put("mipmapLevels", GALLERY_MIPMAP_LEVELS);
        options.put("chatWidth", GALLERY_CHAT_WIDTH);
        options.put("showSubtitles", "false");
        // Voxy requires OpenGL and Distant Horizons draws with it on 26.3, and a Vulkan run would not be comparable.
        options.put("preferredGraphicsBackend", "\"opengl\"");
        return options;
    }

    public static Map<String, String> options(
            Profile profile,
            String soundDevice,
            boolean joinedFirstServer,
            String recorderScreen,
            boolean gpuRendering,
            int captureFrameRate
    ) {
        boolean showcase = profile == Profile.SHOWCASE;
        String[] window = showcase ? windowOfScreen(recorderScreen) : new String[] {"854", "480"};
        Map<String, String> options = new LinkedHashMap<>();
        options.put("version", OPTIONS_VERSION);
        options.put("lang", "en_us");
        options.put("fullscreen", "false");
        options.put("overrideWidth", window[0]);
        options.put("overrideHeight", window[1]);
        options.put("guiScale", showcase ? SHOWCASE_GUI_SCALE : TEST_GUI_SCALE);
        options.put("renderDistance", showcase ? "12" : "5");
        options.put("simulationDistance", "5");
        options.put("maxFps", Integer.toString(frameCap(gpuRendering, captureFrameRate)));
        options.put("enableVsync", "false");
        options.put("inactivityFpsLimit", "\"minimized\"");
        options.put("graphicsPreset", showcase ? "\"fancy\"" : "\"fast\"");
        options.put("ao", Boolean.toString(showcase));
        options.put("cutoutLeaves", Boolean.toString(showcase));
        options.put("entityShadows", Boolean.toString(showcase));
        options.put("improvedTransparency", "false");
        options.put("renderClouds", "\"false\"");
        options.put("particles", showcase ? "0" : "2");
        options.put("biomeBlendRadius", "0");
        options.put("chunkSectionFadeInTime", "0.0");
        options.put("entityDistanceScaling", "0.5");
        options.put("mipmapLevels", "0");
        options.put("maxAnisotropyBit", "1");
        options.put("menuBackgroundBlurriness", "0");
        options.put("prioritizeChunkUpdates", "0");
        options.put("weatherRadius", "5");
        options.put("attackIndicator", showcase ? "2" : "1");
        options.put("showSubtitles", Boolean.toString(showcase));
        options.put("soundDevice", "\"" + (showcase ? soundDevice : "") + "\"");
        for (String category : SOUND_CATEGORIES) {
            options.put("soundCategory_" + category, showcase ? showcaseVolume(category) : "0.0");
        }
        options.put("narrator", "0");
        options.put("narratorHotkey", "false");
        options.put("tutorialStep", "none");
        options.put("onboardAccessibility", "false");
        options.put("joinedFirstServer", Boolean.toString(joinedFirstServer));
        options.put("skipMultiplayerWarning", "true");
        options.put("realmsNotifications", "false");
        options.put("telemetryOptInExtra", "false");
        options.put("musicToast", "\"never\"");
        options.put("hideSplashTexts", "true");
        options.put("showAutosaveIndicator", "false");
        options.put("pauseOnLostFocus", "false");
        options.put("autoJump", "false");
        options.put("toggleSprint", "false");
        options.put("toggleCrouch", "false");
        return options;
    }

    public static void write(
            Path file,
            Profile profile,
            String soundDevice,
            boolean joinedFirstServer,
            String recorderScreen,
            boolean gpuRendering,
            int captureFrameRate
    ) {
        String contents = options(profile, soundDevice, joinedFirstServer, recorderScreen, gpuRendering, captureFrameRate)
                .entrySet().stream()
                .map(entry -> entry.getKey() + ":" + entry.getValue())
                .collect(Collectors.joining("\n", "", "\n"));
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, contents, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException("Failed to write client GameTest options: " + file, exception);
        }
    }

    private static String showcaseVolume(String category) {
        return switch (category) {
            case "master" -> "0.7";
            case "music" -> "0.0";
            default -> "1.0";
        };
    }
}
