package io.github.brainage04.minecraftmodconventions.gradle.modpublishing.modrinth;

import org.commonmark.Extension;
import org.commonmark.ext.gfm.tables.TablesExtension;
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
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites repo-relative Markdown links of a README to absolute GitHub URLs. The repo keeps relative links so they work
 * on GitHub, but the Modrinth page is served from another host where they 404.
 *
 * <p>CommonMark (read only) decides what is a link, image or link reference definition. The relative destination of each
 * is replaced in the original text, where it sits at the end of the node: {@code [text](dest)}, with a title
 * {@code [text](dest "title")}, in angle brackets {@code [text](<dest>)}, or {@code [label]: dest}. A relative
 * destination written any other way fails the build with its name, because readme-lint governs the shape of the READMEs.
 * Every other byte is left as it was. Relative links inside raw HTML are not rewritten, each one is reported as a warning.
 */
final class ReadmeLinks {
    private static final String BASE_REF = "HEAD";
    private static final int HEX_RADIX = 16;
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+");
    private static final Pattern URL_SCHEME = Pattern.compile("^(?:[A-Za-z][A-Za-z0-9+.-]*:|//)");
    private static final Pattern DEFINITION_LABEL = Pattern.compile("(?s)\\[.*]:\\s*");
    private static final Pattern HTML_LINK_ATTRIBUTE = Pattern.compile(
            "(?<![\\w:.-])(?:href|src)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'<>=`]+))",
            Pattern.CASE_INSENSITIVE
    );
    private static final Set<String> RAW_EXTENSIONS = Set.of(
            "png", "jpg", "jpeg", "gif", "webp", "svg", "avif", "apng", "bmp", "ico", "mp4", "webm", "mov"
    );
    private static final List<Extension> PARSE_ONLY_EXTENSIONS = List.of(TablesExtension.create());
    private static final Parser PARSER = Parser.builder()
            .extensions(PARSE_ONLY_EXTENSIONS)
            .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
            .build();

    private ReadmeLinks() {
    }

    record Edit(int start, int end, String text) {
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
     * @param warn       receives one message for each relative link in raw HTML, which is not rewritten
     * @return the README with every relative Markdown link made absolute and every other byte unchanged
     * @throws GradleException when the repo is not owner/name, a relative link leaves the repo, or a relative link is
     *                         not written in one of the supported forms
     */
    static String absolutize(String body, String repo, Path repoRoot, Path readmeDir, Consumer<String> warn) {
        if (!REPO.matcher(repo).matches()) {
            throw new GradleException("GitHub repo must be owner/name, got: " + repo);
        }
        Target target = new Target(repo, repoRoot.toAbsolutePath().normalize(), readmeDir.toAbsolutePath().normalize());
        List<Edit> edits = new ArrayList<>();
        collect(PARSER.parse(body), body, target, edits, warn);
        edits.sort(Comparator.comparingInt(Edit::start));
        requireDisjoint(edits);
        StringBuilder out = new StringBuilder(body);
        for (int i = edits.size() - 1; i >= 0; i--) {
            out.replace(edits.get(i).start(), edits.get(i).end(), edits.get(i).text());
        }
        return out.toString();
    }

    /** @param edits sorted by start */
    static void requireDisjoint(List<Edit> edits) {
        for (int i = 1; i < edits.size(); i++) {
            if (edits.get(i).start() < edits.get(i - 1).end()) {
                throw new GradleException("Two README link rewrites overlap at offset " + edits.get(i).start());
            }
        }
    }

    private static boolean isRelative(String url) {
        return !url.isEmpty() && !url.startsWith("#") && !URL_SCHEME.matcher(url).find();
    }

    private static void collect(Node node, String body, Target target, List<Edit> edits, Consumer<String> warn) {
        if (node instanceof Link link) {
            collectDestination(node, link.getDestination(), link.getTitle(), false, body, target, edits);
        } else if (node instanceof Image image) {
            collectDestination(node, image.getDestination(), image.getTitle(), false, body, target, edits);
        } else if (node instanceof LinkReferenceDefinition definition) {
            collectDestination(node, definition.getDestination(), definition.getTitle(), true, body, target, edits);
        } else if (node instanceof HtmlBlock || node instanceof HtmlInline) {
            warnAboutRelativeHtmlLinks(node, body, warn);
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
            collect(child, body, target, edits, warn);
        }
    }

