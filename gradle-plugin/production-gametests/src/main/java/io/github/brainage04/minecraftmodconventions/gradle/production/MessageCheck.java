package io.github.brainage04.minecraftmodconventions.gradle.production;

import com.google.gson.JsonParser;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.file.FileCollection;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.SourceSet;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/** Has a GameTest run collect the mod's messages and fails the run when one is not fit for players. */
final class MessageCheck {
    static final String EXCEPTIONS_FILE = "gradle/message-exceptions.txt";
    private static final String CLASS_SUFFIX = ".class";
    private static final List<String> SHIPPED_SOURCE_SETS = List.of(SourceSet.MAIN_SOURCE_SET_NAME, "client");

    private MessageCheck() {
    }

    static File directory(Project project, String taskName) {
        return project.getLayout().getBuildDirectory().dir("minecraftmodconventions/messages/" + taskName)
                .get().getAsFile();
    }

    static void attach(Project project, Task run) {
        Path directory = directory(project, run.getName()).toPath();
        Project root = project.getRootProject();
        FileCollection classes = shipped(project, true);
        FileCollection resources = shipped(project, false);
        Path exceptions = root.file(EXCEPTIONS_FILE).toPath();
        run.dependsOn(classes);
        run.doFirst("collectMessages", _ -> prepare(directory, classes));
        run.doLast("checkMessages", _ -> check(directory, property(root, "mod_name"),
                translations(resources, property(root, "mod_id")), exceptions));
    }

    private static String property(Project root, String name) {
        Object value = root.findProperty(name);
        if (value == null || value.toString().isBlank()) {
            throw new GradleException("The message check requires project property '" + name + "'.");
        }
        return value.toString().strip();
    }

    /** What ships to players from the loader's project and from {@code :common}. */
    private static FileCollection shipped(Project project, boolean classes) {
        return project.files(project.provider(() -> Stream.of(project, project.getRootProject().findProject(":common"))
                .filter(Objects::nonNull)
                .flatMap(owner -> owner.getExtensions().getByType(JavaPluginExtension.class).getSourceSets().stream())
                .filter(sources -> SHIPPED_SOURCE_SETS.contains(sources.getName()))
                .map(sources -> classes
                        ? sources.getOutput().getClassesDirs() : sources.getResources().getSourceDirectories())
                .toList()));
    }

    private static void prepare(Path directory, FileCollection classes) {
        try {
            Files.createDirectories(directory);
            Files.deleteIfExists(directory.resolve(MessageCollector.MESSAGES_FILE));
            Files.write(directory.resolve(MessageCollector.CLASSES_FILE), classNames(classes));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static List<String> classNames(FileCollection directories) throws IOException {
        List<String> names = new ArrayList<>();
        for (File directory : directories.getFiles()) {
            if (!directory.isDirectory()) {
                continue;
            }
            Path root = directory.toPath();
            try (Stream<Path> files = Files.walk(root)) {
                files.map(file -> root.relativize(file).toString()).filter(file -> file.endsWith(CLASS_SUFFIX))
                        .map(file -> file.substring(0, file.length() - CLASS_SUFFIX.length())
                                .replace(File.separatorChar, '.'))
                        .forEach(names::add);
            }
        }
        return names;
    }

    private static Set<String> translations(FileCollection resources, String modId) {
        Set<String> keys = new HashSet<>();
        for (File directory : resources.getFiles()) {
            Path language = directory.toPath().resolve("assets/" + modId + "/lang/en_us.json");
            if (Files.exists(language)) {
                try {
                    keys.addAll(JsonParser.parseString(Files.readString(language)).getAsJsonObject().keySet());
                } catch (IOException exception) {
                    throw new UncheckedIOException(exception);
                }
            }
        }
        return keys;
    }

    static void check(Path directory, String modName, Set<String> translations, Path exceptionsFile) {
        Path file = directory.resolve(MessageCollector.MESSAGES_FILE);
        if (!Files.exists(file)) {
            throw new GradleException("The GameTest run collected no messages: " + file + " is missing.");
        }
        try {
            List<MessageRules.Allowed> exceptions = Files.exists(exceptionsFile)
                    ? MessageRules.Allowed.parse(Files.readAllLines(exceptionsFile)) : List.of();
            List<String> findings = new MessageRules(modName, translations, exceptions)
                    .findings(Files.readAllLines(file).stream().map(MessageRules.Message::parse).toList());
            if (!findings.isEmpty()) {
                throw new GradleException("Messages that are not fit for players (" + findings.size() + "):\n  "
                        + String.join("\n  ", findings)
                        + "\nFix the text, or name the exception and its reason in " + EXCEPTIONS_FILE + '.');
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
