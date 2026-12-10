package io.github.brainage04.minecraftmodconventions.gradle.modpublishing.modrinth;

import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.gradle.api.GradleException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the meaning of the output: the destinations a Markdown parser reads from it. */
class ReadmeLinksTest {
    private static final String REPO = "brainage04/Fixture";
    private static final String GITHUB = "https://github.com/brainage04/Fixture";
    private static final String BLOB = GITHUB + "/blob/HEAD/";
    private static final String TREE = GITHUB + "/tree/HEAD/";
    private static final String RAW = "https://raw.githubusercontent.com/brainage04/Fixture/HEAD/";
    private static final String DEV = "docs/DEVELOPMENT.md";
    private static final Parser PARSER = Parser.builder().extensions(List.of(TablesExtension.create())).build();

    @TempDir
    Path root;

    private String rewrite(String body) throws IOException {
        Files.createDirectories(root.resolve("docs/my dir"));
        Files.createDirectories(root.resolve("docs/\uD83C\uDFAE"));
        Files.writeString(root.resolve(DEV), "x");
        return ReadmeLinks.absolutize(body, REPO, root, root);
    }

    /** Destinations of links and images in document order, then of reference definitions. */
    private static List<String> destinations(String markdown) {
        List<String> inline = new ArrayList<>();
        List<String> definitions = new ArrayList<>();
        collect(PARSER.parse(markdown), inline, definitions);
        inline.addAll(definitions);
        return inline;
    }

    private static void collect(Node node, List<String> inline, List<String> definitions) {
        if (node instanceof Link link) {
            inline.add(link.getDestination());
        } else if (node instanceof Image image) {
            inline.add(image.getDestination());
        } else if (node instanceof LinkReferenceDefinition definition) {
            definitions.add(definition.getDestination());
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
            collect(child, inline, definitions);
        }
    }

    private List<String> rewrittenDestinations(String body) throws IOException {
        return destinations(rewrite(body));
    }

    private static List<String> htmlAttribute(String html, String selector, String attribute) {
        List<String> values = new ArrayList<>();
        for (Element element : Jsoup.parse(html).select(selector)) {
            values.add(element.attr(attribute));
        }
        return values;
    }

    @Test
    void filesBecomeBlobLinksAndDirectoriesBecomeTreeLinks() throws IOException {
        assertEquals(
                List.of(BLOB + DEV + "#build", TREE + "docs"),
                rewrittenDestinations("[dev](" + DEV + "#build) and [docs](./docs/)\n")
        );
    }

    @Test
    void urlEncodedAndNonBmpDirectoriesAreFoundOnDisk() throws IOException {
        assertEquals(
                List.of(TREE + "docs/my%20dir", TREE + "docs/\uD83C\uDFAE"),
                rewrittenDestinations("[d](docs/my%20dir/) [g](docs/\uD83C\uDFAE/)\n")
        );
    }

    @Test
    void imagesAndMediaUseRawUrlsAndTitlesSurvive() throws IOException {
        String out = rewrite("[![shot](docs/a.png \"t\")](" + DEV + ")\n\n![v](docs/clip.avif)\n");
        assertEquals(List.of(BLOB + DEV, RAW + "docs/a.png", RAW + "docs/clip.avif"), destinations(out));
        assertTrue(out.contains("\"t\""));
    }

    @Test
    void parenthesesInADestinationAreBalanced() throws IOException {
        assertEquals(List.of(RAW + "docs/shot_(1).png"), rewrittenDestinations("![s](docs/shot_(1).png)\n"));
    }

    @Test
    void referenceDefinitionsAreRewrittenButProseIsNot() throws IOException {
        assertEquals(List.of(BLOB + DEV), rewrittenDestinations("[dev]\n\n[dev]: " + DEV + " \"title\"\n"));
        assertEquals(List.of(BLOB + DEV), rewrittenDestinations("[d]\n\n[d]: <" + DEV + ">\n"));
        String prose = rewrite("[Note]: see docs/DEVELOPMENT.md for details\n\nSet `flag` [default]: docs/DEVELOPMENT.md\n");
        assertEquals(List.of(), destinations(prose));
        assertTrue(prose.contains("see docs/DEVELOPMENT.md for details"));
    }

    @Test
    void unclosedAngleBracketDestinationsAreNotLinks() throws IOException {
        assertEquals(List.of(), rewrittenDestinations("[x](<)\n\n[y]: <\n\n[z](<foo)\n"));
    }

