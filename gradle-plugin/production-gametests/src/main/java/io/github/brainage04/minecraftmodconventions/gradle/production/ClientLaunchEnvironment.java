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
    private static final String XVFB_RUN = "xvfb-run";

    private ClientLaunchEnvironment() {
    }

    public static void useX11(ProcessForkOptions launch) {
        Map<String, Object> environment = new HashMap<>(launch.getEnvironment());
        useX11(environment);
        launch.setEnvironment(environment);
    }

    public static void useX11(Map<String, ? super String> environment) {
        useX11(environment, System.getProperty("os.name", ""));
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

    static void useX11(Map<String, ? super String> environment, String osName) {
        if (!osName.toLowerCase(Locale.ROOT).contains("linux")) {
            return;
        }
        environment.remove("WAYLAND_DISPLAY");
        environment.put("SDL_VIDEO_DRIVER", "x11");
    }
}