    /** A warning only: a simple pattern finds the href and src values, nothing is edited. */
    private static void warnAboutRelativeHtmlLinks(Node node, String body, Consumer<String> warn) {
        Matcher attribute = HTML_LINK_ATTRIBUTE.matcher(body.substring(spanStart(node), spanEnd(node)));
        while (attribute.find()) {
            for (int group = 1; group <= 3; group++) {
                String value = attribute.group(group);
                if (value != null && isRelative(value.strip())) {
                    warn.accept("README line " + (requireSpans(node).get(0).getLineIndex() + 1) + ": raw HTML links to "
                            + value + ", which is not rewritten and will not work on Modrinth, write it as an absolute URL");
                }
            }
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

    /**
     * Finds the destination at the end of the node's own source text and queues its replacement. A link or image must
     * end in {@code ](dest)}, a definition in {@code ]: dest}, either with the title written after one space.
     * Reference links and shortcut references end in {@code ]} and have no destination of their own.
     */
    private static void collectDestination(
            Node node, String destination, String title, boolean definition, String body, Target target, List<Edit> edits
    ) {
        if (!isRelative(destination)) {
            return;
        }
        int nodeStart = spanStart(node);
        String source = body.substring(nodeStart, spanEnd(node)).stripTrailing();
        if (!definition && source.endsWith("]")) {
            return;
        }
        for (boolean angle : new boolean[]{false, true}) {
            String written = angle ? "<" + destination + ">" : destination;
            for (String titlePart : titleWrittenAs(title)) {
                String tail = written + titlePart + (definition ? "" : ")");
                if (!source.endsWith(tail)) {
                    continue;
                }
                int tailStart = source.length() - tail.length();
                String before = source.substring(0, tailStart);
                if (definition ? DEFINITION_LABEL.matcher(before).matches() : before.endsWith("](")) {
                    int start = nodeStart + tailStart + (angle ? 1 : 0);
                    edits.add(new Edit(start, start + destination.length(), target.absolute(destination)));
                    return;
                }
            }
        }
        throw new GradleException("Cannot make the README link " + destination + " absolute: write it as [text]("
                + destination + "), [text](" + destination + " \"title\") or [label]: " + destination
                + " on one line, without escapes or entities in the destination");
    }

    /** The ways the title can follow the destination: nothing, or one space and a quoted or parenthesised title. */
    private static List<String> titleWrittenAs(String title) {
        if (title == null) {
            return List.of("");
        }
        List<String> forms = new ArrayList<>();
        for (String[] quotes : new String[][]{{"\"", "\""}, {"'", "'"}, {"(", ")"}}) {
            String escaped = title.replace("\\", "\\\\");
            for (String quote : quotes[0].equals(quotes[1]) ? List.of(quotes[0]) : List.of(quotes[0], quotes[1])) {
                escaped = escaped.replace(quote, "\\" + quote);
            }
            forms.add(" " + quotes[0] + title + quotes[1]);
            forms.add(" " + quotes[0] + escaped + quotes[1]);
        }
        return forms;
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
        Path onDisk = decodedPath(from, relativePath, url, root);
        if (!Files.exists(onDisk)) {
            throw new GradleException("README link points to a path that does not exist: " + url);
        }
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

    /** The path the link names on disk, with %XX escapes decoded, which must also stay inside the repo. */
    private static Path decodedPath(Path from, String relativePath, String url, Path root) {
        Path onDisk;
        try {
            onDisk = from.resolve(percentDecode(relativePath)).normalize();
        } catch (InvalidPathException e) {
            throw new GradleException("README link is not a valid path: " + url, e);
        }
        if (!onDisk.startsWith(root)) {
            throw new GradleException("README link leaves the repo: " + url);
        }
        return onDisk;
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
