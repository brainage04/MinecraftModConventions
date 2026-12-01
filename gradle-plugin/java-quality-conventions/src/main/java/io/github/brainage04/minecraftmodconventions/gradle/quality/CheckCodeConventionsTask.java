package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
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
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Reports the mixin, naming and collection conventions that Checkstyle cannot express, in the mod's main and client
 * sources. Every hit goes to the report file. A rule other than a hint fails the build for a file that holds more
 * findings of it than the project's {@value StyleBaseline#FILE_NAME} allows; a hint only warns.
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
            `// convention: <reason>` on the line, or on the line above it, silences it; a marker without a reason still reports. \
            Fastutil candidates only warn.
            Fix the new findings; do not raise the counts in style-baseline.txt.""";

    @InputFiles
    @SkipWhenEmpty
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSources();

    @Input
    public abstract Property<String> getModId();

    /** {@code -PstrictStyle}: the baseline is ignored and every finding fails. */
    @Input
    public abstract Property<Boolean> getStrictStyle();

    @Input
    public abstract Property<Boolean> getUpdateBaseline();

    /** The project's baseline; a file collection, because a project without one is allowed. */
    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getBaseline();

    /** The project-relative paths of the scanned files, which the baseline keys on and the relative inputs lose. */
    @Input
    public abstract ListProperty<String> getScannedPaths();

    @Internal
    public abstract Property<String> getProjectDirectory();

    @OutputFile
    public abstract RegularFileProperty getReport();

    @TaskAction
    public void check() throws IOException {
        CodeConventionsScanner scanner = new CodeConventionsScanner(getModId().get());
        Path projectDir = Path.of(getProjectDirectory().get());
        List<File> files = getSources().getAsFileTree().getFiles().stream()
                .filter(file -> file.getName().endsWith(".java"))
                .sorted(Comparator.comparing(File::getPath))
                .toList();
        List<StyleBaseline.Hit> hits = new ArrayList<>();
        List<String> hints = new ArrayList<>();
        List<String> report = new ArrayList<>();
        List<String> scanned = new ArrayList<>();
        for (File file : files) {
            String path = StyleBaseline.relative(projectDir, file.toPath());
            scanned.add(path);
            for (CodeConventionsScanner.Finding finding
                    : scanner.scan(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8))) {
                String message = finding.message()
                        + (finding.missingReason() ? "  (the convention opt-out needs a reason)" : "");
                StyleBaseline.Hit hit = new StyleBaseline.Hit(finding.rule().name(), path, finding.line(), message);
                report.add(hit.describe());
                if (finding.rule().isHint()) {
                    hints.add(hit.describe());
                } else {
                    hits.add(hit);
                }
            }
        }
        Files.writeString(getReport().get().getAsFile().toPath(),
                report.isEmpty() ? "" : String.join("\n", report) + "\n", StandardCharsets.UTF_8);
        if (!hints.isEmpty()) {
            getLogger().warn("Code convention hints in mod sources:\n" + String.join("\n", hints));
        }
        Set<String> owned = Arrays.stream(CodeConventionsScanner.Rule.values())
                .filter(rule -> !rule.isHint())
                .map(Enum::name)
                .collect(Collectors.toSet());
        StyleBaseline.enforce(
                projectDir.resolve(StyleBaseline.FILE_NAME), projectDir, hits, owned, scanned,
                getUpdateBaseline().get(), getStrictStyle().get(), List.of(), GUIDANCE, getLogger());
    }
}
