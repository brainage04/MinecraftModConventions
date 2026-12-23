package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.gradle.api.GradleException;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Finds the calls that read the real clock in a mod's compiled classes. A class names every method it calls or refers to
 * in its constant pool, so a method reference is found as well as a call.
 */
final class RealClockCalls {
    private static final Set<String> TIME_OF_DAY = Set.of("now");
    private static final Map<String, Set<String>> READS = Map.ofEntries(
            Map.entry("java/lang/System", Set.of("currentTimeMillis", "nanoTime")),
            Map.entry("java/time/Instant", TIME_OF_DAY),
            Map.entry("java/time/LocalDate", TIME_OF_DAY),
            Map.entry("java/time/LocalTime", TIME_OF_DAY),
            Map.entry("java/time/LocalDateTime", TIME_OF_DAY),
            Map.entry("java/time/OffsetTime", TIME_OF_DAY),
            Map.entry("java/time/OffsetDateTime", TIME_OF_DAY),
            Map.entry("java/time/ZonedDateTime", TIME_OF_DAY),
            Map.entry("java/time/Clock", Set.of("systemUTC", "systemDefaultZone", "system", "tickMillis", "tickSeconds",
                    "tickMinutes")),
            Map.entry("java/time/InstantSource", Set.of("system")),
            Map.entry("com/mojang/blaze3d/Blaze3D", Set.of("getTime")),
            // Util.getMillis is not here: the recorder makes it follow the film's clock.
            Map.entry("net/minecraft/util/Util", Set.of("getNanos", "getEpochMillis", "timeSource")));
    private static final String CLOCK = "Ljava/time/Clock;";
    private static final String CLIENT_GAME_TEST = "net/fabricmc/fabric/api/client/gametest/v1/FabricClientGameTest";

    /** A NeoForge mod compiles the recorder's own classes into its GameTests. */
    private static final String RECORDER_RUNTIME = "io/github/brainage04/minecraftmodconventions/";

    private RealClockCalls() {
    }

    /**
     * @param film the mod's own code and its film's
     * @param gameTests the mod's GameTests, of which a film runs the client GameTests and what they use
     */
    static Set<String> in(Iterable<File> film, Iterable<File> gameTests) {
        Set<String> calls = new TreeSet<>();
        classes(film).forEach(type -> addCalls(type, calls));
        Map<String, ClassModel> tests = new HashMap<>();
        classes(gameTests).forEach(type -> tests.put(type.thisClass().asInternalName(), type));
        Deque<ClassModel> reached = new ArrayDeque<>();
        for (ClassModel test : List.copyOf(tests.values())) {
            if (test.interfaces().stream().anyMatch(name -> CLIENT_GAME_TEST.equals(name.asInternalName()))) {
                reached.add(test);
                tests.remove(test.thisClass().asInternalName());
            }
        }
        while (!reached.isEmpty()) {
            ClassModel type = reached.remove();
            addCalls(type, calls);
            for (PoolEntry entry : type.constantPool()) {
                ClassModel used = entry instanceof ClassEntry name ? tests.remove(name.asInternalName()) : null;
                if (used != null) {
                    reached.add(used);
                }
            }
        }
        return calls;
    }

    private static List<ClassModel> classes(Iterable<File> directories) {
        List<ClassModel> classes = new ArrayList<>();
        for (File directory : directories) {
            if (!directory.isDirectory()) {
                continue;
            }
            try (Stream<Path> files = Files.walk(directory.toPath())) {
                for (Path file : (Iterable<Path>) files.filter(path -> path.toString().endsWith(".class"))::iterator) {
                    classes.add(ClassFile.of().parse(file));
                }
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        }
        return classes;
    }

    private static void addCalls(ClassModel type, Set<String> calls) {
        String reader = type.thisClass().asInternalName();
        if (reader.startsWith(RECORDER_RUNTIME)) {
            return;
        }
        for (PoolEntry entry : type.constantPool()) {
            if (entry instanceof MemberRefEntry method) {
                String owner = method.owner().asInternalName();
                String name = method.name().stringValue();
                boolean givenClock = method.type().stringValue().split("\\)", 2)[0].contains(CLOCK);
                if (READS.getOrDefault(owner, Set.of()).contains(name) && !givenClock) {
                    calls.add(reader.replace('/', '.') + " calls " + owner.substring(owner.lastIndexOf('/') + 1) + "." + name);
                }
            }
        }
    }

    /** A film runs faster than real time, so a mod that reads the real clock has to say what that does to its film. */
    static void requirePace(Boolean realPace, Iterable<File> film, Iterable<File> gameTests) {
        if (realPace != null) {
            return;
        }
        Set<String> calls = in(film, gameTests);
        if (!calls.isEmpty()) {
            throw new GradleException("This mod reads the real clock, and a film records faster than real time:\n  "
                    + String.join("\n  ", calls)
                    + "\nSet realPace in the clientGameTestRecorder block of the build file: true records at normal speed,"
                    + " false records fast because the film shows nothing that depends on these calls.");
        }
    }
}
