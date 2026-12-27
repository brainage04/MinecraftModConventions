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
public abstract class CheckFilmSettingsTask extends DefaultTask {
    static final String GUIDANCE = """
            Every recording and gallery run starts from the shared film options (the SHOWCASE profile) and the \
            film profile of MinecraftModConventions holds the camera, lens, HUD, distance, particle, cloud and \
            light settings. A write to one of them after the run has started changes the picture between two \
            scenarios of the same video, and a write before the first scenario repeats the shared value. For each \
            reported line:
              - delete it when the shared film options already hold the value, or
              - keep it and say why with `// film-setting: <reason>` on the line or the line above, or
              - in a film, call ClientGameTestStages.allowSetting(context, "<id>", "<reason>") or \
            allowSettingForTake with a string literal reason anywhere in the same file.
            Time of day, weather, fog, shaders and resource packs are not in the film profile, so only the \
            comment declares them.
            Text has to appear one character at a time, so replace typeChars and an EditBox's setValue with \
            ClientGameTestTyping.type(context, text).""";

    @InputFiles
    @SkipWhenEmpty
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSources();

    @Internal
    public abstract Property<String> getRootDirectory();

    @TaskAction
    public void check() throws IOException {
        FilmSettingScanner scanner = FilmSettingScanner.load();
        Path root = Path.of(getRootDirectory().get());
        List<String> hits = new ArrayList<>();
        final List<File> films = new ArrayList<>();
        for (File file : SourceCheckSupport.sortedJavaFiles(getSources())) {
            String path = root.relativize(file.toPath().toAbsolutePath()).toString();
            List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            if (!FilmSettingScanner.isFilmSource(path, lines)) {
                continue;
            }
            films.add(file);
            for (FilmSettingScanner.Finding finding : scanner.scan(lines)) {
                hits.add("  " + path + ":" + finding.line() + ": " + finding.setting() + ": " + finding.source()
                        + (finding.missingReason() ? "  (the film-setting declaration needs a reason)" : ""));
            }
        }
        final List<String> captions = FilmCaptionCheck.scan(root, films);
        if (!hits.isEmpty() || !captions.isEmpty()) {
            final String settings = hits.isEmpty() ? "" :
                    "Recording or gallery code writes locked film settings or whole texts without a reason:\n"
                            + String.join("\n", hits) + "\n\n" + GUIDANCE + "\n";
            throw new GradleException(settings + String.join("\n", captions));
        }
    }
}
