package io.github.brainage04.minecraftmodconventions.gradle.production;

import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientLaunchEnvironmentTest {
    @TempDir
    Path bin;

    @Test
    void aProductionClientNeedsXvfbRunOnThePathOnLinux() throws IOException {
        String path = bin + File.pathSeparator + "/nonexistent";

        GradleException missing = assertThrows(GradleException.class,
                () -> ClientLaunchEnvironment.requireXvfbRun("Linux", path));
        assertTrue(missing.getMessage().contains("xvfb-run"), missing.getMessage());
        assertTrue(missing.getMessage().contains("clientUseXvfb"), missing.getMessage());
        assertThrows(GradleException.class, () -> ClientLaunchEnvironment.requireXvfbRun("Linux", null));

        Path xvfbRun = Files.createFile(bin.resolve("xvfb-run"));
        assertTrue(xvfbRun.toFile().setExecutable(true));
        assertDoesNotThrow(() -> ClientLaunchEnvironment.requireXvfbRun("Linux", path));
        assertDoesNotThrow(() -> ClientLaunchEnvironment.requireXvfbRun("Mac OS X", null));
    }

    @Test
    void aTestClientDrawsOnTheCardUnlessItsCallerNamesASoftwarePictureOrARecorderRunsIt() {
        assertTrue(ClientLaunchEnvironment.drawsOnCard(Map.of("DISPLAY", ":0"), "Linux"));
        assertFalse(ClientLaunchEnvironment.drawsOnCard(Map.of("GTR_CLIENT_PICTURE", "software"), "Linux"));
        assertFalse(ClientLaunchEnvironment.drawsOnCard(Map.of("GTR_RECORDING_MANAGED_XVFB", "true"), "Linux"));
        assertFalse(ClientLaunchEnvironment.drawsOnCard(Map.of(), "Windows 11"));

        GradleException unknown = assertThrows(GradleException.class,
                () -> ClientLaunchEnvironment.drawsOnCard(Map.of("GTR_CLIENT_PICTURE", "llvmpipe"), "Linux"));
        assertTrue(unknown.getMessage().contains("llvmpipe"), unknown.getMessage());
    }

    @Test
    void aMachineWithoutACardIsRefused() throws IOException {
        for (Path devices : new Path[] {bin, bin.resolve("missing")}) {
            GradleException refused = assertThrows(GradleException.class,
                    () -> ClientLaunchEnvironment.requireRenderDevice(devices));
            assertTrue(refused.getMessage().contains("GTR_CLIENT_PICTURE=software"), refused.getMessage());
        }
        Files.createFile(bin.resolve("renderD128"));
        assertDoesNotThrow(() -> ClientLaunchEnvironment.requireRenderDevice(bin));
    }

    @Test
    void onLinuxALaunchFromAWaylandSessionUsesX11OnItsDisplay() {
        Map<String, String> environment = new HashMap<>(Map.of(
                "DISPLAY", ":90", "WAYLAND_DISPLAY", "wayland-0", "SDL_VIDEO_DRIVER", "wayland"));

        ClientLaunchEnvironment.selectVideoDriver(environment, "Linux");

        assertEquals(Map.of("DISPLAY", ":90", "SDL_VIDEO_DRIVER", "x11"), environment);
    }

    @Test
    void onLinuxAnOffscreenRecordingDropsEveryDisplayAndUsesSdlOffscreen() {
        Map<String, String> environment = new HashMap<>(Map.of(
                "DISPLAY", ":0", "WAYLAND_DISPLAY", "wayland-0", "SDL_VIDEO_DRIVER", "wayland",
                "GTR_RECORDING_DISPLAY", "offscreen"));

        ClientLaunchEnvironment.selectVideoDriver(environment, "Linux");

        assertEquals(Map.of("GTR_RECORDING_DISPLAY", "offscreen", "SDL_VIDEO_DRIVER", "offscreen"), environment);
    }

    @Test
    void otherSystemsHaveNoX11DriverAndKeepTheirEnvironment() {
        for (String os : new String[] {"Windows 11", "Mac OS X"}) {
            Map<String, String> environment = new HashMap<>(Map.of("WAYLAND_DISPLAY", "wayland-0"));

            ClientLaunchEnvironment.selectVideoDriver(environment, os);

            assertEquals(Map.of("WAYLAND_DISPLAY", "wayland-0"), environment, os);
        }
    }
}
