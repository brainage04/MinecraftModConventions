package io.github.brainage04.minecraftmodconventions.gradle.production;

import com.google.gson.Gson;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

@DisableCachingByDefault(because = "Writes a few small files.")
public abstract class PrepareGalleryTask extends DefaultTask {
    @Input
    public abstract Property<String> getModId();

    @Input
    public abstract Property<String> getEntrypoint();

    @Input
    public abstract ListProperty<String> getMixinConfigs();

    @OutputFile
    public abstract RegularFileProperty getModJson();

    @OutputDirectory
    public abstract DirectoryProperty getRunDir();

    @TaskAction
    public void prepare() throws IOException {
        Files.writeString(getModJson().get().getAsFile().toPath(), 
                modJson(getModId().get(), getEntrypoint().get(), getMixinConfigs().get()));
        Path run = getRunDir().get().getAsFile().toPath();
        Files.writeString(run.resolve("eula.txt"), "eula=true\n");
        Map<String, String> options = ClientGameTestOptions.galleryOptions(
                ClientGameTestOptions.DEFAULT_RECORDER_SCREEN, true, ClientGameTestOptions.DEFAULT_CAPTURE_FPS);
        Files.write(run.resolve("options.txt"),
                options.entrySet().stream().map(option -> option.getKey() + ":" + option.getValue()).toList());
    }

    static String modJson(String modId, String entrypoint, List<String> mixinConfigs) {
        return new Gson().toJson(Map.of(
                "schemaVersion", 1,
                "id", modId + "-gallery",
                "version", "1.0.0",
                "environment", "client",
                "entrypoints", Map.of("fabric-client-gametest", List.of(entrypoint)),
                "mixins", mixinConfigs));
    }
}
