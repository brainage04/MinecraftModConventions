package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import io.github.brainage04.minecraftmodconventions.gradle.production.ClientGameTestOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

final class RecordingRendererTest {
    @TempDir
    Path project;

    @Test
    void midnightRolloverKeepsTheLaunchingClientsDeviceAndDriver() throws Exception {
        final String metadata = this.record("""
                echo 'Using graphics device: NVIDIA GeForce GTX 1060 (NVIDIA)' | tee run/logs/latest.log
                echo 'Created window using SDL video driver: offscreen' | tee -a run/logs/latest.log
                gzip -c run/logs/latest.log > run/logs/2026-12-26-1.log.gz
                echo '[00:01:00] Stopping!' > run/logs/latest.log
                """);
        assertTrue(metadata.contains("\"glRenderer\": \"NVIDIA GeForce GTX 1060\""), metadata);
        assertTrue(metadata.contains("\"sdlVideoDriver\": \"offscreen\""), metadata);
    }

    @Test
    void aClientThatNamesNoDeviceCannotBorrowThePreviousRunsCard() throws Exception {
        final String metadata = this.record("echo 'No graphics device reported'");
        assertTrue(metadata.contains("the client named no graphics device"), metadata);
    }

    private String record(final String client) throws Exception {
        Files.writeString(this.project.resolve("settings.gradle"), "");
        Files.writeString(this.project.resolve("build.gradle"), """
                buildscript { dependencies { classpath files(uri('%s'), uri('%s')) } }
                tasks.register('take', io.github.brainage04.minecraftmodconventions.gradle.recorder.RecordClientGameTestTask) {
                    projectDirectory = layout.projectDirectory
                    runDirectory = layout.projectDirectory.dir('run')
                    recordingDisplay = 'offscreen'
                    expectedRenderer = ''
                    recordingAudioDeviceProjectProperty = 'audioDevice'
                    runTaskName = 'runClientGameTest'
                }
                """.formatted(RecordClientGameTestTask.class.getProtectionDomain().getCodeSource().getLocation(),
                        ClientGameTestOptions.class.getProtectionDomain().getCodeSource().getLocation()));
        Files.writeString(Files.createDirectories(this.project.resolve("run/logs")).resolve("latest.log"),
                "Using graphics device: Previous card\n");
        this.command("gradlew", client);
        this.command("ffmpeg", "exit 0");
        this.command("ffprobe", "exit 1");
        this.command("git", "echo fixture");
        final ProcessBuilder build = new ProcessBuilder("../../gradlew", "-p", this.project.toString(),
                "--no-daemon", "--offline", "take").redirectErrorStream(true);
        build.environment().keySet().removeIf(key -> key.startsWith("GTR_RECORDING_"));
        build.environment().put("PATH", this.project + ":" + System.getenv("PATH"));
        final Process process = build.start();
        final String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();
        assertTrue(output.contains("Recording metadata saved:"), output);
        try (final Stream<Path> files = Files.list(this.project.resolve("build/recordings"))) {
            return Files.readString(files.filter(path -> path.toString().endsWith(".json")).findFirst().orElseThrow());
        }
    }

    private void command(final String name, final String body) throws IOException {
        Files.writeString(this.project.resolve(name), "#!/bin/sh\nset -e\n" + body + "\n").toFile().setExecutable(true);
    }
}
