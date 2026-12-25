package io.github.brainage04.minecraftmodconventions.gradle.production;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.gradle.api.GradleException;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

class RequireFilmVersionTaskTest {
    @TempDir
    Path directory;

    @Test
    void aJobKeepsItsVersionUntilTheOldestUsableOneIsRaised() throws IOException {
        Path oldest = Files.writeString(directory.resolve("oldest-film-version"), "3.9.0\n");
        assertDoesNotThrow(task("3.10.0", oldest)::check, "newer than the oldest usable version");
        assertDoesNotThrow(task("3.9.0", oldest)::check);
        Files.writeString(oldest, "3.11.0\n");
        GradleException failure = assertThrows(GradleException.class, task("3.10.0", oldest)::check);
        assertTrue(failure.getMessage().contains("3.10.0, and films need 3.11.0"), failure.getMessage());
    }

    @Test
    void anUnreadableVersionStopsAFilm() throws IOException {
        assertThrows(GradleException.class, task("3.10.0", directory.resolve("missing"))::check);
        Path empty = Files.writeString(directory.resolve("empty"), "");
        assertThrows(GradleException.class, task("3.10.0", empty)::check);
    }

    private RequireFilmVersionTask task(String used, Path oldest) {
        RequireFilmVersionTask task = ProjectBuilder.builder()
                .build()
                .getTasks()
                .create("require", RequireFilmVersionTask.class);
        task.getUsedVersion().set(used);
        task.getOldestVersion().set(oldest.toUri());
        return task;
    }
}
