package io.github.brainage04.minecraftmodconventions.gradle.production;

import org.gradle.api.GradleException;
import org.gradle.process.ProcessForkOptions;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class ClientLaunchEnvironment {
    public static final String RECORDING_DISPLAY_ENV = "GTR_RECORDING_DISPLAY";
    public static final String OFFSCREEN = "offscreen";
    /**
     * Java's second compiler takes longer than a client GameTest gains from its faster code: 10 runs of SimpleTPA's took
     * 300 seconds of processor time with it and 231 without, in the same time on the clock.
     */
    public static final String FIRST_COMPILER_ONLY = "-XX:TieredStopAtLevel=1";
    private static final String XVFB_RUN = "xvfb-run";

    private ClientLaunchEnvironment() {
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
