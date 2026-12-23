package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.gradle.api.GradleException;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.nio.file.Files;
import java.nio.file.Path;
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
    private static final String GIVEN_CLOCK = "Ljava/time/Clock;";

    private RealClockCalls() {
    }

    static Set<String> in(Iterable<File> classesDirectories) {
        Set<String> calls = new TreeSet<>();
        for (File directory : classesDirectories) {
            if (!directory.isDirectory()) {
                continue;
            }
            try (Stream<Path> files = Files.walk(directory.toPath())) {
                files.filter(file -> file.toString().endsWith(".class")).forEach(file -> addCalls(file, calls));
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        }
        return calls;
    }

    private static void addCalls(Path file, Set<String> calls) {
        ClassModel type;
        try {
            type = ClassFile.of().parse(file);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        for (PoolEntry entry : type.constantPool()) {
            if (entry instanceof MemberRefEntry method
                    && READS.getOrDefault(method.owner().asInternalName(), Set.of()).contains(method.name().stringValue())
                    && !method.type().stringValue().contains(GIVEN_CLOCK)) {
                String owner = method.owner().asInternalName();
                calls.add(type.thisClass().asInternalName().replace('/', '.') + " calls "
                        + owner.substring(owner.lastIndexOf('/') + 1) + "." + method.name().stringValue());
            }
        }
    }

    /** A film runs faster than real time, so a mod that reads the real clock has to say what that does to its film. */
    static void requirePace(Boolean realPace, Iterable<File> classesDirectories) {
        if (realPace != null) {
            return;
        }
        Set<String> calls = in(classesDirectories);
        if (!calls.isEmpty()) {
            throw new GradleException("This mod reads the real clock, and a film records faster than real time:\n  "
                    + String.join("\n  ", calls)
                    + "\nSet realPace in the clientGameTestRecorder block of the build file: true records at normal speed,"
                    + " false records fast because the film shows nothing that depends on these calls.");
        }
    }
}
