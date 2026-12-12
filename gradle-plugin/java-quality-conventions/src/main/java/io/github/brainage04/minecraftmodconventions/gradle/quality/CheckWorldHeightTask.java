package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SkipWhenEmpty;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

import java.io.IOException;

@DisableCachingByDefault(because = "It scans source lines and rewrites a small report; a cache entry saves nothing.")
public abstract class CheckWorldHeightTask extends DefaultTask {
    static final String GUIDANCE = """
            A world's build limits come from its dimension type, not from the overworld: a datapack dimension can be \
            256 blocks tall, start at 0, or end well above 320, and the Nether and the End run from 0 to 255 while \
            the overworld runs from -64 to 319. Ask the level the code runs in:
              - level.getMinY() for the lowest block, level.getMaxY() for the highest
              - level.getHeight() for the number of blocks
              - level.dimensionType().minY() and height() when no level is at hand
            `// world-height: <reason>` silences this warning for a line or the line above it; it is optional.""";

    @InputFiles
    @SkipWhenEmpty
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSources();

    @Internal
    public abstract Property<String> getRootDirectory();

    @OutputFile
    public abstract RegularFileProperty getReport();

    @TaskAction
    public void check() throws IOException {
        WorldHeightScanner scanner = WorldHeightScanner.load();
        SourceCheckSupport.runReportCheck(
                getSources(),
                getRootDirectory(),
                getReport(),
                getLogger(),
                "Hardcoded world height in mod sources:",
                GUIDANCE,
                (path, lines, hits) -> {
                    for (WorldHeightScanner.Finding finding : scanner.scan(lines)) {
                        hits.add("  " + path + ":" + finding.line() + ": " + finding.source()
                                + (finding.missingReason() ? "  (the world-height opt-out needs a reason)" : ""));
                    }
                }
        );
    }
}
