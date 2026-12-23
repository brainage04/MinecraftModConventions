package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.gradle.api.GradleException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RealClockCallsTest {
    @TempDir
    Path work;

    private Path classes;

    @BeforeEach
    void compileInto() throws IOException {
        this.classes = Files.createDirectories(this.work.resolve("classes"));
        // The scan reads names only, so this stands in for the game's class.
        this.compile("net.minecraft.util.Util", """
                public static long getMillis() { return 0; }
                public static long getNanos() { return 0; }
                """);
    }

    @Test
    void callsReferencesAndStaticImportsAreFoundAndOtherClocksAreNot() throws IOException {
        this.compile("mod.Clicks", "long now() { return System.currentTimeMillis(); }");
        this.compile("mod.Limit", "java.util.function.LongSupplier clock = System::nanoTime;");
        this.compile("mod.DateHud", "Object now() { return java.time.ZonedDateTime.now(); }");
        this.compile("mod.Pages", "long now() { return net.minecraft.util.Util.getNanos(); }");
        this.compile("mod.Zone", "Object now() { return java.time.Clock.systemUTC().millis(); }");
        this.compile("mod.Source", "java.util.function.Supplier<java.time.Clock> clock = java.time.Clock::systemDefaultZone;");
        this.compile("mod.Animation", """
                // System.nanoTime() in a comment
                String name = "System.nanoTime";
                long now() { return net.minecraft.util.Util.getMillis(); }
                Object given(java.time.Clock clock) { return java.time.Instant.now(clock); }
                Object parsed() { return java.time.Instant.parse("2026-12-24T00:00:00Z"); }
                """);

        assertEquals(Set.of(
                "mod.Clicks calls System.currentTimeMillis",
                "mod.Limit calls System.nanoTime",
                "mod.DateHud calls ZonedDateTime.now",
                "mod.Pages calls Util.getNanos",
                "mod.Zone calls Clock.systemUTC",
                "mod.Source calls Clock.systemDefaultZone"), RealClockCalls.in(this.film(), List.of()));
    }

    @Test
    void aModThatReadsTheRealClockNeedsTheSettingAndAnyOtherModDoesNot() throws IOException {
        assertDoesNotThrow(() -> RealClockCalls.requirePace(null, this.film(), List.of()));
        this.compile("mod.Clicks", "long now() { return System.currentTimeMillis(); }");

        String message = assertThrows(GradleException.class, () -> RealClockCalls.requirePace(null, this.film(), List.of())).getMessage();

        assertTrue(message.contains("mod.Clicks calls System.currentTimeMillis"), message);
        assertTrue(message.contains("Set realPace in the clientGameTestRecorder block"), message);
        assertDoesNotThrow(() -> RealClockCalls.requirePace(true, this.film(), List.of()));
        assertDoesNotThrow(() -> RealClockCalls.requirePace(false, this.film(), List.of()));
    }

    @Test
    void ofTheGameTestsOnlyWhatAClientTestUsesCountsAndTheRecorderItselfNever() throws IOException {
        String read = "long now() { return System.nanoTime(); }";
        this.compile("net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest", "interface", "");
        String clientTest = "class implements net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest";
        this.compile("mod.Stage", read);
        this.compile("mod.FilmTest", clientTest, "static class Part { " + read + " }\nmod.Stage stage;\nObject part() { return new Part(); }\nObject stage() { return new mod.Stage(); }");
        this.compile("mod.ServerGameTests", read);
        this.compile("io.github.brainage04.minecraftmodconventions.GameCapture", clientTest, read);

        assertEquals(Set.of("mod.FilmTest$Part calls System.nanoTime", "mod.Stage calls System.nanoTime"), RealClockCalls.in(List.of(), this.film()));
    }

    private List<File> film() {
        return List.of(this.classes.toFile(), this.work.resolve("no-client-classes").toFile());
    }

    private void compile(String name, String body) throws IOException {
        this.compile(name, "class", body);
    }

    private void compile(String name, String kind, String body) throws IOException {
        int dot = name.lastIndexOf('.');
        Path source = this.work.resolve("src").resolve(name.replace('.', '/') + ".java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, "package " + name.substring(0, dot) + ";\npublic " + kind.replaceFirst("class|interface", "$0 " + name.substring(dot + 1))
                + " {\n" + body + "\n}\n");
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-classpath", this.classes.toString(), "-d", this.classes.toString(), source.toString()));
    }
}
