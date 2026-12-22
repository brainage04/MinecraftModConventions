package io.github.brainage04.minecraftmodconventions.gradle.multiloader;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Java the conventions generate into a mod must pass the style checks the same conventions enforce on it: a mod
 * that applies them has no way to edit a generated source.
 */
class GeneratedSourcesStyleTest {
    @TempDir
    Path projectDir;

    private static final Path REPO_ROOT = Path.of("..", "..").toAbsolutePath().normalize();

    @Test
    void theGeneratedProductionGameTestTickerPassesTheStyleChecks() throws IOException {
        writeFixture("""
                def ticker = tasks.register('generateProductionGameTestTicker',
                        io.github.brainage04.minecraftmodconventions.gradle.multiloader.GenerateProductionGameTestTickerTask) {
                    modId = 'fixture'
                    outputDirectory = layout.buildDirectory.dir('generated/gametest-java')
                }
                sourceSets.gametest.java.srcDir(ticker.flatMap { it.outputDirectory })
                """);

        BuildResult result = checkstyleGametest();

        assertEquals(TaskOutcome.SUCCESS, result.task(":checkstyleGametest").getOutcome(), result.getOutput());
        assertTrue(Files.exists(projectDir.resolve(
                "build/generated/gametest-java/io/github/brainage04/minecraftmodconventions/neoforge/gametest/"
                        + "ProductionGameTestTicker.java")), "the generator ran and Checkstyle read its output");
    }

    @Test
    void theGeneratedServerGameTestsPassTheStyleChecks() throws IOException {
        writeFixture("""
                ['fabric': false, 'neoforge': true].each { loader, isNeoForge ->
                    def wiring = tasks.register("generate${loader}Tests",
                            io.github.brainage04.minecraftmodconventions.gradle.multiloader.GenerateSharedGameTestsTask) {
                        sources.from('SharedTests.java')
                        modId = 'fixture'
                        modPackage = "fixture.$loader"
                        neoForge = isNeoForge
                        javaDirectory = layout.buildDirectory.dir("generated/$loader/java")
                        resourcesDirectory = layout.buildDirectory.dir("generated/$loader/resources")
                    }
                    sourceSets.gametest.java.srcDir(wiring.flatMap { it.javaDirectory })
                }
                """);
        Files.writeString(projectDir.resolve("SharedTests.java"), """
                package fixture;
                class SharedTests {
                    @ServerGameTest public static void first(GameTestHelper helper) {}
                    @ServerGameTest(maxTicks = 100) public static void second(GameTestHelper helper) {}
                }
                """);

        BuildResult result = checkstyleGametest();

        assertEquals(TaskOutcome.SUCCESS, result.task(":checkstyleGametest").getOutcome(), result.getOutput());
        assertTrue(Files.exists(projectDir.resolve(
                "build/generated/neoforge/java/fixture/neoforge/gametest/NeoForgeServerGameTests.java")));
    }

    /** A consumer's NeoForge build extracts these sources into its {@code gametest} source set (README, "Recording on NeoForge"). */
    @Test
    void theExtractedNeoForgeRecordingSourcesPassTheStyleChecks() throws IOException {
        List<String> listed = Files.readAllLines(REPO_ROOT.resolve("src/main/resources/neoforge-recording-runtime.txt"))
                .stream().filter(line -> !line.isBlank()).toList();
        for (String source : listed) {
            Path target = projectDir.resolve("extracted").resolve(source);
            Files.createDirectories(target.getParent());
            Files.copy(REPO_ROOT.resolve("src/main/java").resolve(source), target);
        }
        writeFixture("sourceSets.gametest.java.srcDir('extracted')\n");

        BuildResult result = checkstyleGametest();

        assertEquals(TaskOutcome.SUCCESS, result.task(":checkstyleGametest").getOutcome(), result.getOutput());
    }

    private void writeFixture(String sources) throws IOException {
        Files.writeString(projectDir.resolve("settings.gradle"), "rootProject.name = 'fixture'\n");
        Files.writeString(projectDir.resolve("build.gradle"), """
                plugins {
                    id 'java'
                    id 'io.github.brainage04.java-quality-conventions'
                }

                repositories {
                    mavenCentral()
                }

                sourceSets {
                    gametest
                }

                tasks.named('checkstyleGametest') {
                    classpath = files()
                }
                """ + sources);
    }

    private BuildResult checkstyleGametest() {
        return GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withPluginClasspath()
                .withArguments("checkstyleGametest")
                .build();
    }
}
