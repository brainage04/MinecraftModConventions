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

class RequireNewestConventionsTaskTest {
    @TempDir
    Path directory;

    @Test
    void onlyAnOlderVersionStopsAFilm() throws IOException {
        Path metadata = Files.writeString(
                directory.resolve("maven-metadata.xml"),
                "<metadata><versioning><release>3.10.0</release></versioning></metadata>");
        assertDoesNotThrow(task("3.10.0", metadata)::check);
        assertDoesNotThrow(task("3.11.0", metadata)::check, "a rehearsal with the next version");
        GradleException failure = assertThrows(GradleException.class, task("3.9.0", metadata)::check);
        assertTrue(failure.getMessage().contains("3.9.0, and 3.10.0 is out"), failure.getMessage());
    }

    @Test
    void anUnreadableVersionStopsAFilm() {
        assertThrows(GradleException.class, task("3.10.0", directory.resolve("missing.xml"))::check);
    }

    private RequireNewestConventionsTask task(String used, Path metadata) {
        RequireNewestConventionsTask task = ProjectBuilder.builder()
                .build()
                .getTasks()
                .create("require", RequireNewestConventionsTask.class);
        task.getUsedVersion().set(used);
        task.getMetadata().set(metadata.toUri());
        return task;
    }
}
