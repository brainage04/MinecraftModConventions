package io.github.brainage04.minecraftmodconventions.gradle.production;

import org.gradle.api.GradleException;
import org.gradle.process.ProcessForkOptions;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class ClientLaunchEnvironment {
    public static final String RECORDING_DISPLAY_ENV = "GTR_RECORDING_DISPLAY";
    public static final String OFFSCREEN = "offscreen";
    /** Names what draws the picture of a client GameTest: unset for the graphics card, or {@link #SOFTWARE_PICTURE}. */
    public static final String PICTURE_ENV = "GTR_CLIENT_PICTURE";
    public static final String SOFTWARE_PICTURE = "software";
    public static final String MANAGED_DISPLAY_ENV = "GTR_RECORDING_MANAGED_XVFB";
    private static final Path RENDER_DEVICES = Path.of("/dev/dri");
    private static final String XVFB_RUN = "xvfb-run";

    private ClientLaunchEnvironment() {
    }

    /** Whether the caller asked for a picture drawn by the processor. GitHub's machines, which have no card, do. */
    public static boolean softwarePicture(String requested) {
        if (requested == null || requested.isBlank()) {
            return false;
        }
        if (requested.strip().equals(SOFTWARE_PICTURE)) {
            return true;
        }
        throw new GradleException(PICTURE_ENV + " is '" + requested + "'. Set it to " + SOFTWARE_PICTURE
                + " for a machine without a graphics card, or leave it unset to draw on the card.");
    }

    /** Whether a GameTest client of this build draws on the card, on no display. */
    public static boolean drawsOnCard() {
        return drawsOnCard(System.getenv(), System.getProperty("os.name", ""));
    }

    static boolean drawsOnCard(Map<String, String> environment, String osName) {
        return osName.toLowerCase(Locale.ROOT).contains("linux")
                && !Boolean.parseBoolean(environment.get(MANAGED_DISPLAY_ENV))
                && !softwarePicture(environment.get(PICTURE_ENV));
    }

    /** Points a GameTest client at the card, unless a recorder runs it or its caller asked for a software picture. */
    public static void selectTestPicture(ProcessForkOptions launch) {
        Map<String, Object> environment = new HashMap<>(launch.getEnvironment());
        if (drawsOnCard()) {
            environment.put(RECORDING_DISPLAY_ENV, OFFSCREEN);
            environment.remove("LIBGL_ALWAYS_SOFTWARE");
        }
        selectVideoDriver(environment);
        launch.setEnvironment(environment);
    }

    /** The OpenAL driver of a test client: the caller's {@code ALSOFT_DRIVERS}, else the silent one, which needs no device. */
    public static String testAudioDriver() {
        String requested = System.getenv("ALSOFT_DRIVERS");
        return requested == null || requested.isBlank() ? "null" : requested;
    }

    public static void requireRenderDevice() {
        requireRenderDevice(RENDER_DEVICES);
    }

    static void requireRenderDevice(Path devices) {
        try (DirectoryStream<Path> found = Files.newDirectoryStream(devices, "renderD*")) {
            if (found.iterator().hasNext()) {
                return;
            }
        } catch (NoSuchFileException | NotDirectoryException noGraphicsDriver) {
            // Refused below, like an empty directory.
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        throw new GradleException("Client GameTests draw on the graphics card, and this machine has none (no renderD* in "
                + devices + "). Run them on a machine with a card. Only a machine that never has one, such as GitHub's, "
                + "sets " + PICTURE_ENV + "=" + SOFTWARE_PICTURE + ".");
    }

    public static void selectVideoDriver(ProcessForkOptions launch) {
        Map<String, Object> environment = new HashMap<>(launch.getEnvironment());
        selectVideoDriver(environment);
        launch.setEnvironment(environment);
    }

    public static void selectVideoDriver(Map<String, ? super String> environment) {
        selectVideoDriver(environment, System.getProperty("os.name", ""));
    }

    public static void requireXvfbRun() {
        requireXvfbRun(System.getProperty("os.name", ""), System.getenv("PATH"));
    }

    static void requireXvfbRun(String osName, String path) {
        if (!osName.toLowerCase(Locale.ROOT).contains("linux")) {
            return;
        }
        if (path != null) {
            for (String directory : path.split(File.pathSeparator)) {
                if (!directory.isEmpty() && Files.isExecutable(Path.of(directory, XVFB_RUN))) {
                    return;
                }
            }
        }
        throw new GradleException("The production client runs on a private X server and needs " + XVFB_RUN
                + " on the PATH. Install Xvfb (the xvfb package on Debian and Ubuntu, xorg-x11-server-Xvfb on Fedora), "
                + "or set productionGameTests { clientUseXvfb = false } to run on a display you provide.");
    }

    static void selectVideoDriver(Map<String, ? super String> environment, String osName) {
        if (!osName.toLowerCase(Locale.ROOT).contains("linux")) {
            return;
        }
        environment.remove("WAYLAND_DISPLAY");
        if (OFFSCREEN.equals(environment.get(RECORDING_DISPLAY_ENV))) {
            environment.remove("DISPLAY");
            environment.put("SDL_VIDEO_DRIVER", OFFSCREEN);
        } else {
            environment.put("SDL_VIDEO_DRIVER", "x11");
        }
    }
}
