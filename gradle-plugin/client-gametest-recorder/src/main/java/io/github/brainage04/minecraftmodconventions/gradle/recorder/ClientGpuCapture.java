package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import io.github.brainage04.minecraftmodconventions.gradle.production.ClientLaunchEnvironment;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ClientGpuCapture {
    static final String DISPLAY_ENV = ClientLaunchEnvironment.RECORDING_DISPLAY_ENV;
    static final String DISPLAY_PROPERTY = "recordingDisplay";
    static final String DISPLAY_FILE = "/etc/gametest-recording-display";
    static final String DISPLAY_FILE_ENV = "GTR_RECORDING_DISPLAY_FILE";

    private static final List<String> SOFTWARE_VALUES = List.of("", "false", "no", "off", "disabled");

    private static final Pattern GPU_LINE = Pattern.compile(
            "(?im)^.*?Using graphics device\\s*:\\s*(.+?)\\s*(?:\\([^)]*\\))?\\s*$");
    private static final Pattern RENDERER_LINE = Pattern.compile(
            "(?im)^.*?(?:OpenGL renderer string|Backend renderer|GL_RENDERER)\\s*[:=]\\s*(.+?)\\s*$");
    private static final Pattern SDL_DRIVER_LINE = Pattern.compile(
            "(?im)^.*?Created window using SDL video driver\\s*[: ]\\s*(\\S+)");
    private static final Pattern DIMENSIONS = Pattern.compile("(?m)^\\s*dimensions:\\s*([0-9]+x[0-9]+) pixels");
    private static final Pattern ROOT_DEPTH = Pattern.compile("(?m)^\\s*depth of root window:\\s*([0-9]+)");
    private static final Pattern SOFTWARE_RENDERER = Pattern.compile(
            "(?i)llvmpipe|lavapipe|mesa offscreen|softpipe|swrast|swiftshader|software rasterizer|microsoft basic render");

    private ClientGpuCapture() {
    }

    static String resolveDisplay(
            String propertyValue,
            String environmentValue,
            HostDisplay hostDisplay) {
        if (propertyValue != null) {
            return propertyValue.strip();
        }
        if (environmentValue != null) {
            return environmentValue.strip();
        }
        if (hostDisplay != null && !hostDisplay.display().isEmpty()) {
            return hostDisplay.display().strip();
        }
        return ClientLaunchEnvironment.OFFSCREEN;
    }

    record HostDisplay(String display, String expectedRenderer) {
        static final HostDisplay NONE = new HostDisplay("", "");
    }

    static HostDisplay readHostFile(File file) {
        if (file == null || !file.isFile()) {
            return HostDisplay.NONE;
        }
        try {
            for (String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                String value = line.strip();
                if (value.isEmpty() || value.startsWith("#")) {
                    continue;
                }
                String[] tokens = value.split("\\s+", 2);
                return new HostDisplay(tokens[0], tokens.length > 1 ? tokens[1].strip() : "");
            }
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot read the recording display from " + file, exception);
        }
        return HostDisplay.NONE;
    }

    static String displayInHostFile(File file) {
        return readHostFile(file).display();
    }

    static String rendererFailure(String glRenderer, boolean softwareDevice, String expectedRenderer) {
        String renderer = glRenderer == null ? "" : glRenderer.strip();
        if (renderer.isEmpty()) {
            return "the client named no graphics device, so nothing proves it rendered on the card";
        }
        if (softwareDevice || isSoftwareRenderer(renderer)) {
            return "the client rendered with " + renderer + ", a software rasterizer";
        }
        String expected = expectedRenderer == null ? "" : expectedRenderer.strip();
        if (!expected.isEmpty() && !renderer.toLowerCase(Locale.ROOT).contains(expected.toLowerCase(Locale.ROOT))) {
            return "the client rendered with " + renderer + " instead of the " + expected
                    + " card this host records on";
        }
        return null;
    }

    static String display(String value) {
        String requested = value == null ? "" : value.strip();
        if (SOFTWARE_VALUES.contains(requested.toLowerCase(Locale.ROOT))) {
            return null;
        }
        if (requested.equalsIgnoreCase(ClientLaunchEnvironment.OFFSCREEN)) {
            return ClientLaunchEnvironment.OFFSCREEN;
        }
        String display = requested.startsWith(":") ? requested : ":" + requested;
        // X(7): ":1" is ":1.0". One spelling, so that two recordings on it share a lock.
        return display.endsWith(".0") ? display.substring(0, display.length() - 2) : display;
    }

    static final class GraphicsLog {
        private final Matcher device = GPU_LINE.matcher("");
        private final Matcher renderer = RENDERER_LINE.matcher("");
        private final Matcher driver = SDL_DRIVER_LINE.matcher("");
        private volatile String rendererLine = "";
        private volatile String driverLine = "";
        private boolean deviceNamed;

        void accept(final String line) {
            if (this.device.reset(line).find()) {
                this.deviceNamed = true;
                this.rendererLine = line;
            } else if (!this.deviceNamed && this.renderer.reset(line).find()) {
                this.rendererLine = line;
            }
            if (this.driver.reset(line).find()) {
                this.driverLine = line;
            }
        }

        String renderer() {
            return rendererIn(this.rendererLine);
        }

        String videoDriver() {
            return sdlVideoDriverIn(this.driverLine);
        }
    }

    static String rendererIn(String log) {
        String adapter = lastCapture(GPU_LINE, log);
        return adapter.isEmpty() ? lastCapture(RENDERER_LINE, log) : adapter;
    }

    static String sdlVideoDriverIn(String log) {
        return lastCapture(SDL_DRIVER_LINE, log);
    }

    static boolean isSoftwareRenderer(String renderer) {
        return renderer != null && SOFTWARE_RENDERER.matcher(renderer).find();
    }

    static String screen(String xdpyinfo) {
        Matcher dimensions = DIMENSIONS.matcher(xdpyinfo == null ? "" : xdpyinfo);
        Matcher depth = ROOT_DEPTH.matcher(xdpyinfo == null ? "" : xdpyinfo);
        return dimensions.find() && depth.find() ? dimensions.group(1) + "x" + depth.group(1) : "";
    }

    static boolean fits(String screen, String standard) {
        int[] size = size(screen);
        int[] wanted = size(standard);
        return size != null && wanted != null && size[0] >= wanted[0] && size[1] >= wanted[1];
    }

    private static int[] size(String screen) {
        String[] parts = screen == null ? new String[0] : screen.strip().split("x");
        if (parts.length < 2 || !parts[0].matches("[1-9][0-9]*") || !parts[1].matches("[1-9][0-9]*")) {
            return null;
        }
        return new int[] {Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
    }

    static int[] grabOffset(String screen, String standard, int[] window) {
        int[] display = size(screen);
        int[] expected = size(standard);
        if (display == null || expected == null) {
            throw new IllegalArgumentException(
                    "Cannot read the display size '" + screen + "' or the standard '" + standard + "'.");
        }
        if (window == null || window.length != 4) {
            throw new IllegalArgumentException(
                    "The client did not report its window position, so the capture cannot be placed on it.");
        }
        if (window[2] != expected[0] || window[3] != expected[1]) {
            throw new IllegalArgumentException("The client's window is " + window[2] + "x" + window[3]
                    + ", not the standard " + expected[0] + "x" + expected[1] + " every recording is captured at.");
        }
        if (window[0] < 0 || window[1] < 0
                || window[0] + window[2] > display[0] || window[1] + window[3] > display[1]) {
            throw new IllegalArgumentException("The client's window at +" + window[0] + "," + window[1] + " ("
                    + window[2] + "x" + window[3] + ") does not lie wholly on the " + display[0] + "x" + display[1]
                    + " recording display.");
        }
        return new int[] {window[0], window[1]};
    }

    static int[] windowRect(String text) {
        String[] parts = text == null ? new String[0] : text.strip().split("\\s+");
        if (parts.length != 4) {
            return null;
        }
        int[] rect = new int[4];
        for (int index = 0; index < rect.length; index++) {
            try {
                rect[index] = Integer.parseInt(parts[index]);
            } catch (NumberFormatException exception) {
                return null;
            }
        }
        return rect;
    }

    static Double presentedFps(Map<String, Object> evidence) {
        try {
            long frames = Long.parseLong(evidence.get("worldPresentedFrameCount").toString());
            long first = Long.parseLong(evidence.get("firstWorldPresentBeforeUs").toString());
            long last = Long.parseLong(evidence.get("lastWorldPresentBeforeUs").toString());
            if (frames < 2 || last <= first) {
                return null;
            }
            return roundToTwoDecimals((frames - 1) * 1_000_000.0 / (last - first));
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static String lastCapture(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text == null ? "" : text);
        String value = "";
        while (matcher.find()) {
            value = matcher.group(1).strip();
        }
        return value;
    }

    private static double roundToTwoDecimals(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
