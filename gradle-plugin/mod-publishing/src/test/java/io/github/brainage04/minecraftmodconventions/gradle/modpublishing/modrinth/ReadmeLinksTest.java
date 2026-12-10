package io.github.brainage04.minecraftmodconventions.gradle.modpublishing.modrinth;

import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadmeLinksTest {
    private static final String REPO = "brainage04/Fixture";
    private static final String GITHUB = "https://github.com/brainage04/Fixture";
    private static final String BLOB = GITHUB + "/blob/HEAD/";
    private static final String RAW = "https://raw.githubusercontent.com/brainage04/Fixture/HEAD/";
    private static final String DEV = "docs/DEVELOPMENT.md";

    @TempDir
    Path root;

    private String rewrite(String body) throws IOException {
        Files.createDirectories(root.resolve("docs/my dir"));
        Files.writeString(root.resolve(DEV), "x");
        return ReadmeLinks.absolutize(body, REPO, root, root);
    }

    private void assertUnchanged(String body) throws IOException {
        assertEquals(body, rewrite(body));
    }

    @Test
    void filesBecomeBlobLinksAndDirectoriesBecomeTreeLinks() throws IOException {
        assertEquals(
                "[dev](" + BLOB + DEV + "#build) and [docs](" + GITHUB + "/tree/HEAD/docs)\n",
                rewrite("[dev](" + DEV + "#build) and [docs](./docs/)\n")
        );
    }

    @Test
    void urlEncodedDirectoryIsFoundOnDisk() throws IOException {
        assertEquals("[d](" + GITHUB + "/tree/HEAD/docs/my%20dir)\n", rewrite("[d](docs/my%20dir/)\n"));
    }

    @Test
    void imagesAndMediaUseRawUrlsAndTitlesSurvive() throws IOException {
        assertEquals(
                "[![shot](" + RAW + "docs/a.png \"t\")](" + BLOB + DEV + ")\n![v](" + RAW + "docs/clip.avif)\n",
                rewrite("[![shot](docs/a.png \"t\")](" + DEV + ")\n![v](docs/clip.avif)\n")
        );
    }

    @Test
    void parenthesesInADestinationAreBalanced() throws IOException {
        assertEquals("![s](" + RAW + "docs/shot_(1).png)\n", rewrite("![s](docs/shot_(1).png)\n"));
    }

    @Test
    void referenceDefinitionsAreRewrittenButProseIsNot() throws IOException {
        assertEquals("[dev]: " + BLOB + DEV + " \"title\"\n", rewrite("[dev]: " + DEV + " \"title\"\n"));
        assertEquals("[d]: <" + BLOB + DEV + ">\n", rewrite("[d]: <" + DEV + ">\n"));
        assertUnchanged("[Note]: see docs/DEVELOPMENT.md for details\n");
        assertUnchanged("Set `flag` [default]: docs/DEVELOPMENT.md\n");
    }

    @Test
    void unclosedAngleBracketDestinationsAreLeftAlone() throws IOException {
        assertUnchanged("[x](<)\n[y]: <\n[z](<foo)\n");
    }

    @Test
    void htmlAttributesAreRewrittenOnlyWhenTheyAreWholeAttributes() throws IOException {
        assertEquals(
                "<a HREF = \"" + BLOB + DEV + "\">dev</a>\n"
                        + "<source srcset=\"" + RAW + "docs/dark.png 1x, " + RAW + "docs/light.png 2x\">\n"
                        + "<video src='" + RAW + "docs/demo.mp4'></video>\n"
                        + "<i data-src=\"docs/a.png\"></i>\n<a href=\" https://example.com\">x</a>\n",
                rewrite("<a HREF = \"" + DEV + "\">dev</a>\n"
                        + "<source srcset=\"docs/dark.png 1x, docs/light.png 2x\">\n"
                        + "<video src='docs/demo.mp4'></video>\n"
                        + "<i data-src=\"docs/a.png\"></i>\n<a href=\" https://example.com\">x</a>\n")
        );
    }

    @Test
    void absoluteLinksAnchorsAndCodeStayUntouchedAndLinksAfterThemAreRewritten() throws IOException {
        String link = "[real](" + DEV + ")";
        String done = "[real](" + BLOB + DEV + ")";
        assertEquals(
                "[a](https://example.com/x) [b](#commands) [c](mailto:a@b.c) [d](//cdn/x) `[e](" + DEV + ")` " + done + "\n"
                        + "``[f](" + DEV + ")`` " + done + "\n"
                        + "``a ` b`` " + done + "\n"
                        + "Use \\` and " + done + "\n"
                        + "```foo``` " + done + "\n"
                        + "`multi\nline [g](" + DEV + ")` " + done + "\n"
                        + "```java\n[h](" + DEV + ")\n``` not a close\n[i](" + DEV + ")\n```\n" + done + "\n"
                        + "~~~md\n[j](" + DEV + ")\n~~~\n" + done + "\n"
                        + "<!-- [k](../outside.md) [l](" + DEV + ") -->\n" + done + "\n",
                rewrite("[a](https://example.com/x) [b](#commands) [c](mailto:a@b.c) [d](//cdn/x) `[e](" + DEV + ")` " + link + "\n"
                        + "``[f](" + DEV + ")`` " + link + "\n"
                        + "``a ` b`` " + link + "\n"
                        + "Use \\` and " + link + "\n"
                        + "```foo``` " + link + "\n"
                        + "`multi\nline [g](" + DEV + ")` " + link + "\n"
                        + "```java\n[h](" + DEV + ")\n``` not a close\n[i](" + DEV + ")\n```\n" + link + "\n"
                        + "~~~md\n[j](" + DEV + ")\n~~~\n" + link + "\n"
                        + "<!-- [k](../outside.md) [l](" + DEV + ") -->\n" + link + "\n")
        );
    }

    @Test
    void destinationsContainingBracketsParenthesesAndAttributeLookalikesAreRewrittenOnce() throws IOException {
        assertEquals("[a](" + BLOB + DEV + "?href=\"x\")\n", rewrite("[a](" + DEV + "?href=\"x\")\n"));
        assertUnchanged("[a]: https://example.com/?src='x'\n");
        assertEquals("[a](<" + BLOB + "docs/a](b).md>)\n", rewrite("[a](<docs/a](b).md>)\n"));
        assertEquals("[a](" + BLOB + "docs/foo_(bar](baz)).md)\n", rewrite("[a](docs/foo_(bar](baz)).md)\n"));
    }

    @Test
    void crlfLineEndingsKeepFencesWorkingAndSurvive() throws IOException {
        assertEquals(
                "~~~md\r\n[a](" + DEV + ")\r\n~~~\r\n[real](" + BLOB + DEV + ")\r\n",
                rewrite("~~~md\r\n[a](" + DEV + ")\r\n~~~\r\n[real](" + DEV + ")\r\n")
        );
    }

    @Test
    void aLiteralPercentSignInAPathIsNotAnEscape() throws IOException {
        assertEquals(
                "![done](" + RAW + "docs/100%.png)\n[sale](" + BLOB + "docs/50%_off.md)\n",
                rewrite("![done](docs/100%.png)\n[sale](docs/50%_off.md)\n")
        );
    }

    @Test
    void htmlAttributeValuesKeepTheirSpacesAndStayInsideTheRepo() throws IOException {
        assertEquals(
                "<img src=\"" + RAW + "docs/my shot.png\">\n\n<a href=\"" + GITHUB + "/tree/HEAD/docs/my dir\">d</a>\n",
                rewrite("<img src=\"docs/my shot.png\">\n\n<a href=\"docs/my dir/\">d</a>\n")
        );
        assertThrows(GradleException.class, () -> rewrite("<a href=\"docs/my dir/../../../outside.md\">x</a>\n"));
    }

    @Test
    void attributeLookalikesInProseAndLinkTitlesAreNotRewritten() throws IOException {
        assertUnchanged("Pass src=\"config.toml\" to the CLI\n");
        assertEquals(
                "[dev](" + BLOB + DEV + " \"use src='docs/a.png'\")\n",
                rewrite("[dev](" + DEV + " \"use src='docs/a.png'\")\n")
        );
    }

    @Test
    void fencesInCommentsBlockquotesAndListItemsFollowCommonMark() throws IOException {
        String link = "[real](" + DEV + ")";
        String done = "[real](" + BLOB + DEV + ")";
        assertEquals("<!--\n```\n-->\n" + done + "\n", rewrite("<!--\n```\n-->\n" + link + "\n"));
        assertEquals("> ~~~\n> " + link + "\n> ~~~\n" + done + "\n", rewrite("> ~~~\n> " + link + "\n> ~~~\n" + link + "\n"));
        assertUnchanged("1. Step:\n\n    ```md\n    " + link + "\n\n    " + link + "\n    ```\n");
    }

    @Test
    void definitionsMayBreakTheLineAndTitlesMayEscapeQuotes() throws IOException {
        assertEquals("[dev]:\n  " + BLOB + DEV + "\n", rewrite("[dev]:\n  " + DEV + "\n"));
        assertEquals(
                "[dev](" + BLOB + DEV + " \"See \\\"Dev\\\" Guide\")\n\n[d]: " + BLOB + DEV + " \"See \\\"Dev\\\"\"\n",
                rewrite("[dev](" + DEV + " \"See \\\"Dev\\\" Guide\")\n\n[d]: " + DEV + " \"See \\\"Dev\\\"\"\n")
        );
    }

    @Test
    void aDestinationWrittenWithEscapesFailsInsteadOfStayingRelative() {
        GradleException failure = assertThrows(GradleException.class, () -> rewrite("[a](docs/a\\_b.md)\n"));
        assertTrue(failure.getMessage().contains("docs/a_b.md"));
    }

    @Test
    void queryOnlyLinkPointsAtTheRepo() throws IOException {
        assertEquals("[q](" + GITHUB + "?tab=a)\n", rewrite("[q](?tab=a)\n"));
    }

    @Test
    void linksOfAReadmeInASubdirectoryResolveAgainstItsDirectoryAndStayInsideTheRepo() throws IOException {
        Files.createDirectories(root.resolve("docs"));
        Files.writeString(root.resolve("docs/DEV.md"), "x");
        assertEquals(
                "[a](" + BLOB + "LICENSE) [b](" + BLOB + "docs/DEV.md) [c](" + BLOB + "LICENSE)\n",
                ReadmeLinks.absolutize("[a](../LICENSE) [b](DEV.md) [c](/LICENSE)\n", REPO, root, root.resolve("docs"))
        );
        GradleException leaving = assertThrows(
                GradleException.class,
                () -> ReadmeLinks.absolutize("[x](../../secret.md)\n", REPO, root, root.resolve("docs"))
        );
        assertTrue(leaving.getMessage().contains("../../secret.md"));
    }

    @Test
    void linkLeavingTheRepoFails() {
        GradleException failure = assertThrows(GradleException.class, () -> rewrite("[x](../secret.md)\n"));
        assertTrue(failure.getMessage().contains("../secret.md"));
    }

    @Test
    void malformedRepoFails() {
        for (String repo : new String[]{" owner/repo ", "owner/repo/", "https://github.com/owner/repo", "owner"}) {
            assertThrows(GradleException.class, () -> ReadmeLinks.absolutize("x\n", repo, root, root), repo);
        }
    }
}
