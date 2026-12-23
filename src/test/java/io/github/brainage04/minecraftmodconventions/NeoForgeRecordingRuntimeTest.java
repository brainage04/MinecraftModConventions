package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A NeoForge mod copies the sources that {@code neoforge-recording-runtime.txt} lists into its own GameTest source
 * set, where they compile against Minecraft and Mixin and meet no class of this library besides each other. The
 * Minecraft jar of this build has Fabric's interfaces injected into it, so Fabric's jars stay on the classpath here
 * and the sources are checked for a Fabric reference by name.
 */
class NeoForgeRecordingRuntimeTest {
    private static final String LIST = "src/main/resources/neoforge-recording-runtime.txt";
    private static final String SOURCES = "src/main/java/";
    private static final String FABRIC_PACKAGE = "net.fabricmc";
    private static final String OWN_CLASSES_MARKER = Path.of("build", "classes", "java", "main").toString();
    private static final String OWN_RESOURCES_MARKER = Path.of("build", "resources", "main").toString();

    @TempDir
    Path work;

    @Test
    void theListedSourcesCompileAmongThemselves() throws IOException {
        List<File> sources = new ArrayList<>();
        for (String name : Files.readAllLines(Path.of(LIST))) {
            Path copy = work.resolve("src").resolve(name);
            Files.createDirectories(copy.getParent());
            Files.copy(Path.of(SOURCES + name), copy);
            sources.add(copy.toFile());
        }
        String classpath = List.of(System.getProperty("java.class.path").split(File.pathSeparator)).stream()
                .filter(entry -> !isOwn(entry))
                .collect(Collectors.joining(File.pathSeparator));
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        Path classes = Files.createDirectories(work.resolve("classes"));
        try (StandardJavaFileManager files = compiler.getStandardFileManager(diagnostics, null, null)) {
            boolean compiled = compiler.getTask(null, files, diagnostics,
                    List.of("-classpath", classpath, "-d", classes.toString(), "-proc:none"), null,
                    files.getJavaFileObjectsFromFiles(sources)).call();
            String errors = diagnostics.getDiagnostics().stream()
                    .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
                    .map(diagnostic -> diagnostic.getSource().getName() + ":" + diagnostic.getLineNumber() + ": "
                            + diagnostic.getMessage(Locale.ROOT))
                    .collect(Collectors.joining("\n"));
            assertTrue(compiled, errors);
        }
    }

    @Test
    void theListedSourcesNameNothingOfFabric() throws IOException {
        for (String name : Files.readAllLines(Path.of(LIST))) {
            assertFalse(Files.readString(Path.of(SOURCES + name)).contains(FABRIC_PACKAGE),
                    name + " refers to " + FABRIC_PACKAGE);
        }
    }

    @Test
    void theListNamesTheSessionAndTheCaptureMixinsAndEverySourceTheyNeed() throws IOException {
        List<String> names = Files.readAllLines(Path.of(LIST));

        assertTrue(names.contains("io/github/brainage04/minecraftmodconventions/ClientGameTestRecordingSession.java"));
        for (String mixin : List.of("RecordingMinecraftMixin", "RecordingMinecraftServerMixin", "RecordingFogRendererMixin", "RecordingRenderSectionRegionMixin", "RecordingRenderSectionMixin", "RecordingRenderRegionCacheMixin", "RecordingSoundEngineMixin", "RecordingSoundLibraryMixin",
                "RecordingSoundEngineExecutorMixin", "RecordingSoundChannelMixin")) {
            assertTrue(names.contains("io/github/brainage04/minecraftmodconventions/mixin/" + mixin + ".java"), mixin);
        }
        assertEquals(names.stream().distinct().count(), names.size(), "a source is listed once");
        assertFalse(names.stream().anyMatch(name -> Files.notExists(Path.of(SOURCES + name))), "every entry exists");
    }

    private static boolean isOwn(String entry) {
        return entry.contains(OWN_CLASSES_MARKER) || entry.contains(OWN_RESOURCES_MARKER);
    }
}
