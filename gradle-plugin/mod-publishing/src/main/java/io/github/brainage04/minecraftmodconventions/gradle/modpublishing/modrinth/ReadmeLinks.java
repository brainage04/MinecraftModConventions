package io.github.brainage04.minecraftmodconventions.gradle.modpublishing.modrinth;

import org.gradle.api.GradleException;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites repo-relative links of a README to absolute GitHub URLs. The repo keeps relative links so they work on
 * GitHub, but the Modrinth page is served from another host where they 404. Code spans, fenced code blocks and HTML
 * comments are left alone.
 */
final class ReadmeLinks {
    private static final String BASE_REF = "HEAD";
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+");
    private static final Pattern REFERENCE_DEFINITION = Pattern.compile(
            "^ {0,3}\\[[^\\]\\n]+\\]:[ \\t]*(<[^<>\\n]*>|[^\\s<]\\S*)"
                    + "(?:[ \\t]+(?:\"[^\"\\n]*\"|'[^'\\n]*'|\\([^)\\n]*\\)))?[ \\t]*$",
            Pattern.MULTILINE
    );
    private static final Pattern HTML_ATTRIBUTE = Pattern.compile(
            "(?<![\\w:.-])(href|src|srcset)[ \\t]*=[ \\t]*(?:\"([^\"]*)\"|'([^']*)')",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern URL_SCHEME = Pattern.compile("^(?:[A-Za-z][A-Za-z0-9+.-]*:|//)");
    private static final Pattern FENCE_OPEN = Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");
    private static final Set<String> RAW_EXTENSIONS = Set.of(
            "png", "jpg", "jpeg", "gif", "webp", "svg", "avif", "apng", "bmp", "ico", "mp4", "webm", "mov"
    );

    private ReadmeLinks() {
    }

    private record Edit(int start, int end, String url) {
    }

    /**
     * @param body       README Markdown
     * @param repo       GitHub repo as owner/name
     * @param repoRoot   repo root, the base of root-relative links and the bound every link must stay inside
     * @param readmeDir  directory the README sits in, the base of the other relative links
     * @throws GradleException when the repo is not owner/name or a relative link leaves the repo
     */
    static String absolutize(String body, String repo, Path repoRoot, Path readmeDir) {
        if (!REPO.matcher(repo).matches()) {
            throw new GradleException("GitHub repo must be owner/name, got: " + repo);
        }
        Path root = repoRoot.toAbsolutePath().normalize();
        Path base = readmeDir.toAbsolutePath().normalize();
        boolean[] skip = skippedRanges(body);
        List<Edit> edits = new ArrayList<>();
        collectInline(body, skip, edits);
        collectReferences(body, skip, edits);
        collectHtml(body, skip, edits);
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

    /** Marks fenced code blocks, code spans and HTML comments. */
    private static boolean[] skippedRanges(String body) {
        int length = body.length();
        boolean[] skip = new boolean[length];
        boolean[] fenceLine = new boolean[length + 1];
        String fence = null;
        int lineStart = 0;
        while (lineStart < length) {
            int lineEnd = body.indexOf('\n', lineStart);
            lineEnd = lineEnd < 0 ? length : lineEnd;
            String line = body.substring(lineStart, lineEnd);
            boolean inFence = fence != null;
            if (fence == null) {
                Matcher open = FENCE_OPEN.matcher(line);
                if (open.matches() && !(open.group(1).charAt(0) == '`' && open.group(2).indexOf('`') >= 0)) {
                    fence = open.group(1);
                    inFence = true;
                }
            } else if (closesFence(line, fence)) {
                fence = null;
            }
            if (inFence) {
                Arrays.fill(skip, lineStart, lineEnd, true);
                fenceLine[lineStart] = true;
            }
            lineStart = lineEnd + 1;
        }

        int i = 0;
        while (i < length) {
            if (skip[i]) {
                i++;
                continue;
            }
            char c = body.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c == '`') {
                int run = 1;
                while (i + run < length && body.charAt(i + run) == '`') {
                    run++;
                }
                int close = findClosingRun(body, skip, fenceLine, i + run, run);
                if (close < 0) {
                    i += run;
                } else {
                    Arrays.fill(skip, i, close + run, true);
                    i = close + run;
                }
            } else if (body.startsWith("<!--", i)) {
                int end = body.indexOf("-->", i + 4);
                int stop = end < 0 ? length : end + 3;
                Arrays.fill(skip, i, stop, true);
                i = stop;
            } else {
                i++;
            }
        }
        return skip;
    }

    private static boolean closesFence(String line, String fence) {
        int indent = 0;
        while (indent < line.length() && indent < 3 && line.charAt(indent) == ' ') {
            indent++;
        }
        int run = 0;
        while (indent + run < line.length() && line.charAt(indent + run) == fence.charAt(0)) {
            run++;
        }
        return run >= fence.length() && line.substring(indent + run).isBlank();
    }

    /** Finds a backtick run of exactly {@code run} characters within the paragraph, or -1. */
    private static int findClosingRun(String body, boolean[] skip, boolean[] fenceLine, int from, int run) {
        int length = body.length();
        int i = from;
        while (i < length) {
            if (fenceLine[i] || (body.charAt(i) == '\n' && i + 1 < length && isBlankLineAt(body, i + 1))) {
                return -1;
            }
            if (body.charAt(i) == '`') {
                int found = 1;
                while (i + found < length && body.charAt(i + found) == '`') {
                    found++;
                }
                if (found == run) {
                    return i;
                }
                i += found;
            } else {
                i++;
            }
        }
        return -1;
    }

    private static boolean isBlankLineAt(String body, int lineStart) {
        int end = body.indexOf('\n', lineStart);
        end = end < 0 ? body.length() : end;
        return body.substring(lineStart, end).isBlank();
    }

    /** Inline links and images: the destination after {@code ](}, with balanced parentheses and an optional title. */
    private static void collectInline(String body, boolean[] skip, List<Edit> edits) {
        int length = body.length();
        int i = body.indexOf("](");
        while (i >= 0) {
            if (!skip[i]) {
                int p = skipBlanks(body, i + 2);
                int start;
                int end;
                if (p < length && body.charAt(p) == '<') {
                    int close = p + 1;
                    while (close < length && body.charAt(close) != '>' && body.charAt(close) != '<'
                            && body.charAt(close) != '\n') {
                        close++;
                    }
                    if (close >= length || body.charAt(close) != '>') {
                        i = body.indexOf("](", i + 2);
                        continue;
                    }
                    start = p + 1;
                    end = close;
                    p = close + 1;
                } else {
                    start = p;
                    int depth = 0;
                    while (p < length && !Character.isWhitespace(body.charAt(p))) {
                        char c = body.charAt(p);
                        if (c == '\\') {
                            p++;
                        } else if (c == '(') {
                            depth++;
                        } else if (c == ')') {
                            if (depth == 0) {
                                break;
                            }
                            depth--;
                        }
                        p++;
                    }
                    p = Math.min(p, length);
                    end = p;
                }
                if (end > start && closesLink(body, p)) {
                    edits.add(new Edit(start, end, body.substring(start, end)));
                }
            }
            i = body.indexOf("](", i + 2);
        }
    }

    /** True when an optional title and the closing parenthesis follow position {@code from}. */
    private static boolean closesLink(String body, int from) {
        int length = body.length();
        int p = skipBlanks(body, from);
        if (p < length && body.charAt(p) == ')') {
            return true;
        }
        if (p >= length || (body.charAt(p) != '"' && body.charAt(p) != '\'' && body.charAt(p) != '(')) {
            return false;
        }
        char open = body.charAt(p);
        char close = open == '(' ? ')' : open;
        int q = body.indexOf(close, p + 1);
        if (q < 0) {
            return false;
        }
        q = skipBlanks(body, q + 1);
        return q < length && body.charAt(q) == ')';
    }

    private static int skipBlanks(String body, int from) {
        int p = from;
        while (p < body.length() && Character.isWhitespace(body.charAt(p))) {
            p++;
        }
        return p;
    }

    private static void collectReferences(String body, boolean[] skip, List<Edit> edits) {
        Matcher matcher = REFERENCE_DEFINITION.matcher(body);
        while (matcher.find()) {
            if (skip[matcher.start()]) {
                continue;
            }
            int start = matcher.start(1);
            int end = matcher.end(1);
            if (body.charAt(start) == '<') {
                start++;
                end--;
            }
            edits.add(new Edit(start, end, body.substring(start, end)));
        }
    }

    private static void collectHtml(String body, boolean[] skip, List<Edit> edits) {
        Matcher matcher = HTML_ATTRIBUTE.matcher(body);
        while (matcher.find()) {
            if (skip[matcher.start()]) {
                continue;
            }
            int group = matcher.start(2) >= 0 ? 2 : 3;
            int valueStart = matcher.start(group);
            String value = matcher.group(group);
            if (matcher.group(1).equalsIgnoreCase("srcset")) {
                int offset = 0;
                for (String candidate : value.split(",", -1)) {
                    addToken(candidate, valueStart + offset, edits);
                    offset += candidate.length() + 1;
                }
            } else {
                addToken(value, valueStart, edits);
            }
        }
    }

    /** Adds the first whitespace-delimited token of {@code text}, which starts at {@code offset} in the body. */
    private static void addToken(String text, int offset, List<Edit> edits) {
        int start = 0;
        while (start < text.length() && Character.isWhitespace(text.charAt(start))) {
            start++;
        }
        int end = start;
        while (end < text.length() && !Character.isWhitespace(text.charAt(end))) {
            end++;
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
        Path onDisk = from.resolve(URLDecoder.decode(relativePath.replace("+", "%2B"), StandardCharsets.UTF_8))
                .normalize();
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
