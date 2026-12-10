package io.github.brainage04.minecraftmodconventions.gradle.modpublishing.modrinth;

import org.commonmark.Extension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.markdown.MarkdownRenderer;
import org.gradle.api.GradleException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Range;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Rewrites repo-relative links of a README to absolute GitHub URLs. The repo keeps relative links so they work on
 * GitHub, but the Modrinth page is served from another host where they 404. CommonMark decides what is a link: the
 * README is parsed, the destinations of links, images and link reference definitions are changed in the tree, and the
 * tree is rendered back to Markdown that means the same. The attributes of raw HTML are found by jsoup, so comments,
 * code and prose are never touched.
 */
final class ReadmeLinks {
    private static final String BASE_REF = "HEAD";
    private static final int HEX_RADIX = 16;
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+");
    private static final Pattern URL_SCHEME = Pattern.compile("^(?:[A-Za-z][A-Za-z0-9+.-]*:|//)");
    private static final Set<String> HTML_LINK_ATTRIBUTES = Set.of("href", "src", "srcset");
    private static final Set<String> RAW_EXTENSIONS = Set.of(
            "png", "jpg", "jpeg", "gif", "webp", "svg", "avif", "apng", "bmp", "ico", "mp4", "webm", "mov"
    );
    private static final List<Extension> EXTENSIONS = List.of(TablesExtension.create());
    private static final Parser PARSER = Parser.builder().extensions(EXTENSIONS).build();
    private static final MarkdownRenderer RENDERER = MarkdownRenderer.builder().extensions(EXTENSIONS).build();

    private ReadmeLinks() {
    }

    private record Edit(int start, int end, String text) {
    }

    /** Where relative links point: the repo, the repo root, and the directory the README sits in. */
    private record Target(String repo, Path root, Path readmeDir) {
        String absolute(String url) {
            return absoluteUrl(url, repo, root, readmeDir);
        }
    }

    /**
     * @param body       README Markdown
     * @param repo       GitHub repo as owner/name
     * @param repoRoot   repo root, the base of root-relative links and the bound every link must stay inside
     * @param readmeDir  directory the README sits in, the base of the other relative links
     * @return Markdown with the same meaning, every relative link made absolute
     * @throws GradleException when the repo is not owner/name or a relative link leaves the repo
     */
    static String absolutize(String body, String repo, Path repoRoot, Path readmeDir) {
        if (!REPO.matcher(repo).matches()) {
            throw new GradleException("GitHub repo must be owner/name, got: " + repo);
        }
        Target target = new Target(repo, repoRoot.toAbsolutePath().normalize(), readmeDir.toAbsolutePath().normalize());
        Node document = PARSER.parse(body);
        rewrite(document, target);
        return RENDERER.render(document);
    }

    private static void rewrite(Node node, Target target) {
        if (node instanceof Link link) {
            link.setDestination(target.absolute(link.getDestination()));
        } else if (node instanceof Image image) {
            image.setDestination(target.absolute(image.getDestination()));
        } else if (node instanceof LinkReferenceDefinition definition) {
            definition.setDestination(target.absolute(definition.getDestination()));
        } else if (node instanceof HtmlBlock block) {
            block.setLiteral(rewriteHtml(block.getLiteral(), target));
        } else if (node instanceof HtmlInline inline) {
            inline.setLiteral(rewriteHtml(inline.getLiteral(), target));
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
            rewrite(child, target);
        }
    }

    /**
     * Rewrites href, src and srcset of the elements jsoup finds in {@code html}. Only the attribute values change, at
     * the source ranges jsoup reports, so an unclosed tag stays unclosed.
     */
    private static String rewriteHtml(String html, Target target) {
        org.jsoup.parser.Parser parser = org.jsoup.parser.Parser.htmlParser().setTrackPosition(true);
        Document document = Jsoup.parse(html, "", parser);
        List<Edit> edits = new ArrayList<>();
        for (Element element : document.getAllElements()) {
            for (Attribute attribute : element.attributes()) {
                Range.AttributeRange range = attribute.sourceRange();
                if (!HTML_LINK_ATTRIBUTES.contains(attribute.getKey().toLowerCase(Locale.ROOT))
                        || !range.valueRange().isTracked()) {
                    continue;
                }
                int start = range.valueRange().startPos();
                int end = range.valueRange().endPos();
                if (attribute.getKey().equalsIgnoreCase("srcset")) {
                    collectSrcset(html.substring(start, end), start, target, edits);
                } else if (!attribute.getValue().isBlank()) {
                    String value = attribute.getValue().strip();
                    String rewritten = target.absolute(value);
                    if (!rewritten.equals(value)) {
                        edits.add(new Edit(start, end, attributeText(html, start, rewritten)));
                    }
                }
            }
        }
        edits.sort(Comparator.comparingInt(Edit::start).reversed());
        StringBuilder out = new StringBuilder(html);
        for (Edit edit : edits) {
            out.replace(edit.start(), edit.end(), edit.text());
        }
        return out.toString();
    }

