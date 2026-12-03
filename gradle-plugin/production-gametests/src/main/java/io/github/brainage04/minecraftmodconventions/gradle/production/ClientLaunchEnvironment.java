package io.github.brainage04.minecraftmodconventions.gradle.production;

import org.gradle.api.GradleException;
import org.gradle.process.ProcessForkOptions;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The display environment of every automated client launch (GameTests and recordings). Since 26.3 the client opens
 * its window through SDL3, which prefers Wayland whenever {@code WAYLAND_DISPLAY} is set: launched from a desktop
 * session, a client meant for Xvfb (or the recorder's display) would open on the desktop instead. On Linux such a
 * launch therefore uses SDL's X11 driver on {@code DISPLAY}, which Xvfb, the recorder and XWayland all provide. Other
 * systems have no X11 driver and are left alone.
 */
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

    /**
     * A production client runs on a private X server that {@code xvfb-run -a} starts for it, whatever {@code DISPLAY}
     * the build inherited, so a missing {@code xvfb-run} fails the task with the way out instead of a launch error.
     * Other systems have no X server to start and are left alone.
     */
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
