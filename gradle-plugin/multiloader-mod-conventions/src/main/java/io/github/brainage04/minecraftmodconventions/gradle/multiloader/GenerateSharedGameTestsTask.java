package io.github.brainage04.minecraftmodconventions.gradle.multiloader;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.lang.model.SourceVersion;

/** Writes what a loader needs to run the methods marked with {@code @ServerGameTest}. */
@CacheableTask
public abstract class GenerateSharedGameTestsTask extends DefaultTask {
    static final String FABRIC_CLASS = "FabricServerGameTests";
    static final String NEOFORGE_CLASS = "NeoForgeServerGameTests";
    static final String FORGE_CLASS = "ForgeServerGameTests";

    public GenerateSharedGameTestsTask() {
        setDescription("Generates this loader's server GameTests from the methods marked with @ServerGameTest.");
        getForge().convention(false);
    }

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSources();

    @Input
    public abstract Property<String> getModId();

    @Input
    public abstract Property<String> getModPackage();

    @Input
    public abstract Property<Boolean> getNeoForge();

    @Input
    public abstract Property<Boolean> getForge();

    @OutputDirectory
    public abstract DirectoryProperty getJavaDirectory();

    @OutputDirectory
    public abstract DirectoryProperty getResourcesDirectory();

    @Inject
    protected abstract FileSystemOperations getFileSystem();

    @TaskAction
    void generate() throws IOException {
        getFileSystem().delete(delete -> delete.delete(getJavaDirectory(), getResourcesDirectory()));
        Files.createDirectories(getResourcesDirectory().get().getAsFile().toPath());
        Files.createDirectories(getJavaDirectory().get().getAsFile().toPath());
        Map<String, SharedGameTest> tests = new TreeMap<>();
        for (File source : getSources().getFiles()) {
            for (SharedGameTest test : SharedGameTest.read(source.getName(), Files.readString(source.toPath()))) {
                SharedGameTest other = tests.put(test.id(), test);
                if (other != null) {
                    throw new GradleException("Two server GameTests are called " + test.id() + ": "
                            + other.type() + "." + other.method() + " and " + test.type() + "." + test.method());
                }
            }
        }
        if (tests.isEmpty()) {
            return;
        }
        if (!SourceVersion.isName(packageName())) {
            throw new GradleException("@ServerGameTest needs a maven_group that is a Java package name, not "
                    + getModPackage().get());
        }
        writeJava(SharedGameTest.ANNOTATION, annotation());
        if (!getNeoForge().get() && !getForge().get()) {
            writeJava(FABRIC_CLASS, fabric(tests.values()));
            return;
        }
        if (getForge().get()) {
            writeJava(FORGE_CLASS, forge(tests.values()));
        } else {
            writeJava(NEOFORGE_CLASS, neoForge(tests.values()));
        }
        for (SharedGameTest test : tests.values()) {
            write(getResourcesDirectory(), "data/" + getModId().get() + "/test_instance/" + test.id() + ".json",
                    testInstance(test));
        }
    }

    private String annotation() {
        return """
                import java.lang.annotation.ElementType;
                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;
                import java.lang.annotation.Target;

                /** Runs a public static method, which takes a GameTestHelper, as a server GameTest on every loader. */
                @Retention(RetentionPolicy.SOURCE)
                @Target(ElementType.METHOD)
                public @interface ServerGameTest {
                    int maxTicks() default %s;

                    String environment() default %s;

                    String structure() default %s;

                    int padding() default %s;

                    boolean skyAccess() default %s;
                }
                """.formatted(Stream.of("maxTicks", "environment", "structure", "padding", "skyAccess")
                .map(SharedGameTest.DEFAULTS::get).toArray());
    }

