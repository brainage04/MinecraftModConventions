package io.github.brainage04.minecraftmodconventions.gradle.modpublishing.modrinth;

import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReadmeLinksTest {
    private static final String REPOSITORY = "brainage04/Fixture";
    private static final String GITHUB = "https://github.com/brainage04/Fixture";

    @TempDir
    Path root;

    private String rewrite(String body) throws IOException {
        Files.createDirectories(root.resolve("docs"));
        Files.writeString(root.resolve("docs/DEVELOPMENT.md"), "x");
        return ReadmeLinks.absolutize(body, REPOSITORY, root);
    }

    @Test
    void filesBecomeBlobLinksAndDirectoriesBecomeTreeLinks() throws IOException {
        assertEquals(
                "[dev](" + GITHUB + "/blob/HEAD/docs/DEVELOPMENT.md#build) and [docs](" + GITHUB + "/tree/HEAD/docs)\n",
                rewrite("[dev](docs/DEVELOPMENT.md#build) and [docs](./docs/)\n")
        );
    }

    @Test
    void imagesUseRawUrlsAndReferenceDefinitionsAreRewritten() throws IOException {
        assertEquals(
                "[![shot](https://raw.githubusercontent.com/brainage04/Fixture/HEAD/docs/a.png)](" + GITHUB + "/blob/HEAD/docs/DEVELOPMENT.md)\n\n[dev]: "
                        + GITHUB + "/blob/HEAD/docs/DEVELOPMENT.md \"title\"\n",
                rewrite("[![shot](docs/a.png)](docs/DEVELOPMENT.md)\n\n[dev]: docs/DEVELOPMENT.md \"title\"\n")
        );
    }

    @Test
    void htmlAttributesAreRewritten() throws IOException {
        assertEquals(
                "<a href=\"" + GITHUB + "/blob/HEAD/docs/DEVELOPMENT.md\">dev</a>\n",
                rewrite("<a href=\"docs/DEVELOPMENT.md\">dev</a>\n")
        );
    }

    @Test
    void absoluteLinksAnchorsAndCodeStayUntouched() throws IOException {
        String body = "[a](https://example.com/x) [b](#commands) [c](mailto:a@b.c) [d](//cdn/x) `[e](docs/DEVELOPMENT.md)`\n"
                + "```\n[f](docs/DEVELOPMENT.md)\n```\n~~~md\n[g](docs/DEVELOPMENT.md)\n~~~\n";
        assertEquals(body, rewrite(body));
    }

    @Test
    void linkLeavingTheRepositoryFails() {
        assertThrows(GradleException.class, () -> rewrite("[x](../secret.md)\n"));
    }
}
