package io.github.brainage04.minecraftmodconventions.gradle.production;

import org.gradle.process.ProcessForkOptions;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class ClientLaunchEnvironment {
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

    static void useX11(Map<String, ? super String> environment, String osName) {
        if (!osName.toLowerCase(Locale.ROOT).contains("linux")) {
            return;
        }
        environment.remove("WAYLAND_DISPLAY");
        environment.put("SDL_VIDEO_DRIVER", "x11");
    }
}
