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
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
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

    /** Registers the tasks around a run; {@link #surround} orders them, so the run's own actions stay as they are. */
    static void register(Project project, String runName) {
        Path directory = directory(project, runName).toPath();
        Project root = project.getRootProject();
        FileCollection classes = shipped(project, true);
        FileCollection resources = shipped(project, false);
        Path exceptions = root.file(EXCEPTIONS_FILE).toPath();
        project.getTasks().register(collectTask(runName), task -> {
            task.setDescription("Names the mod's classes, whose messages " + runName + " collects.");
            task.dependsOn(classes);
            task.doLast(_ -> prepare(directory, classes, translations(resources, property(root, "mod_id"))));
        });
        project.getTasks().register(checkTask(runName), task -> {
            task.setDescription("Fails when a message of " + runName + " is not fit for players.");
            task.onlyIf("the GameTests passed", _ -> passed(project.getTasks().getByName(runName)));
            task.doLast(_ -> check(directory, property(root, "mod_name"),
                    translations(resources, property(root, "mod_id")).keySet(), exceptions));
        });
    }

    static void surround(Task run) {
        run.dependsOn(collectTask(run.getName()));
        run.finalizedBy(checkTask(run.getName()));
    }

    private static boolean passed(Task run) {
        return run.getState().getFailure() == null && run.getState().getDidWork();
    }

    private static String collectTask(String runName) {
        return "collectMessagesOf" + runName.substring("run".length());
    }

    private static String checkTask(String runName) {
        return "checkMessagesOf" + runName.substring("run".length());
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

    private static void prepare(Path directory, FileCollection classes, Map<String, String> translations) {
        try {
            Files.createDirectories(directory);
            Files.deleteIfExists(directory.resolve(MessageCollector.MESSAGES_FILE));
            Files.write(directory.resolve(MessageCollector.CLASSES_FILE), classNames(classes));
            Properties texts = new Properties();
            texts.putAll(translations);
            try (Writer writer = Files.newBufferedWriter(directory.resolve(MessageCollector.TRANSLATIONS_FILE))) {
                texts.store(writer, null);
            }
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

    private static Map<String, String> translations(FileCollection resources, String modId) {
        Map<String, String> translations = new HashMap<>();
        for (File directory : resources.getFiles()) {
            Path language = directory.toPath().resolve("assets/" + modId + "/lang/en_us.json");
            if (Files.exists(language)) {
                try {
                    JsonParser.parseString(Files.readString(language)).getAsJsonObject().entrySet()
                            .forEach(entry -> translations.put(entry.getKey(), entry.getValue().getAsString()));
                } catch (IOException exception) {
                    throw new UncheckedIOException(exception);
                }
            }
        }
        return translations;
    }

    static void check(Path directory, String modName, Set<String> translationKeys, Path exceptionsFile) {
        Path file = directory.resolve(MessageCollector.MESSAGES_FILE);
        if (!Files.exists(file)) {
            throw new GradleException("The GameTest run collected no messages: " + file + " is missing.");
        }
        try {
            List<MessageRules.Allowed> exceptions = Files.exists(exceptionsFile)
                    ? MessageRules.Allowed.parse(Files.readAllLines(exceptionsFile)) : List.of();
            List<String> findings = new MessageRules(modName, translationKeys, exceptions)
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