    @Test
    void htmlAttributesAreRewrittenOnlyWhenTheyAreWholeAttributes() throws IOException {
        String out = rewrite("<a HREF = \"" + DEV + "\">dev</a>\n<source srcset=\"docs/dark.png 1x, docs/light.png 2x\">\n"
                + "<video src='docs/demo.mp4'></video>\n<i data-src=\"docs/a.png\"></i>\n<a id=\"u\" href=\" https://example.com\">x</a>\n");
        assertEquals(List.of(BLOB + DEV), htmlAttribute(out, "a[href]:not(#u)", "href"));
        assertEquals(List.of(RAW + "docs/dark.png 1x, " + RAW + "docs/light.png 2x"), htmlAttribute(out, "source", "srcset"));
        assertEquals(List.of(RAW + "docs/demo.mp4"), htmlAttribute(out, "video", "src"));
        assertEquals(List.of("docs/a.png"), htmlAttribute(out, "i", "data-src"));
        assertEquals(List.of("https://example.com"), htmlAttribute(out, "a#u", "href").stream().map(String::strip).toList());
    }

    @Test
    void htmlAttributeValuesKeepTheirSpacesAndEntitiesAndStayInsideTheRepo() throws IOException {
        String out = rewrite("<img src=\"docs/my shot.png\">\n\n<a href=docs/my%20dir/>d</a>\n\n<a href=\"docs/x&amp;y.md\">e</a>\n");
        assertEquals(List.of(RAW + "docs/my shot.png"), htmlAttribute(out, "img", "src"));
        assertEquals(List.of(TREE + "docs/my%20dir", BLOB + "docs/x&y.md"), htmlAttribute(out, "a", "href"));
        assertThrows(GradleException.class, () -> rewrite("<a href=\"docs/my dir/../../../outside.md\">x</a>\n"));
    }

    @Test
    void anUnclosedHtmlBlockStaysUnclosedAndOnlyElementAttributesChange() throws IOException {
        String out = rewrite("<div align=\"center\">\n  <!-- <img src=\"../outside.png\"> -->\n  <img src=\"docs/a.png\">\n\n[x](" + DEV + ")\n\n</div>\n");
        assertTrue(out.contains("<div align=\"center\">\n  <!-- <img src=\"../outside.png\"> -->"));
        assertTrue(out.contains("<img src=\"" + RAW + "docs/a.png\">"));
        assertEquals(List.of(BLOB + DEV), destinations(out));
        assertTrue(!out.contains("</div>\n\n[x]"), "no closing tag was added before the link");
    }

    @Test
    void proseCodeAndCommentsInsideHtmlAreNotRewritten() throws IOException {
        String body = "<details>\n<summary>Config</summary>\nPass src=\"config.toml\" to the CLI\n<pre>href=\"docs/a.md\"</pre>\n</details>\n\n"
                + "  <!-- <img src=\"../outside.png\"> -->\n";
        String out = rewrite(body);
        assertTrue(out.contains("Pass src=\"config.toml\" to the CLI"));
        assertTrue(out.contains("<pre>href=\"docs/a.md\"</pre>"));
        assertTrue(out.contains("<!-- <img src=\"../outside.png\"> -->"));
    }

    @Test
    void absoluteLinksAnchorsAndCodeStayUntouchedAndLinksAfterThemAreRewritten() throws IOException {
        String link = "[real](" + DEV + ")";
        String body = "[a](https://example.com/x) [b](#commands) [c](mailto:a@b.c) [d](//cdn/x) `[e](" + DEV + ")` " + link + "\n\n"
                + "``[f](" + DEV + ")`` " + link + "\n\n"
                + "``a ` b`` " + link + "\n\n"
                + "Use \\` and " + link + "\n\n"
                + "```foo``` " + link + "\n\n"
                + "`multi\nline [g](" + DEV + ")` " + link + "\n\n"
                + "```java\n[h](" + DEV + ")\n``` not a close\n[i](" + DEV + ")\n```\n\n" + link + "\n\n"
                + "~~~md\n[j](" + DEV + ")\n~~~\n\n" + link + "\n\n"
                + "<!-- [k](../outside.md) [l](" + DEV + ") -->\n\n" + link + "\n";
        String out = rewrite(body);
        List<String> expected = new ArrayList<>(List.of("https://example.com/x", "#commands", "mailto:a@b.c", "//cdn/x"));
        for (int i = 0; i < 9; i++) {
            expected.add(BLOB + DEV);
        }
        assertEquals(expected, destinations(out));
        for (String code : new String[]{"[e](" + DEV + ")", "[f](" + DEV + ")", "[g](" + DEV + ")", "[h](" + DEV + ")",
                "[i](" + DEV + ")", "[j](" + DEV + ")", "[k](../outside.md)", "[l](" + DEV + ")"}) {
            assertTrue(out.contains(code), code);
        }
    }

