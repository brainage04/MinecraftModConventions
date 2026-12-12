package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.DefaultTask;
import org.gradle.api.Project;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.logging.Logger;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class SourceCheckSupport {
    static final Set<String> MOD_SOURCE_SETS = Set.of("main", "client");
    private static final String JAVA_SUFFIX = ".java";

    @FunctionalInterface
    interface FindingFactory<M, F> {
        F create(int line, String source, boolean missingReason, M match);
    }

    @FunctionalInterface
    interface FileScanner {
        void scan(String relativePath, List<String> lines, List<String> hits);
    }

    private SourceCheckSupport() {
    }

    static List<Pattern> loadPatterns(Class<?> owner, String resource, String requiredGroup) {
        try (InputStream input = owner.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IllegalStateException("Missing resource " + resource);
            }
            return PatternFile.parse(
                    new String(input.readAllBytes(), StandardCharsets.UTF_8), resource, requiredGroup);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    static <M, F> List<F> scanLinesWithOptOut(
            List<String> lines,
            Pattern optOutPattern,
            Function<String, M> matcher,
            FindingFactory<M, F> factory
    ) {
        JavaSourceLine lexer = new JavaSourceLine();
        List<F> findings = new ArrayList<>();
        Boolean previousOptOut = null;
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            lexer.split(line);
            Boolean optOut = parseOptOut(optOutPattern, lexer.comment());
            M match = matcher.apply(lexer.code());
            if (match != null) {
                boolean reasoned = Boolean.TRUE.equals(optOut) || Boolean.TRUE.equals(previousOptOut);
                if (!reasoned) {
                    findings.add(factory.create(
                            index + 1, line.strip(), optOut != null || previousOptOut != null, match));
                }
            }
            previousOptOut = optOut;
        }
        return findings;
    }

    static boolean matchesAny(List<Pattern> patterns, String code) {
        for (Pattern pattern : patterns) {
            if (pattern.matcher(code).find()) {
                return true;
            }
        }
        return false;
    }

    private static Boolean parseOptOut(Pattern optOutPattern, String comment) {
        Matcher marker = optOutPattern.matcher(comment);
        return marker.matches() ? !marker.group(1).isBlank() : null;
    }

    static List<File> sortedJavaFiles(ConfigurableFileCollection sources) {
        return sources.getAsFileTree().getFiles().stream()
                .filter(file -> file.getName().endsWith(JAVA_SUFFIX))
                .sorted(Comparator.comparing(File::getPath))
                .toList();
    }

    static void runReportCheck(
            ConfigurableFileCollection sources,
            Property<String> rootDirectory,
            RegularFileProperty report,
            Logger logger,
            String warningHeading,
            String guidance,
            FileScanner scanner
    ) throws IOException {
        Path root = Path.of(rootDirectory.get());
        List<String> hits = new ArrayList<>();
        for (File file : sortedJavaFiles(sources)) {
            String path = root.relativize(file.toPath().toAbsolutePath()).toString();
            scanner.scan(path, Files.readAllLines(file.toPath(), StandardCharsets.UTF_8), hits);
        }
        Files.writeString(report.get().getAsFile().toPath(),
                hits.isEmpty() ? "" : String.join("\n", hits) + "\n");
        if (!hits.isEmpty()) {
            logger.warn(warningHeading + "\n" + String.join("\n", hits) + "\n\n" + guidance);
        }
    }

    static <T extends DefaultTask> void registerModSourceCheck(
            Project project,
            String taskName,
            Class<T> taskType,
            String description,
            Function<T, ConfigurableFileCollection> sourcesAccessor,
            Consumer<T> configureTask
    ) {
        project.getPluginManager().withPlugin("java", _ -> {
            if (project.getTasks().getNames().contains(taskName)) {
                return;
            }
            TaskProvider<T> check = project.getTasks().register(taskName, taskType, task -> {
                task.setGroup("verification");
                task.setDescription(description);
                configureTask.accept(task);
            });
            project.getExtensions().getByType(SourceSetContainer.class)
                    .matching(sourceSet -> MOD_SOURCE_SETS.contains(sourceSet.getName()))
                    .all(sourceSet -> check.configure(task -> sourcesAccessor.apply(task).from(sourceSet.getJava())));
            project.getTasks().named("check").configure(task -> task.dependsOn(check));
        });
    }
}
