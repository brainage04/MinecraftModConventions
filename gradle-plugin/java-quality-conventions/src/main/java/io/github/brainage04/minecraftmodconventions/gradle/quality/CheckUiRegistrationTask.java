package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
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

@DisableCachingByDefault(because = "It either finds nothing or fails, and it has no output to cache.")
public abstract class CheckUiRegistrationTask extends DefaultTask {
    static final String GUIDANCE = """
            io.github.brainage04.minecraftmodconventions.UiChecks measures gaps, edges, overlaps and cut text, and \
            it only sees what a client GameTest registers:
              UiChecks.forMod("<mod id>").screen(...).hud(...).run(context);
            For a class that players never see, write `// convention: <reason>` on the line above it.""";

    @InputFiles
    @SkipWhenEmpty
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSources();

    @InputFiles
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getTests();

    @Internal
    public abstract Property<String> getRootDirectory();

    @TaskAction
    public void check() throws IOException {
        UiRegistrationScanner scanner = new UiRegistrationScanner();
        for (File file : SourceCheckSupport.sortedJavaFiles(getTests())) {
            scanner.readTest(read(file));
        }
        Path root = Path.of(getRootDirectory().get());
        List<String> hits = new ArrayList<>();
        for (File file : SourceCheckSupport.sortedJavaFiles(getSources())) {
            Path path = root.relativize(file.toPath().toAbsolutePath());
            scanner.scan(read(file)).forEach(finding -> hits.add("  " + path + ":" + finding.line() + ": " + finding.advice()));
        }
        if (!hits.isEmpty()) {
            throw new GradleException("No client GameTest checks the layout of these classes:\n"
                    + String.join("\n", hits) + "\n\n" + GUIDANCE);
        }
    }

    private static List<String> read(File file) throws IOException {
        return Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
    }
}