    @Test
    void crlfLineEndingsKeepFencesWorking() throws IOException {
        String out = rewrite("~~~md\r\n[a](" + DEV + ")\r\n~~~\r\n\r\n[real](" + DEV + ")\r\n");
        assertEquals(List.of(BLOB + DEV), destinations(out));
        assertTrue(out.contains("[a](" + DEV + ")"));
    }

    @Test
    void aLiteralPercentSignInAPathIsNotAnEscape() throws IOException {
        assertEquals(
                List.of(RAW + "docs/100%.png", BLOB + "docs/50%_off.md"),
                rewrittenDestinations("![done](docs/100%.png)\n\n[sale](docs/50%_off.md)\n")
        );
    }

    @Test
    void escapedAndEntityDestinationsOfExternalUrlsAndAnchorsDoNotFail() throws IOException {
        String body = "[Java](https://example.com/a\\(b\\)) [x](https://example.com/?a=1&amp;b=2) [h](#a\\_b)\n\n"
                + "| name | link |\n| --- | --- |\n| a | [t](https://example.com/x\\|y) |\n";
        assertEquals(
                List.of("https://example.com/a(b)", "https://example.com/?a=1&b=2", "#a_b", "https://example.com/x|y"),
                rewrittenDestinations(body)
        );
    }

    @Test
    void linksAcrossLineBreaksBlockquotesAndEscapedLabelsAreRewritten() throws IOException {
        assertEquals(List.of(BLOB + DEV), rewrittenDestinations("[Read the guide\n](" + DEV + ")\n"));
        assertEquals(List.of(BLOB + DEV), rewrittenDestinations("[Read the guide  \n](" + DEV + ")\n"));
        assertEquals(List.of(BLOB + DEV), rewrittenDestinations("> [dev](\n>   " + DEV + "\n> )\n"));
        assertEquals(List.of(BLOB + DEV), rewrittenDestinations("> [dev]:\n>   " + DEV + "\n\n[dev]\n"));
        assertEquals(List.of(BLOB + DEV), rewrittenDestinations("[a][x\\](y]\n\n[x\\](y]: " + DEV + "\n"));
        assertEquals(
                List.of(BLOB + DEV),
                rewrittenDestinations("[a][x\\](" + DEV + "]\n\n[x\\](" + DEV + "]: " + DEV + "\n")
        );
    }

    @Test
    void definitionsMayBreakTheLineEndInEscapedBackslashesAndHaveEscapedQuotesInTitles() throws IOException {
        assertEquals(List.of(BLOB + DEV), rewrittenDestinations("[dev]\n\n[dev]:\n  " + DEV + "\n"));
        String out = rewrite("[foo\\\\]\n\n[foo\\\\]: " + DEV + " \"x]: " + DEV + "\"\n");
        assertEquals(List.of(BLOB + DEV), destinations(out));
        assertTrue(out.contains("\"x]: " + DEV + "\""));
        assertEquals(
                List.of(BLOB + DEV, BLOB + DEV),
                rewrittenDestinations("[dev](" + DEV + " \"See \\\"Dev\\\" Guide\")\n\n[d]\n\n[d]: " + DEV + " \"See \\\"Dev\\\"\"\n")
        );
    }

    @Test
    void aDestinationEndingInAnEscapedBackslashDoesNotEatTheClosingParenthesis() throws IOException {
        List<String> destinations = rewrittenDestinations("[a](docs/a\\\\) and [b](<docs/b\\\\>)\n");
        assertEquals(2, destinations.size());
        assertTrue(destinations.get(0).startsWith(BLOB + "docs/a"));
        assertTrue(destinations.get(1).startsWith(BLOB + "docs/b"));
    }

    @Test
    void queryOnlyLinkPointsAtTheRepo() throws IOException {
        assertEquals(List.of(GITHUB + "?tab=a"), rewrittenDestinations("[q](?tab=a)\n"));
    }

    @Test
    void linksOfAReadmeInASubdirectoryResolveAgainstItsDirectoryAndStayInsideTheRepo() throws IOException {
        Files.createDirectories(root.resolve("docs"));
        Files.writeString(root.resolve("docs/DEV.md"), "x");
        assertEquals(
                List.of(BLOB + "LICENSE", BLOB + "docs/DEV.md", BLOB + "LICENSE"),
                destinations(ReadmeLinks.absolutize("[a](../LICENSE) [b](DEV.md) [c](/LICENSE)\n", REPO, root, root.resolve("docs")))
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

    @Test
    void tablesSurviveTheRoundTrip() throws IOException {
        String out = rewrite("| a | b |\n| --- | --- |\n| 1 | [d](" + DEV + ") |\n");
        assertTrue(out.contains("|---|---|"), out);
        assertEquals(List.of(BLOB + DEV), destinations(out));
    }
}
