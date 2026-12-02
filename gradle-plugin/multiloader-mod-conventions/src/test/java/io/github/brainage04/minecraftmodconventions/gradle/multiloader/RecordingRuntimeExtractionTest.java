package io.github.brainage04.minecraftmodconventions.gradle.multiloader;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Gradle snippet of the README's "Recording on NeoForge" section extracts exactly the sources the list names. */
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class RecordingRuntimeExtractionTest {
    private static final String README = "../../README.md";
    private static final String HEADING = "### Recording on NeoForge";
    private static final String FENCE = "```";
    private static final String LIST = "neoforge-recording-runtime.txt";

    @TempDir
    Path projectDir;

    @Test
    void theSnippetExtractsTheListedSourcesOnly() throws IOException {
        String readme = Files.readString(Path.of(README));
        int heading = readme.indexOf(HEADING);
        assertTrue(heading >= 0, "the README has the section");
        int open = readme.indexOf(FENCE + "groovy\n", heading) + (FENCE + "groovy\n").length();
        String snippet = readme.substring(open, readme.indexOf(FENCE, open));

        Path repository = Files.createDirectories(projectDir.resolve("repository"));
        try (OutputStream file = Files.newOutputStream(repository.resolve("minecraftmodconventions-9.9.9-sources.jar"));
                ZipOutputStream jar = new ZipOutputStream(file)) {
            entry(jar, LIST, "p/Listed.java\np/q/AlsoListed.java\n");
            entry(jar, "p/Listed.java", "package p;\nclass Listed {}\n");
            entry(jar, "p/q/AlsoListed.java", "package p.q;\nclass AlsoListed {}\n");
            entry(jar, "p/FabricOnly.java", "package p;\nclass FabricOnly {}\n");
        }
        Files.writeString(projectDir.resolve("settings.gradle"), "rootProject.name = 'fixture'\n");
        Files.writeString(projectDir.resolve("gradle.properties"), "minecraftmodconventions_version=9.9.9\n");
        Files.writeString(projectDir.resolve("build.gradle"), """
                plugins {
                    id 'java'
                }

                repositories {
                    flatDir { dirs 'repository' }
                }

                sourceSets {
                    gametest
                }

                """ + snippet);

        BuildResult result = GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withArguments("extractRecordingRuntime")
                .build();

        Path out = projectDir.resolve("build/generated/recordingRuntime/java");
        assertEquals(TaskOutcome.SUCCESS, result.task(":extractRecordingRuntime").getOutcome(), result.getOutput());
        assertTrue(Files.exists(out.resolve("p/Listed.java")));
        assertTrue(Files.exists(out.resolve("p/q/AlsoListed.java")));
        assertFalse(Files.exists(out.resolve("p/FabricOnly.java")), "a source the list leaves out is not extracted");
        assertFalse(Files.exists(out.resolve(LIST)), "the list itself is not extracted");
    }

    private static void entry(ZipOutputStream jar, String name, String content) throws IOException {
        jar.putNextEntry(new ZipEntry(name));
        jar.write(content.getBytes(StandardCharsets.UTF_8));
        jar.closeEntry();
    }
}
