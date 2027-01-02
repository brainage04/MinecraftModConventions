package io.github.brainage04.minecraftmodconventions.gradle.multiloader;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.TaskAction;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Generates a minimal {@code pack.mcmeta} for Forge modules that do not provide their own. */
@CacheableTask
public abstract class GenerateForgePackMcmetaTask extends DefaultTask {
    public GenerateForgePackMcmetaTask() {
        setDescription("Generates a pack.mcmeta resource file for the Forge module.");
    }

    @Input
    public abstract Property<String> getModName();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    void generate() throws IOException {
        Path output = getOutputDirectory().get().getAsFile().toPath();
        Files.createDirectories(output);
        String escaped = getModName().get().replace("\\", "\\\\").replace("\"", "\\\"");
        String content = """
                {
                  "pack": {
                    "min_format": [104, 0],
                    "max_format": 129,
                    "description": "%s resources"
                  }
                }
                """.formatted(escaped);
        Files.writeString(output.resolve("pack.mcmeta"), content);
    }
}
