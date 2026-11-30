package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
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
import java.util.Set;

/**
 * Fails the build on a client-only import or qualified reference in a source set that a dedicated server loads,
 * unless the file is client code itself: it sits in a {@code client} package or is a mixin that the mixin configs
 * register for a client only, in a {@code "client"} array and in no {@code "mixins"} or {@code "server"} array.
 */
@DisableCachingByDefault(because = "It either finds nothing or fails, and it has no output to cache.")
public abstract class CheckSideImportsTask extends DefaultTask {
    static final String GUIDANCE = """
            A dedicated server has no net.minecraft.client, com.mojang.blaze3d or Fabric API client classes, so \
            code that names them in a class the server loads throws NoClassDefFoundError as soon as that code runs. \
            Move each reported class into client code: a `client` package of the mod, or the `client` array of its \
            mixin config for a mixin. Move a call into a client entrypoint (a ClientModInitializer on Fabric, a \
            @Mod(dist = Dist.CLIENT) class on NeoForge) so shared and server initialization never reaches it.""";

    /** The non-client Java sources: {@code main}, never {@code client}. */
    @InputFiles
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSources();

    /** Every mixin config of the build's main and client resources; JSON that is not a mixin config is ignored. */
    @InputFiles
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getMixinConfigs();

    /** The package the mod's own classes sit under. */
    @Input
    public abstract Property<String> getOwnPackagePrefix();

    @Internal
    public abstract Property<String> getRootDirectory();

    @TaskAction
    public void check() throws IOException {
        SideImportScanner scanner = new SideImportScanner(getOwnPackagePrefix().get());
        MixinSides.Registrations registrations = MixinSides.Registrations.empty();
        for (File config : getMixinConfigs().getAsFileTree().getFiles()) {
            registrations.addAll(MixinSides.read(Files.readString(config.toPath(), StandardCharsets.UTF_8)));
        }
        Set<String> clientMixins = registrations.clientOnly();
        Path root = Path.of(getRootDirectory().get());
        List<File> files = getSources().getAsFileTree().getFiles().stream()
                .filter(file -> file.getName().endsWith(".java"))
                .sorted(Comparator.comparing(File::getPath))
                .toList();
        List<String> hits = new ArrayList<>();
        for (File file : files) {
            SideImportScanner.Result result = scanner.scan(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
            String simpleName = file.getName().substring(0, file.getName().length() - ".java".length());
            String className = result.packageName().isEmpty() ? simpleName : result.packageName() + "." + simpleName;
            if (clientMixins.contains(className)) {
                continue;
            }
            String path = root.relativize(file.toPath().toAbsolutePath()).toString();
            for (SideImportScanner.Finding finding : result.findings()) {
                hits.add("  " + path + ":" + finding.line() + ": " + finding.source());
            }
        }
        if (!hits.isEmpty()) {
            throw new GradleException("Client-only code is used outside client code:\n" + String.join("\n", hits)
                    + "\n\n" + GUIDANCE);
        }
    }
}
