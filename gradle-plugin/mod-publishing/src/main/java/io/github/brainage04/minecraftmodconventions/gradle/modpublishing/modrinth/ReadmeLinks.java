package io.github.brainage04.minecraftmodconventions.gradle.modpublishing.modrinth;

import org.gradle.api.GradleException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites repository-relative links of a README to absolute GitHub URLs. The repository keeps relative links so they
 * work on GitHub, but the Modrinth page is served from another host where they 404.
 */
final class ReadmeLinks {
    private static final Pattern INLINE_DESTINATION = Pattern.compile("(\\]\\()(<[^>]*>|[^)\\s]*)");
    private static final Pattern REFERENCE_DEFINITION = Pattern.compile("^(\\s{0,3}\\[[^\\]]+\\]:\\s*)(<[^>]*>|\\S+)");
    private static final Pattern HTML_ATTRIBUTE = Pattern.compile("(\\b(?:href|src)=([\"']))([^\"']*)(\\2)");
    private static final Pattern URL_SCHEME = Pattern.compile("^(?:[A-Za-z][A-Za-z0-9+.-]*:|//)");
    private static final Pattern FENCE = Pattern.compile("^\\s{0,3}(`{3,}|~{3,})");
    private static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "gif", "webp", "svg");

    private ReadmeLinks() {
    }

    /**
     * @param body       README Markdown
     * @param repository GitHub repository as owner/name
     * @param root       directory the README sits in, the base of its relative links and of the repository root
     * @throws GradleException when a relative link leaves the repository
     */
    static String absolutize(String body, String repository, Path root) {
        Path base = root.toAbsolutePath().normalize();
        StringBuilder out = new StringBuilder(body.length() + 256);
        String fence = null;
        for (String line : body.split("(?<=\n)")) {
            Matcher fenceMatcher = FENCE.matcher(line);
            if (fence != null) {
                if (fenceMatcher.find() && fenceMatcher.group(1).charAt(0) == fence.charAt(0)
                        && fenceMatcher.group(1).length() >= fence.length()) {
                    fence = null;
                }
                out.append(line);
            } else if (fenceMatcher.find()) {
                fence = fenceMatcher.group(1);
                out.append(line);
            } else {
                out.append(rewriteLine(line, repository, base));
            }
        }
        return out.toString();
    }

    private static String rewriteLine(String line, String repository, Path base) {
        String[] parts = line.split("`", -1);
        StringBuilder out = new StringBuilder(line.length() + 64);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                out.append('`');
            }
            out.append(i % 2 == 0 ? rewriteText(parts[i], repository, base) : parts[i]);
        }
        return out.toString();
    }

    private static String rewriteText(String text, String repository, Path base) {
        String result = replace(INLINE_DESTINATION, text, 2, repository, base);
        result = replace(REFERENCE_DEFINITION, result, 2, repository, base);
        return replace(HTML_ATTRIBUTE, result, 3, repository, base);
    }

    private static String replace(Pattern pattern, String text, int group, String repository, Path base) {
        Matcher matcher = pattern.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String destination = matcher.group(group);
            boolean angle = destination.startsWith("<");
            String url = angle ? destination.substring(1, destination.length() - 1) : destination;
            String rewritten = absoluteUrl(url, repository, base);
            String replacement = text.substring(matcher.start(), matcher.start(group))
                    + (angle ? "<" + rewritten + ">" : rewritten)
                    + text.substring(matcher.end(group), matcher.end());
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String absoluteUrl(String url, String repository, Path base) {
        if (url.isEmpty() || url.startsWith("#") || URL_SCHEME.matcher(url).find()) {
            return url;
        }
        int suffixStart = indexOfAny(url, '#', '?');
        String path = suffixStart < 0 ? url : url.substring(0, suffixStart);
        String suffix = suffixStart < 0 ? "" : url.substring(suffixStart);
        if (path.isEmpty()) {
            return url;
        }
        Path target = (path.startsWith("/") ? base.resolve(path.substring(1)) : base.resolve(path)).normalize();
        if (!target.startsWith(base)) {
            throw new GradleException("README link leaves the repository: " + url);
        }
        String relative = base.relativize(target).toString().replace('\\', '/');
        if (relative.isEmpty()) {
            return "https://github.com/" + repository + suffix;
        }
        if (Files.isDirectory(target)) {
            return "https://github.com/" + repository + "/tree/HEAD/" + relative + suffix;
        }
        int dot = relative.lastIndexOf('.');
        String extension = dot < 0 ? "" : relative.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (IMAGE_EXTENSIONS.contains(extension)) {
            return "https://raw.githubusercontent.com/" + repository + "/HEAD/" + relative + suffix;
        }
        return "https://github.com/" + repository + "/blob/HEAD/" + relative + suffix;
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
