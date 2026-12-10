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
 * GitHub, but the Modrinth page is served from another host where they 404.
 *
 * <p>CommonMark (read only) decides what is a link, image or link reference definition. Each relative destination is
 * replaced in the original text, in the one of these forms the READMEs use: {@code [text](dest)},
 * {@code [text](dest "title")} and {@code [label]: dest}, or {@code href="dest"} and {@code src="dest"} inside an HTML
 * tag. A relative destination written any other way fails the build with its name, because readme-lint governs the
 * shape of the READMEs. Every other byte is left as it was.
 */
final class ReadmeLinks {
    private static final String BASE_REF = "HEAD";
    private static final int HEX_RADIX = 16;
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+");
    private static final Pattern URL_SCHEME = Pattern.compile("^(?:[A-Za-z][A-Za-z0-9+.-]*:|//)");
    private static final Pattern HTML_COMMENT = Pattern.compile("<!--.*?(?:-->|$)", Pattern.DOTALL);
    private static final Pattern HTML_TAG = Pattern.compile(
            "<[A-Za-z][A-Za-z0-9-]*(?:[^<>\"']|\"[^\"]*\"|'[^']*')*>"
    );
    private static final Pattern HTML_ATTRIBUTE = Pattern.compile(
            "(?<![\\w:.-])(href|src|srcset)\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s\"'<>=`]+)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SRCSET_DESCRIPTOR = Pattern.compile("\\d+(?:\\.\\d+)?[xw]");
    private static final Set<String> RAW_EXTENSIONS = Set.of(
            "png", "jpg", "jpeg", "gif", "webp", "svg", "avif", "apng", "bmp", "ico", "mp4", "webm", "mov"
    );
    private static final Parser PARSER = Parser.builder()
            .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
            .build();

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
     * @return the README with every relative link made absolute and every other byte unchanged
     * @throws GradleException when the repo is not owner/name, a relative link leaves the repo, or a relative link is
     *                         not written in one of the supported forms
     */
    static String absolutize(String body, String repo, Path repoRoot, Path readmeDir) {
        if (!REPO.matcher(repo).matches()) {
            throw new GradleException("GitHub repo must be owner/name, got: " + repo);
        }
        Target target = new Target(repo, repoRoot.toAbsolutePath().normalize(), readmeDir.toAbsolutePath().normalize());
        List<Edit> edits = new ArrayList<>();
        collect(PARSER.parse(body), body, target, edits);
        edits.sort(Comparator.comparingInt(Edit::start).reversed());
        StringBuilder out = new StringBuilder(body);
        for (Edit edit : edits) {
            out.replace(edit.start(), edit.end(), edit.text());
        }
        return out.toString();
    }

    private static boolean isRelative(String url) {
        return !url.isEmpty() && !url.startsWith("#") && !URL_SCHEME.matcher(url).find();
    }

    private static void collect(Node node, String body, Target target, List<Edit> edits) {
        if (node instanceof Link link) {
            collectInline(node, link.getDestination(), body, target, edits);
        } else if (node instanceof Image image) {
            collectInline(node, image.getDestination(), body, target, edits);
        } else if (node instanceof LinkReferenceDefinition definition) {
            collectDefinition(definition, body, target, edits);
        } else if (node instanceof HtmlBlock || node instanceof HtmlInline) {
            collectHtml(spanStart(node), body.substring(spanStart(node), spanEnd(node)), target, edits);
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
            collect(child, body, target, edits);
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

    /** A link or image written {@code [text](dest)} or {@code [text](dest "title")}. Reference links are skipped. */
    private static void collectInline(Node node, String destination, String body, Target target, List<Edit> edits) {
        if (!isRelative(destination)) {
            return;
        }
        int start = spanStart(node);
        String source = body.substring(start, spanEnd(node));
        if (source.endsWith("]")) {
            return;
        }
        int found = source.lastIndexOf("](" + destination + ")");
        for (String titleOpen : new String[]{" \"", " '", " ("}) {
            found = Math.max(found, source.lastIndexOf("](" + destination + titleOpen));
        }
        if (found < 0) {
            throw unsupported(destination, "[text](" + destination + ") or [text](" + destination + " \"title\")");
        }
        addEdit(start + found + 2, destination, target, edits);
    }

    /** A definition written {@code [label]: dest} on one line. */
    private static void collectDefinition(LinkReferenceDefinition definition, String body, Target target, List<Edit> edits) {
        String destination = definition.getDestination();
        if (!isRelative(destination)) {
            return;
        }
        int start = spanStart(definition);
        int found = body.substring(start, spanEnd(definition)).indexOf("]: " + destination);
        if (found < 0) {
            throw unsupported(destination, "[label]: " + destination);
        }
        addEdit(start + found + 3, destination, target, edits);
    }

    private static void addEdit(int start, String destination, Target target, List<Edit> edits) {
        edits.add(new Edit(start, start + destination.length(), target.absolute(destination)));
    }

    private static GradleException unsupported(String destination, String form) {
        return new GradleException("Cannot make the README link " + destination + " absolute: write it as " + form
                + " on one line, without escapes or entities in the destination");
    }

    /** The href and src attributes inside the tags of an HTML node, never comments, prose or code between tags. */
    private static void collectHtml(int offset, String html, Target target, List<Edit> edits) {
        Matcher comment = HTML_COMMENT.matcher(html);
        StringBuilder masked = new StringBuilder(html);
        while (comment.find()) {
            masked.replace(comment.start(), comment.end(), " ".repeat(comment.end() - comment.start()));
        }
        Matcher tag = HTML_TAG.matcher(masked);
        while (tag.find()) {
            Matcher attribute = HTML_ATTRIBUTE.matcher(tag.group());
            while (attribute.find()) {
                collectAttribute(
                        offset + tag.start() + attribute.start(2),
                        attribute.group(1).toLowerCase(Locale.ROOT),
                        attribute.group(2),
                        target,
                        edits
                );
            }
        }
    }

    private static void collectAttribute(int valueStart, String name, String raw, Target target, List<Edit> edits) {
        boolean quoted = raw.startsWith("\"") || raw.startsWith("'");
        String value = quoted ? raw.substring(1, raw.length() - 1) : raw;
        if (name.equals("srcset")) {
            for (String token : value.split("\\s+")) {
                String url = token.replaceAll(",+$", "");
                if (!url.isEmpty() && !SRCSET_DESCRIPTOR.matcher(url).matches() && isRelative(url)) {
                    throw unsupported(url, "a src instead of a srcset, or absolute URLs in the srcset");
                }
            }
        } else if (isRelative(value.strip())) {
            if (!raw.startsWith("\"") || !value.equals(value.strip()) || value.contains("&")) {
                throw unsupported(value, name + "=\"path\" with double quotes, no spaces around the value and no entities");
            }
            addEdit(valueStart + 1, value, target, edits);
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
