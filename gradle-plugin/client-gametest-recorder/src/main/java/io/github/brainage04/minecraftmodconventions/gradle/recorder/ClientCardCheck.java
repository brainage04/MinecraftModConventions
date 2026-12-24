package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import io.github.brainage04.minecraftmodconventions.gradle.production.ClientLaunchEnvironment;
import org.gradle.api.GradleException;
import org.gradle.api.Task;
import org.gradle.api.provider.Provider;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Fails a client GameTest run that should draw on the graphics card and did not. */
public final class ClientCardCheck {
    private ClientCardCheck() {
    }

    public static void install(Task task, Provider<File> runDirectory) {
        if (!ClientLaunchEnvironment.drawsOnCard()) {
            return;
        }
        task.doFirst("requireGraphicsCard", _ -> ClientLaunchEnvironment.requireRenderDevice());
        task.doLast("requirePictureFromCard", running -> {
            Path log = runDirectory.get().toPath().resolve("logs/latest.log");
            String failure = failure(read(log));
            if (failure != null) {
                throw new GradleException(running.getPath() + ": the graphics card did not draw the client's picture: "
                        + failure + ". See " + log + ".");
            }
        });
    }

    static String failure(String log) {
        return ClientGpuCapture.rendererFailure(ClientGpuCapture.rendererIn(log), false, "");
    }

    private static String read(Path log) {
        try {
            return Files.readString(log, StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot read the client's log " + log, failure);
        }
    }
}
