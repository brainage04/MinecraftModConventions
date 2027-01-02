package io.github.brainage04.minecraftmodconventions.gradle.multiloader;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.gradle.api.Project;
import org.gradle.api.artifacts.transform.InputArtifact;
import org.gradle.api.artifacts.transform.TransformAction;
import org.gradle.api.artifacts.transform.TransformOutputs;
import org.gradle.api.artifacts.transform.TransformParameters;
import org.gradle.api.file.FileSystemLocation;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.work.DisableCachingByDefault;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.gradle.api.artifacts.type.ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE;

/** Let Loom resolve Forge tools as Maven coordinates, not one-shot URLs in a temporary directory. */
@DisableCachingByDefault(because = "The zip filesystem timestamps the rewritten config entry at write time")
public abstract class ForgeMcpTools implements TransformAction<TransformParameters.None> {
    private static final String TYPE = "forge-mcp-gradle-tools";

    static void configure(Project project) {
        project.getDependencies().registerTransform(ForgeMcpTools.class, spec -> {
            spec.getFrom().attribute(ARTIFACT_TYPE_ATTRIBUTE, "zip");
            spec.getTo().attribute(ARTIFACT_TYPE_ATTRIBUTE, TYPE);
        });
        project.getConfigurations().named("mcp", configuration ->
                configuration.getAttributes().attribute(ARTIFACT_TYPE_ATTRIBUTE, TYPE));
    }

    @InputArtifact
    @PathSensitive(PathSensitivity.NAME_ONLY)
    public abstract Provider<FileSystemLocation> getInputArtifact();

    @Override
    public void transform(TransformOutputs outputs) {
        Path input = getInputArtifact().get().getAsFile().toPath();
        Path output = outputs.file(input.getFileName().toString()).toPath();
        try (var archive = FileSystems.newFileSystem(Files.copy(input, output))) {
            Path config = archive.getPath("config.json");
            JsonObject data = JsonParser.parseString(Files.readString(config)).getAsJsonObject();
            for (var entry : data.getAsJsonObject("functions").entrySet()) {
                JsonObject function = entry.getValue().getAsJsonObject();
                if (function.has("repo") && "https://maven.minecraftforge.net/".equals(function.get("repo").getAsString())
                        && function.has("version") && function.get("version").getAsString().startsWith("net.minecraftforge:")) {
                    function.remove("repo");
                }
            }
            Files.writeString(config, data.toString());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot configure MCP tools in " + input, e);
        }
    }
}
