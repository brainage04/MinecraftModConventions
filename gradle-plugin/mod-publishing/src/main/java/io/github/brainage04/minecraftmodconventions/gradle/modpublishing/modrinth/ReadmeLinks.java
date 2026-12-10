package io.github.brainage04.minecraftmodconventions.gradle.modpublishing.modrinth;

import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.Node;
import org.commonmark.node.SourceSpan;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.gradle.api.GradleException;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites repo-relative links of a README to absolute GitHub URLs. The repo keeps relative links so they work on
 * GitHub, but the Modrinth page is served from another host where they 404. CommonMark decides what is a link, so
 * code spans, fenced code, HTML comments and prose are never touched, and every byte outside a destination stays as it
 * was.
 */
final class ReadmeLinks {
    private static final String BASE_REF = "HEAD";
    private static final int HEX_RADIX = 16;
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+");
    private static final Pattern HTML_ATTRIBUTE = Pattern.compile(
            "(?<![\\w:.-])(href|src|srcset)[ \\t]*=[ \\t]*(?:\"([^\"]*)\"|'([^']*)')",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern URL_SCHEME = Pattern.compile("^(?:[A-Za-z][A-Za-z0-9+.-]*:|//)");
    private static final Set<String> RAW_EXTENSIONS = Set.of(
            "png", "jpg", "jpeg", "gif", "webp", "svg", "avif", "apng", "bmp", "ico", "mp4", "webm", "mov"
    );
    private static final Parser PARSER = Parser.builder()
            .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
            .build();

    private ReadmeLinks() {
    }

    private record Edit(int start, int end, String url) {
    }

    /**
     * @param body       README Markdown
     * @param repo       GitHub repo as owner/name
     * @param repoRoot   repo root, the base of root-relative links and the bound every link must stay inside
     * @param readmeDir  directory the README sits in, the base of the other relative links
     * @throws GradleException when the repo is not owner/name, a relative link leaves the repo, or the source text
     *                         of a destination differs from the parsed one (escapes or entities)
     */
    static String absolutize(String body, String repo, Path repoRoot, Path readmeDir) {
        if (!REPO.matcher(repo).matches()) {
            throw new GradleException("GitHub repo must be owner/name, got: " + repo);
        }
        Path root = repoRoot.toAbsolutePath().normalize();
        Path base = readmeDir.toAbsolutePath().normalize();
        List<Edit> edits = new ArrayList<>();
        collect(PARSER.parse(body), body, edits);
        edits.sort(Comparator.comparingInt(Edit::start));

        StringBuilder out = new StringBuilder(body.length() + 256);
        int cursor = 0;
        for (Edit edit : edits) {
            out.append(body, cursor, edit.start());
            out.append(absoluteUrl(edit.url(), repo, root, base));
            cursor = edit.end();
        }
        out.append(body, cursor, body.length());
        return out.toString();
    }

    private static void collect(Node node, String body, List<Edit> edits) {
        if (node instanceof Link || node instanceof Image) {
            collectInlineLink(node, body, edits);
        } else if (node instanceof LinkReferenceDefinition definition) {
            collectDefinition(definition, body, edits);
        } else if (node instanceof HtmlInline inline) {
            collectHtml(node, inline.getLiteral(), body, edits);
        } else if (node instanceof HtmlBlock block) {
            collectHtml(node, block.getLiteral(), body, edits);
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
            collect(child, body, edits);
        }
    }

    private static int spanStart(Node node) {
        return requireSpans(node).get(0).getInputIndex();
    }

    private static int spanEnd(Node node) {
        List<SourceSpan> spans = requireSpans(node);
        SourceSpan last = spans.get(spans.size() - 1);
        return last.getInputIndex() + last.getLength();
    }

    private static List<SourceSpan> requireSpans(Node node) {
        if (node.getSourceSpans().isEmpty()) {
            throw new GradleException("The Markdown parser gave no source position for " + node.getClass().getSimpleName());
        }
        return node.getSourceSpans();
    }

    /** Inline links and images. Reference links, shortcut references and autolinks have no {@code ](} and are skipped. */
    private static void collectInlineLink(Node node, String body, List<Edit> edits) {
        String destination = node instanceof Link link ? link.getDestination() : ((Image) node).getDestination();
        if (destination.isEmpty()) {
            return;
        }
        int end = spanEnd(node);
        int from = node.getLastChild() == null ? spanStart(node) + 1 : spanEnd(node.getLastChild());
        int open = body.indexOf("](", from);
        if (open < 0 || open >= end) {
            return;
        }
        addDestination(body, open + 2, end, destination, edits);
    }

    private static void collectDefinition(LinkReferenceDefinition definition, String body, List<Edit> edits) {
        int end = spanEnd(definition);
        int close = spanStart(definition);
        do {
            close = body.indexOf("]:", close + 1);
        } while (close > 0 && close < end && body.charAt(close - 1) == '\\');
        if (close < 0 || close >= end) {
            throw new GradleException("Cannot find the label of a README link reference definition");
        }
        addDestination(body, close + 2, end, definition.getDestination(), edits);
    }

    /** Finds the destination text in the source: nothing but whitespace and one {@code <} may precede it. */
    private static void addDestination(String body, int from, int end, String destination, List<Edit> edits) {
        int start = body.indexOf(destination, from);
        if (start < 0 || start + destination.length() > end || !body.substring(from, start).matches("\\s*<?\\s*")) {
            throw new GradleException("Cannot locate the README link destination in the source: " + destination
                    + " (escapes and entities in a link destination are not supported)");
        }
        edits.add(new Edit(start, start + destination.length(), destination));
    }

    private static void collectHtml(Node node, String literal, String body, List<Edit> edits) {
        if (literal.startsWith("<!--")) {
            return;
        }
        Matcher matcher = HTML_ATTRIBUTE.matcher(body);
        matcher.region(spanStart(node), spanEnd(node));
        while (matcher.find()) {
            int group = matcher.start(2) >= 0 ? 2 : 3;
            int valueStart = matcher.start(group);
            String value = matcher.group(group);
            if (matcher.group(1).equalsIgnoreCase("srcset")) {
                int offset = 0;
                for (String candidate : value.split(",", -1)) {
                    addToken(candidate, valueStart + offset, true, edits);
                    offset += candidate.length() + 1;
                }
            } else {
                addToken(value, valueStart, false, edits);
            }
        }
    }

    /** Adds {@code text} trimmed, or only its first word for a srcset candidate, which starts at {@code offset}. */
    private static void addToken(String text, int offset, boolean firstWordOnly, List<Edit> edits) {
        int start = 0;
        while (start < text.length() && Character.isWhitespace(text.charAt(start))) {
            start++;
        }
        int end = text.length();
        if (firstWordOnly) {
            end = start;
            while (end < text.length() && !Character.isWhitespace(text.charAt(end))) {
                end++;
            }
        } else {
            while (end > start && Character.isWhitespace(text.charAt(end - 1))) {
                end--;
            }
        }
        if (end > start) {
            edits.add(new Edit(offset + start, offset + end, text.substring(start, end)));
        }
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
                byte[] encoded = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                bytes.write(encoded, 0, encoded.length);
                i++;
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