    private static String fabric(Iterable<SharedGameTest> tests) {
        StringBuilder methods = new StringBuilder();
        for (SharedGameTest test : tests) {
            String settings = test.settings().entrySet().stream()
                    .map(setting -> setting.getKey() + " = " + setting.getValue()).collect(Collectors.joining(", "));
            methods.append("""

                        @GameTest(%s)
                        public void %s(final GameTestHelper helper) {
                            %s.%s(helper);
                        }
                    """.formatted(settings, test.method(), test.type(), test.method()));
        }
        return """
                import net.fabricmc.fabric.api.gametest.v1.GameTest;
                import net.minecraft.gametest.framework.GameTestHelper;

                public final class FabricServerGameTests {%s}
                """.formatted(methods);
    }

    private String neoForge(Iterable<SharedGameTest> tests) {
        StringBuilder calls = new StringBuilder();
        for (SharedGameTest test : tests) {
            calls.append("        register(event, \"%s\", %s::%s);\n".formatted(test.id(), test.type(), test.method()));
        }
        return """
                import java.util.function.Consumer;
                import net.minecraft.core.registries.Registries;
                import net.minecraft.gametest.framework.GameTestHelper;
                import net.minecraft.resources.Identifier;
                import net.neoforged.bus.api.SubscribeEvent;
                import net.neoforged.fml.common.EventBusSubscriber;
                import net.neoforged.neoforge.registries.RegisterEvent;

                @EventBusSubscriber(modid = "%1$s")
                public final class NeoForgeServerGameTests {
                    private NeoForgeServerGameTests() {
                    }

                    @SubscribeEvent
                    public static void register(final RegisterEvent event) {
                %2$s    }

                    private static void register(
                            final RegisterEvent event, final String id, final Consumer<GameTestHelper> test) {
                        event.register(Registries.TEST_FUNCTION, Identifier.fromNamespaceAndPath("%1$s", id), () -> test);
                    }
                }
                """.formatted(getModId().get(), calls);
    }

    private String forge(Iterable<SharedGameTest> tests) {
        StringBuilder calls = new StringBuilder();
        for (SharedGameTest test : tests) {
            calls.append("        register(event, \"%s\", %s::%s);\n".formatted(test.id(), test.type(), test.method()));
        }
        return """
                import java.util.function.Consumer;
                import net.minecraft.core.registries.Registries;
                import net.minecraft.gametest.framework.GameTestHelper;
                import net.minecraft.resources.Identifier;
                import net.minecraftforge.eventbus.api.listener.SubscribeEvent;
                import net.minecraftforge.fml.common.Mod;
                import net.minecraftforge.registries.RegisterEvent;

                @Mod.EventBusSubscriber(modid = "%1$s", bus = Mod.EventBusSubscriber.Bus.MOD)
                public final class ForgeServerGameTests {
                    private ForgeServerGameTests() {
                    }

                    @SubscribeEvent
                    public static void register(final RegisterEvent event) {
                %2$s    }

                    private static void register(
                            final RegisterEvent event, final String id, final Consumer<GameTestHelper> test) {
                        event.register(Registries.TEST_FUNCTION, Identifier.fromNamespaceAndPath("%1$s", id), () -> test);
                    }
                }
                """.formatted(getModId().get(), calls);
    }

    private String testInstance(SharedGameTest test) {
        Map<String, String> values = new TreeMap<>(Map.of(
                "type", "\"minecraft:function\"",
                "function", '"' + getModId().get() + ":" + test.id() + '"'));
        test.settings().forEach((name, value) -> values.put(SharedGameTest.snakeCase(name), value));
        List<String> lines = new ArrayList<>();
        values.forEach((name, value) -> lines.add("  \"" + name + "\": " + value));
        return "{\n" + String.join(",\n", lines) + "\n}\n";
    }

    private String packageName() {
        return getModPackage().get() + ".gametest";
    }

    private void writeJava(String type, String body) throws IOException {
        write(getJavaDirectory(), packageName().replace('.', '/') + "/" + type + ".java",
                "package " + packageName() + ";\n\n" + body);
    }

    private static void write(DirectoryProperty directory, String path, String content) throws IOException {
        Path file = directory.get().getAsFile().toPath().resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
