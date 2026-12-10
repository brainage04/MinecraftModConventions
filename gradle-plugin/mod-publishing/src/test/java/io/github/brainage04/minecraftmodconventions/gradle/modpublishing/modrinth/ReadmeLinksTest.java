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
    void relativeLinksInRawHtmlAreLeftAlone() throws IOException {
        assertUnchanged("<img src=\"docs/a.png\" alt='Use src=\"docs/a.png\"'>\n\n<a href=\"" + DEV + "\">dev</a>\n\n"
                + "<video poster=\"docs/t.png\" src=\"docs/d.mp4\"></video>\n\n> <div>\n> <a\n>   href=\"" + DEV + "\">x</a>\n> </div>\n\n"
                + "<img srcset=\"https://example.com/a.png 1x,https://example.com/b.png 2x\">\n");
    }

    @Test
    void relativeLinksWrittenInAnyOtherFormFailNamingTheDestination() {
        assertFails("[a](docs/a\\_b.md)\n", "docs/a_b.md");
        assertFails("[a](docs/a\\\\)\n", "docs/a\\");
        assertFails("[a](&#100;ocs/a.md)\n", "docs/a.md");
        assertFails("> [dev](\n>   " + DEV + "\n> )\n", DEV);
        assertFails("> [dev]:\n>   " + DEV + "\n\n[dev]\n", DEV);
        assertFails("[a](docs/a.md  \"t\")\n", "docs/a.md");
        assertFails("[a]( docs/a.md )\n", "docs/a.md");
        assertFails("[![alt](docs/a.png)](docs/a.png  \"t\")\n", "docs/a.png");
        assertFails("[a]\n\n[a]: docs/a.md\\\\\n", "docs/a.md\\");
    }

    @Test
    void theDestinationIsFoundAtTheEndOfItsOwnNode() throws IOException {
        assertEquals(
                "[![alt](" + RAW + "docs/a.png)](<" + RAW + "docs/a.png>)\n",
                rewrite("[![alt](docs/a.png)](<docs/a.png>)\n")
        );
        assertEquals(
                "[text](" + BLOB + "docs/a.md \"See ](docs/a.md)\")\n",
                rewrite("[text](docs/a.md \"See ](docs/a.md)\")\n")
        );
        assertEquals("[a](<" + BLOB + "docs/my dir/a.md>)\n", rewrite("[a](<docs/my dir/a.md>)\n"));
    }

    @Test
    void definitionsAreFoundAfterTheirLabelAndBeforeTheirTitle() throws IOException {
        assertEquals(
                "[foo\\]: docs/a.md]\n\n[foo\\]: docs/a.md]: " + BLOB + "docs/a.md\n",
                rewrite("[foo\\]: docs/a.md]\n\n[foo\\]: docs/a.md]: docs/a.md\n")
        );
        assertEquals(
                "[a]\n\n[a]: <" + BLOB + "docs/a.md> \"see ]: docs/a.md\"\n",
                rewrite("[a]\n\n[a]: <docs/a.md> \"see ]: docs/a.md\"\n")
        );
        assertEquals("[dev]\n\n[dev]:\n  " + BLOB + DEV + "\n", rewrite("[dev]\n\n[dev]:\n  " + DEV + "\n"));
        assertEquals("[dev]\n\n[dev]:   " + BLOB + DEV + "\n", rewrite("[dev]\n\n[dev]:   " + DEV + "\n"));
    }

    @Test
    void linksInTableCellsAreFoundEvenWithLoneBackticksInOtherCells() throws IOException {
        assertEquals(
                "| syntax | link | end |\n| --- | --- | --- |\n| ` | [dev](" + BLOB + DEV + ") | ` |\n",
                rewrite("| syntax | link | end |\n| --- | --- | --- |\n| ` | [dev](" + DEV + ") | ` |\n")
        );
        assertEquals(
                "| col 1 | col 2 |\n| --- | --- |\n| a `b | [dev](" + BLOB + DEV + ") |\n| c `d | text |\n",
                rewrite("| col 1 | col 2 |\n| --- | --- |\n| a `b | [dev](" + DEV + ") |\n| c `d | text |\n")
        );
    }

    @Test
    void percentEscapesThatAreNotAValidPathOrLeaveTheRepoFailNamingTheLink() {
        assertFails("[x](docs/a%00b.md)\n", "docs/a%00b.md");
        assertFails("[x](%2e%2e/secret.md)\n", "%2e%2e/secret.md");
        assertFails("[x](docs/%2e%2e/%2e%2e/secret.md)\n", "secret.md");
        assertFails("[x](%2fetc)\n", "%2fetc");
    }

    @Test
    void linksThatOverlapAreNeverWritten() throws IOException {
        // two links never share bytes, so this only documents that nested ones stay separate edits
        assertEquals(
                "[![a](" + RAW + "docs/a.png)](" + BLOB + DEV + ")\n",
                rewrite("[![a](docs/a.png)](" + DEV + ")\n")
        );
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
    }

    @Test
    void malformedRepoFails() {
        for (String repo : new String[]{" owner/repo ", "owner/repo/", "https://github.com/owner/repo", "owner"}) {
            assertThrows(GradleException.class, () -> ReadmeLinks.absolutize("x\n", repo, root, root), repo);
        }
    }
}
