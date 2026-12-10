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
    private static final String TREE = GITHUB + "/tree/HEAD/";
    private static final String RAW = "https://raw.githubusercontent.com/brainage04/Fixture/HEAD/";
    private static final String DEV = "docs/DEVELOPMENT.md";

    @TempDir
    Path root;

    private String rewrite(String body) throws IOException {
        Files.createDirectories(root.resolve("docs/my dir"));
        Files.createDirectories(root.resolve("docs/\uD83C\uDFAE"));
        Files.writeString(root.resolve(DEV), "x");
        return ReadmeLinks.absolutize(body, REPO, root, root);
    }

    private void assertUnchanged(String body) throws IOException {
        assertEquals(body, rewrite(body));
    }

    private void assertFails(String body, String named) {
        GradleException failure = assertThrows(GradleException.class, () -> rewrite(body), body);
        assertTrue(failure.getMessage().contains(named), failure.getMessage());
    }

    @Test
    void theFormsOurReadmesUseAreRewrittenInPlace() throws IOException {
        assertEquals(
                "- [Development](" + BLOB + DEV + "#build) and [docs](" + TREE + "docs) or [license](" + BLOB + "LICENSE)\n"
                        + "| a | [d](" + BLOB + DEV + ") |\n> [q](" + BLOB + DEV + ")\n",
                rewrite("- [Development](" + DEV + "#build) and [docs](docs/) or [license](LICENSE)\n"
                        + "| a | [d](" + DEV + ") |\n> [q](" + DEV + ")\n")
        );
    }

    @Test
    void imagesTitlesAndNestedImagesAreRewritten() throws IOException {
        assertEquals(
                "[![shot](" + RAW + "docs/a.png \"t\")](" + BLOB + DEV + ")\n\n![v](" + RAW + "docs/clip.avif)\n",
                rewrite("[![shot](docs/a.png \"t\")](" + DEV + ")\n\n![v](docs/clip.avif)\n")
        );
    }

    @Test
    void definitionsAreRewrittenAndReferenceLinksAreLeftToThem() throws IOException {
        assertEquals(
                "[dev][d] and [d]\n\n[d]: " + BLOB + DEV + " \"title\"\n",
                rewrite("[dev][d] and [d]\n\n[d]: " + DEV + " \"title\"\n")
        );
    }

    @Test
    void directoriesWithEncodedAndNonBmpNamesAreFoundOnDisk() throws IOException {
        assertEquals(
                "[d](" + TREE + "docs/my%20dir) [g](" + TREE + "docs/\uD83C\uDFAE)\n",
                rewrite("[d](docs/my%20dir/) [g](docs/\uD83C\uDFAE/)\n")
        );
    }

    @Test
    void parenthesesPercentSignsAndBreaksInsideTheLinkAreHandled() throws IOException {
        assertEquals(
                "![s](" + RAW + "docs/shot_(1).png) ![done](" + RAW + "docs/100%.png) [sale](" + BLOB + "docs/50%_off.md)\n",
                rewrite("![s](docs/shot_(1).png) ![done](docs/100%.png) [sale](docs/50%_off.md)\n")
        );
        assertEquals("[Read the guide\n](" + BLOB + DEV + ")\n", rewrite("[Read the guide\n](" + DEV + ")\n"));
        assertEquals("[Read the guide  \n](" + BLOB + DEV + ")\n", rewrite("[Read the guide  \n](" + DEV + ")\n"));
        assertEquals(
                "[dev](" + BLOB + DEV + " \"See \\\"Dev\\\" Guide\")\n",
                rewrite("[dev](" + DEV + " \"See \\\"Dev\\\" Guide\")\n")
        );
    }

    @Test
    void externalLinksAnchorsAndGithubMarkdownAreNeverTouched() throws IOException {
        assertUnchanged("[Java](https://example.com/a\\(b\\)) [x](https://example.com/?a=1&amp;b=2) [h](#a\\_b) [m](mailto:a@b.c) [d](//cdn/x)\n\n"
                + "| name | link |\n| --- | --- |\n| a | [t](https://example.com/x\\|y) |\n\n"
                + "See https://github.com/my_org/my_repo/issues/1 and www.example.com/foo_bar or mo_ck@example.com\n\n"
                + "- [ ] todo\n- [x] done\n\n> [!NOTE]\n> Info\n\nHere is a note[^1].\n\n[^1]: https://example.com\n\n"
                + "\\+ not a list\n\n\\~~~ not a fence\n\n<https://example.com/a_b>\n");
    }

    @Test
    void unclosedAngleBracketDestinationsAreNotLinks() throws IOException {
        assertUnchanged("[x](<)\n\n[y]: <\n\n[z](<foo)\n");
    }

    @Test
    void codeFencesAndCommentsAreNotLinksAndTheLinksAfterThemAreRewritten() throws IOException {
        String link = "[real](" + DEV + ")";
        String done = "[real](" + BLOB + DEV + ")";
        String code = "`[e](" + DEV + ")` ";
        assertEquals(
                code + done + "\n\n``[f](" + DEV + ")`` " + done + "\n\n``a ` b`` " + done + "\n\nUse \\` and " + done + "\n\n"
                        + "```foo``` " + done + "\n\n`multi\nline [g](" + DEV + ")` " + done + "\n\n"
                        + "```java\n[h](" + DEV + ")\n``` not a close\n[i](" + DEV + ")\n```\n\n" + done + "\n\n"
                        + "~~~md\n[j](" + DEV + ")\n~~~\n\n" + done + "\n\n"
                        + "<!-- [k](../outside.md) [l](" + DEV + ") -->\n\n" + done + "\n\n"
                        + "<!--\n```\n-->\n\n" + done + "\n\n> ~~~\n> [m](" + DEV + ")\n> ~~~\n\n" + done + "\n\n"
                        + "1. Step:\n\n    ```md\n    [n](" + DEV + ")\n\n    [o](" + DEV + ")\n    ```\n",
                rewrite(code + link + "\n\n``[f](" + DEV + ")`` " + link + "\n\n``a ` b`` " + link + "\n\nUse \\` and " + link + "\n\n"
                        + "```foo``` " + link + "\n\n`multi\nline [g](" + DEV + ")` " + link + "\n\n"
                        + "```java\n[h](" + DEV + ")\n``` not a close\n[i](" + DEV + ")\n```\n\n" + link + "\n\n"
                        + "~~~md\n[j](" + DEV + ")\n~~~\n\n" + link + "\n\n"
                        + "<!-- [k](../outside.md) [l](" + DEV + ") -->\n\n" + link + "\n\n"
                        + "<!--\n```\n-->\n\n" + link + "\n\n> ~~~\n> [m](" + DEV + ")\n> ~~~\n\n" + link + "\n\n"
                        + "1. Step:\n\n    ```md\n    [n](" + DEV + ")\n\n    [o](" + DEV + ")\n    ```\n")
        );
    }

    @Test
    void crlfLineEndingsSurvive() throws IOException {
        assertEquals(
                "~~~md\r\n[a](" + DEV + ")\r\n~~~\r\n\r\n[real](" + BLOB + DEV + ")\r\n",
                rewrite("~~~md\r\n[a](" + DEV + ")\r\n~~~\r\n\r\n[real](" + DEV + ")\r\n")
        );
    }

    @Test
    void labelsWithEscapedBracketsAndBackslashesFindTheirDefinition() throws IOException {
        assertEquals(
                "[a][x\\](y]\n\n[x\\](y]: " + BLOB + DEV + "\n",
                rewrite("[a][x\\](y]\n\n[x\\](y]: " + DEV + "\n")
        );
        assertEquals(
                "[foo\\\\]\n\n[foo\\\\]: " + BLOB + DEV + " \"x]: " + DEV + "\"\n",
                rewrite("[foo\\\\]\n\n[foo\\\\]: " + DEV + " \"x]: " + DEV + "\"\n")
        );
    }

    @Test
    void htmlHrefAndSrcInsideTagsAreRewrittenAndNothingElseInTheBlock() throws IOException {
        String html = "<div align=\"center\">\n  <!-- <img src=\"../outside.png\"> -->\n  <img src=\"docs/a.png\" data-src=\"docs/b.png\">\n"
                + "<a HREF = \"" + DEV + "\">dev</a> <a href=\" https://example.com\">x</a>\n"
                + "<details>\nPass src=\"config.toml\" to the CLI <pre>href=\"docs/a.md\"</pre>\n"
                + "<source srcset=\"https://res.cloudinary.com/demo/w_400,c_scale/s.jpg 1x, https://example.com/b.png 2x\">\n"
                + "<p align=\"center\"><a href=\"" + DEV + "\"><h3>Title</h3></a></p>\n";
        String expected = html.replace("src=\"docs/a.png\"", "src=\"" + RAW + "docs/a.png\"")
                .replace("HREF = \"" + DEV + "\"", "HREF = \"" + BLOB + DEV + "\"")
                .replace("<a href=\"" + DEV + "\"><h3>", "<a href=\"" + BLOB + DEV + "\"><h3>");
        assertEquals(expected, rewrite(html));
    }

    @Test
    void htmlWrittenInAnyOtherRelativeFormFailsNamingTheValue() {
        assertFails("<video src='docs/demo.mp4'></video>\n", "docs/demo.mp4");
        assertFails("<a href=docs/my%20dir/>d</a>\n", "docs/my%20dir/");
        assertFails("<a href=\"docs/x&amp;y.md\">e</a>\n", "docs/x&amp;y.md");
        assertFails("<a href=\" docs/a.md\">e</a>\n", "docs/a.md");
        assertFails("<source srcset=\"docs/a.png 1x, docs/c.png 2x\">\n", "docs/a.png");
        assertFails("<img srcset=\"docs/a,b.png 1x\">\n", "docs/a,b.png");
        assertFails("<img srcset=\"docs/a.png&#32;1x\">\n", "docs/a.png&#32;1x");
    }

    @Test
    void relativeLinksWrittenInAnyOtherFormFailNamingTheDestination() {
        assertFails("[a](docs/a\\_b.md)\n", "docs/a_b.md");
        assertFails("[a](docs/a\\\\)\n", "docs/a\\");
        assertFails("[a](<docs/my dir/a.md>)\n", "docs/my dir/a.md");
        assertFails("[a](&#100;ocs/a.md)\n", "docs/a.md");
        assertFails("> [dev](\n>   " + DEV + "\n> )\n", DEV);
        assertFails("[dev]\n\n[dev]:\n  " + DEV + "\n", DEV);
        assertFails("[dev]\n\n[dev]:   " + DEV + "\n", DEV);
    }

    @Test
    void queryOnlyAndFragmentOnlyLinks() throws IOException {
        assertEquals("[q](" + GITHUB + "?tab=a) [f](#top)\n", rewrite("[q](?tab=a) [f](#top)\n"));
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
        assertFails("[x](../secret.md)\n", "../secret.md");
        assertFails("<a href=\"docs/my dir/../../../outside.md\">x</a>\n", "outside.md");
    }

    @Test
    void malformedRepoFails() {
        for (String repo : new String[]{" owner/repo ", "owner/repo/", "https://github.com/owner/repo", "owner"}) {
            assertThrows(GradleException.class, () -> ReadmeLinks.absolutize("x\n", repo, root, root), repo);
        }
    }
}