    /** The URL of every candidate of a srcset: the first word of each comma-separated part. */
    private static void collectSrcset(String srcset, int offset, Target target, List<Edit> edits) {
        int partStart = 0;
        for (String part : srcset.split(",", -1)) {
            int start = 0;
            while (start < part.length() && Character.isWhitespace(part.charAt(start))) {
                start++;
            }
            int end = start;
            while (end < part.length() && !Character.isWhitespace(part.charAt(end))) {
                end++;
            }
            if (end > start) {
                String url = part.substring(start, end);
                String rewritten = target.absolute(url);
                if (!rewritten.equals(url)) {
                    edits.add(new Edit(offset + partStart + start, offset + partStart + end, escapeAttribute(rewritten)));
                }
            }
            partStart += part.length() + 1;
        }
    }

    /** An unquoted source value needs quotes once the URL may hold spaces. */
    private static String attributeText(String html, int valueStart, String url) {
        char before = valueStart > 0 ? html.charAt(valueStart - 1) : ' ';
        String escaped = escapeAttribute(url);
        return before == '"' || before == '\'' ? escaped : "\"" + escaped + "\"";
    }

    private static String escapeAttribute(String value) {
        return value.replace("&", "&amp;").replace("\"", "&quot;").replace("'", "&#39;")
                .replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String absoluteUrl(String url, String repo, Path root, Path readmeDir) {
        if (url.isEmpty() || url.startsWith("#") || URL_SCHEME.matcher(url).find()) {
            return url;
        }
        int suffixStart = indexOfAny(url, '#', '?');
        String path = suffixStart < 0 ? url : url.substring(0, suffixStart);
        String suffix = suffixStart < 0 ? "" : url.substring(suffixStart);
        Path from = path.startsWith("/") ? root : readmeDir;
        String relativePath = path.startsWith("/") ? path.substring(1) : path;
        Path target = from.resolve(relativePath).normalize();
        if (!target.startsWith(root)) {
            throw new GradleException("README link leaves the repo: " + url);
        }
        Path onDisk = from.resolve(percentDecode(relativePath)).normalize();
        String relative = root.relativize(target).toString().replace('\\', '/');
        String repoUrl = "https://github.com/" + repo;
        if (relative.isEmpty()) {
            return repoUrl + suffix;
        }
        if (Files.isDirectory(onDisk)) {
            return repoUrl + "/tree/" + BASE_REF + "/" + relative + suffix;
        }
        int dot = relative.lastIndexOf('.');
        String extension = dot < 0 ? "" : relative.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (RAW_EXTENSIONS.contains(extension)) {
            return "https://raw.githubusercontent.com/" + repo + "/" + BASE_REF + "/" + relative + suffix;
        }
        return repoUrl + "/blob/" + BASE_REF + "/" + relative + suffix;
    }

    /** Decodes valid %XX escapes and leaves a stray percent sign as it is. */
    private static String percentDecode(String text) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(text.length());
        for (int i = 0; i < text.length(); ) {
            char c = text.charAt(i);
            int high = c == '%' && i + 2 < text.length() ? Character.digit(text.charAt(i + 1), HEX_RADIX) : -1;
            int low = high >= 0 ? Character.digit(text.charAt(i + 2), HEX_RADIX) : -1;
            if (low >= 0) {
                bytes.write(high * HEX_RADIX + low);
                i += 3;
            } else {
                int codePoint = text.codePointAt(i);
                byte[] encoded = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8);
                bytes.write(encoded, 0, encoded.length);
                i += Character.charCount(codePoint);
            }
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }

    private static int indexOfAny(String text, char first, char second) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == first || c == second) {
                return i;
            }
        }
        return -1;
    }
}
