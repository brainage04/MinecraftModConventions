package io.github.brainage04.minecraftmodconventions.gradle.quality;

import com.google.gson.JsonParser;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SkipWhenEmpty;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

@DisableCachingByDefault(because = "It scans source lines and rewrites a small report; a cache entry saves nothing.")
public abstract class CheckCodeConventionsTask extends DefaultTask {
    static final String GUIDANCE = """
            A mixin names what it adds, so a mod's members never collide with the game's or another mod's:
              - a field or method a mixin adds is `@Unique` and starts with `modid$` (hyphens and other characters \
            a Java name cannot hold become underscores in the prefix only)
              - an injection callback is named `target$purpose`, such as `update$head`
              - a method of a `...Extension` interface starts with `modid$`; an ordinary utility interface keeps plain names
              - an internal id is lowercase with underscores between words, as vanilla's are
            Give every setting and game rule an English name. Use the name in player text, including command replies.
            Name the logger with MOD_NAME, and end the keybind category id with "keys".
            `// convention: <reason>` on the line, or on the line above it, silences it; a marker without a reason still reports. \
            Logger names, keybind categories and Fastutil candidates only warn.""";

    @InputFiles
    @SkipWhenEmpty
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSources();

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getConfigSources();

    @InputFiles
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getLanguageFiles();

    @Input
    public abstract Property<String> getModId();

    @Internal
    public abstract Property<String> getProjectDirectory();

    @OutputFile
    public abstract RegularFileProperty getReport();

    @TaskAction
    public void check() throws IOException {
        List<String> configSources = new ArrayList<>();
        for (File file : SourceCheckSupport.sortedJavaFiles(getConfigSources())) {
            configSources.add(Files.readString(file.toPath(), StandardCharsets.UTF_8));
        }
        ConfigKeys keys = ConfigKeys.read(configSources);
        String modId = getModId().get();
        CodeConventionsScanner scanner = new CodeConventionsScanner(modId, keys);
        Path projectDir = Path.of(getProjectDirectory().get());
        List<File> files = new ArrayList<>(SourceCheckSupport.sortedJavaFiles(getSources()));
        List<File> languageFiles = getLanguageFiles().getFiles().stream().sorted().toList();
        files.addAll(languageFiles);
        Map<String, String> english = new HashMap<>();
        for (File file : languageFiles) {
            if (file.toPath().endsWith(Path.of("assets", modId, "lang", "en_us.json"))) {
                var entries = JsonParser.parseString(Files.readString(file.toPath())).getAsJsonObject();
                entries.entrySet().forEach(entry -> {
                    var value = entry.getValue();
                    if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                        english.put(entry.getKey(), value.getAsString());
                    }
                });
            }
        }
        List<String> failures = keys.missingNames(modId, english);
        List<String> hints = new ArrayList<>();
        for (File file : files) {
            String path = projectDir.relativize(file.toPath().toAbsolutePath()).toString();
            List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            for (CodeConventionsScanner.Finding finding
                    : languageFiles.contains(file) ? scanner.scanLanguageFile(lines) : scanner.scan(lines)) {
                String hit = "  " + path + ":" + finding.line() + ": [" + finding.rule() + "] " + finding.message()
                        + (finding.missingReason() ? "  (the convention opt-out needs a reason)" : "");
                (finding.rule().isHint() ? hints : failures).add(hit);
            }
        }
        List<String> all = new ArrayList<>(failures);
        all.addAll(hints);
        Files.writeString(getReport().get().getAsFile().toPath(),
                all.isEmpty() ? "" : String.join("\n", all) + "\n", StandardCharsets.UTF_8);
        if (!hints.isEmpty()) {
            getLogger().warn("Code convention hints in mod sources:\n" + String.join("\n", hints));
        }
        if (!failures.isEmpty()) {
            throw new GradleException("Code conventions broken in mod sources:\n" + String.join("\n", failures)
                    + "\n\n" + GUIDANCE);
        }
    }
}
