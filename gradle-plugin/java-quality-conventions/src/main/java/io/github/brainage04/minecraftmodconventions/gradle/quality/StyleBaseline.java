package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The findings that a project already had when it adopted a style rule, kept in {@value #FILE_NAME} as one line per
 * rule and file: {@code rule<TAB>path<TAB>count}. A build fails when a file holds more findings of a rule than its
 * line allows, so the old ones are tolerated and no new one gets in. A project without the file tolerates nothing.
 */
final class StyleBaseline {
    static final String FILE_NAME = "style-baseline.txt";
    static final String UPDATE_PROPERTY = "updateStyleBaseline";

    private static final String SEPARATOR = "\t";
    private static final String COMMENT_PREFIX = "#";
    private static final String HEADER = COMMENT_PREFIX + " Findings that existed when the rules were adopted: rule, file, count.\n"
            + COMMENT_PREFIX + " A file may hold no more findings of a rule than its line allows. Fix findings, then shrink this file\n"
            + COMMENT_PREFIX + " with -P" + UPDATE_PROPERTY + "=true. Never raise a count to make a build pass.\n";
    /** Update-mode tasks of one build run in this JVM and may run at the same time on the one file. */
    private static final Object UPDATE_LOCK = new Object();
    private static final String CHECK_SUFFIX = "Check";
    private static final String ERROR_SEVERITY = "error";

    /** One finding: the rule's name, the project-relative path with {@code /} separators, and where it is. */
    record Hit(String rule, String path, int line, String message) {
        Key key() {
            return new Key(rule, path);
        }

        String describe() {
            return "  " + path + ":" + line + ": [" + rule + "] " + message;
        }
    }

    record Key(String rule, String path) implements Comparable<Key> {
        @Override
        public int compareTo(Key other) {
            int byPath = path.compareTo(other.path);
            return byPath != 0 ? byPath : rule.compareTo(other.rule);
        }
    }

    private StyleBaseline() {
    }

    static Map<Key, Integer> read(Path file) throws IOException {
        Map<Key, Integer> counts = new TreeMap<>();
        if (!Files.isRegularFile(file)) {
            return counts;
        }
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith(COMMENT_PREFIX)) {
                continue;
            }
            String[] fields = line.split(SEPARATOR);
            if (fields.length != 3) {
                throw new GradleException("Malformed line in " + file + ": " + line);
            }
            counts.put(new Key(fields[0], fields[1]), Integer.parseInt(fields[2].trim()));
        }
        return counts;
    }

    static void write(Path file, Map<Key, Integer> counts) throws IOException {
        if (counts.isEmpty()) {
            Files.deleteIfExists(file);
            return;
        }
        StringBuilder text = new StringBuilder(HEADER);
        new TreeMap<>(counts).forEach((key, count) ->
                text.append(key.rule()).append(SEPARATOR).append(key.path()).append(SEPARATOR).append(count).append('\n'));
        Files.writeString(file, text.toString(), StandardCharsets.UTF_8);
    }

    /**
     * The findings of the Checkstyle XML report with project-relative paths: with {@code errors}, those of severity
     * error from any check; otherwise the others whose check is one of {@code rules}.
     */
    static List<Hit> readCheckstyleReport(File report, Path projectDir, Set<String> rules, boolean errors)
            throws Exception {
        List<Hit> hits = new ArrayList<>();
        NodeList files = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(report)
                .getElementsByTagName("file");
        for (int index = 0; index < files.getLength(); index++) {
            Element file = (Element) files.item(index);
            String path = relative(projectDir, Path.of(file.getAttribute("name")));
            NodeList events = file.getElementsByTagName("error");
            for (int event = 0; event < events.getLength(); event++) {
                Element element = (Element) events.item(event);
                String source = element.getAttribute("source");
                String rule = source.substring(source.lastIndexOf('.') + 1);
                rule = rule.endsWith(CHECK_SUFFIX) ? rule.substring(0, rule.length() - CHECK_SUFFIX.length()) : rule;
                boolean isError = element.getAttribute("severity").equals(ERROR_SEVERITY);
                if (errors ? isError : !isError && rules.contains(rule)) {
                    hits.add(new Hit(rule, path, Integer.parseInt(element.getAttribute("line")),
                            element.getAttribute("message")));
                }
            }
        }
        return hits;
    }

    /** Drops the lines of files that no longer exist under {@code projectDir}. */
    static void prune(Path file, Path projectDir) throws IOException {
        synchronized (UPDATE_LOCK) {
            Map<Key, Integer> counts = read(file);
            if (counts.keySet().removeIf(key -> !Files.exists(projectDir.resolve(key.path())))) {
                write(file, counts);
            }
        }
    }

    static String relative(Path projectDir, Path file) {
        return projectDir.toAbsolutePath().normalize().relativize(file.toAbsolutePath().normalize()).toString()
                .replace('\\', '/');
    }

    /**
     * Compares the findings of {@code scanned} files with the baseline of the rules this run owns, and fails on any
     * file that holds more of a rule than the baseline allows. With {@code update} it rewrites those lines instead.
     *
     * @param ignoreBaseline {@code -PstrictStyle}: every finding counts
     */
    static void enforce(
            Path baselineFile, Path projectDir, Collection<Hit> hits, Set<String> ownedRules,
            Collection<String> scannedPaths, boolean update, boolean ignoreBaseline, List<String> otherFailures,
            String guidance, Logger logger) throws IOException {
        if (!otherFailures.isEmpty()) {
            throw new GradleException("Style errors:\n" + String.join("\n", otherFailures) + "\n\n" + guidance);
        }
        Map<Key, List<Hit>> found = new TreeMap<>();
        for (Hit hit : hits) {
            found.computeIfAbsent(hit.key(), _ -> new ArrayList<>()).add(hit);
        }
        if (update) {
            synchronized (UPDATE_LOCK) {
                Map<Key, Integer> baseline = read(baselineFile);
                baseline.keySet().removeIf(key -> ownedRules.contains(key.rule())
                        && (scannedPaths.contains(key.path()) || !Files.exists(projectDir.resolve(key.path()))));
                found.forEach((key, list) -> baseline.put(key, list.size()));
                write(baselineFile, baseline);
                logger.lifecycle("Style baseline updated: {} ({} entries)", baselineFile, baseline.size());
            }
            return;
        }
        Map<Key, Integer> baseline = read(baselineFile);
        List<String> failures = new ArrayList<>();
        int slack = 0;
        for (Map.Entry<Key, List<Hit>> entry : found.entrySet()) {
            int allowed = ignoreBaseline ? 0 : baseline.getOrDefault(entry.getKey(), 0);
            if (entry.getValue().size() > allowed) {
                failures.add("  " + entry.getKey().path() + " [" + entry.getKey().rule() + "]: "
                        + entry.getValue().size() + " findings, the baseline allows " + allowed);
                entry.getValue().forEach(hit -> failures.add("  " + hit.describe()));
            }
        }
        if (!ignoreBaseline) {
            for (Map.Entry<Key, Integer> entry : baseline.entrySet()) {
                if (ownedRules.contains(entry.getKey().rule()) && scannedPaths.contains(entry.getKey().path())
                        && found.getOrDefault(entry.getKey(), List.of()).size() < entry.getValue()) {
                    slack++;
                }
            }
        }
        if (slack > 0) {
            logger.lifecycle("The style baseline allows more findings than {} file/rule pair(s) hold now; "
                    + "shrink it with -P{}=true so they cannot come back.", slack, UPDATE_PROPERTY);
        }
        if (!failures.isEmpty()) {
            throw new GradleException("New style findings beyond the baseline (" + FILE_NAME + "):\n"
                    + String.join("\n", failures) + "\n\n" + guidance);
        }
    }
}
