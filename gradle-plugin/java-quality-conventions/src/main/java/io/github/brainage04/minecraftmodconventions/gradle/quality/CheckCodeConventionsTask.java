package io.github.brainage04.minecraftmodconventions.gradle.quality;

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
import java.util.Comparator;
import java.util.List;

/**
 * Reports the mixin, naming and collection conventions that Checkstyle cannot express, in the mod's main and client
 * sources. The hits go to the report file and to a warning; a rule fails the build according to
 * {@link CodeConventionsScanner.Rule#fails(boolean)}.
 */
@DisableCachingByDefault(because = "It scans source lines and rewrites a small report; a cache entry saves nothing.")
public abstract class CheckCodeConventionsTask extends DefaultTask {
    static final String GUIDANCE = """
            A mixin names what it adds, so a mod's members never collide with the game's or another mod's:
              - a field or method a mixin adds is `@Unique` and starts with `modid$` (hyphens and other characters \
            a Java name cannot hold become underscores in the prefix only)
              - an injection callback is named `target$purpose`, such as `update$head`
              - a method of a `...Extension` interface starts with `modid$`; an ordinary utility interface keeps plain names
              - an internal id is lowercase with underscores between words, as vanilla's are
            `// convention: <reason>` silences a line or the line above it; a marker without a reason still reports. \
            Fastutil candidates only warn.""";

    @InputFiles
    @SkipWhenEmpty
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSources();

    @Input
    public abstract Property<String> getModId();

    /** {@code -PstrictStyle}: whether the rules that existing mods still break fail the build too. */
    @Input
    public abstract Property<Boolean> getStrictStyle();

    @Internal
    public abstract Property<String> getRootDirectory();

    @OutputFile
    public abstract RegularFileProperty getReport();

    @TaskAction
    public void check() throws IOException {
        CodeConventionsScanner scanner = new CodeConventionsScanner(getModId().get());
        Path root = Path.of(getRootDirectory().get());
        List<File> files = getSources().getAsFileTree().getFiles().stream()
                .filter(file -> file.getName().endsWith(".java"))
                .sorted(Comparator.comparing(File::getPath))
                .toList();
        List<String> failures = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (File file : files) {
            String path = root.relativize(file.toPath().toAbsolutePath()).toString();
            for (CodeConventionsScanner.Finding finding
                    : scanner.scan(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8))) {
                String hit = "  " + path + ":" + finding.line() + ": [" + finding.rule() + "] " + finding.message()
                        + (finding.missingReason() ? "  (the convention opt-out needs a reason)" : "");
                if (finding.rule().fails(getStrictStyle().get())) {
                    failures.add(hit);
                } else {
                    warnings.add(hit);
                }
            }
        }
        List<String> all = new ArrayList<>(failures);
        all.addAll(warnings);
        Files.writeString(getReport().get().getAsFile().toPath(),
                all.isEmpty() ? "" : String.join("\n", all) + "\n", StandardCharsets.UTF_8);
        if (!warnings.isEmpty()) {
            getLogger().warn("Code conventions in mod sources:\n" + String.join("\n", warnings) + "\n\n" + GUIDANCE);
        }
        if (!failures.isEmpty()) {
            throw new GradleException("Code conventions broken in mod sources:\n" + String.join("\n", failures)
                    + "\n\n" + GUIDANCE);
        }
    }
}
