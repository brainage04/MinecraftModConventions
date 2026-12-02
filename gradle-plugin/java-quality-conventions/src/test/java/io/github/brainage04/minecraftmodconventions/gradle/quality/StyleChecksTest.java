package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs Checkstyle on a fixture project with one source that holds and one that breaks each style module, so the
 * modules' scope is pinned: what a convention allows must pass and what it forbids must be reported.
 */
class StyleChecksTest {
    private static final String PLUGIN_ID = "io.github.brainage04.java-quality-conventions";
    private static final String REPORT = "build/reports/checkstyle/main.xml";

    @TempDir
    Path projectDir;

    @BeforeEach
    void writeFixture() throws IOException {
        write("settings.gradle", "rootProject.name = 'fixture'\n");
        write("build.gradle", """
                plugins {
                    id 'java'
                    id '%s'
                }

                repositories {
                    mavenCentral()
                }

                dependencies {
                    compileOnly 'org.jetbrains:annotations:26.0.2-1'
                    compileOnly 'org.jspecify:jspecify:1.0.0'
                    compileOnly 'com.google.code.findbugs:jsr305:3.0.2'
                }
                """.formatted(PLUGIN_ID));

        // FinalParameters: constructor and method parameters outside interfaces; not interface methods, not
        // record components.
        source("FinalParametersHeld", """
                final class FinalParametersHeld {
                    private final int base;

                    FinalParametersHeld(final int base) {
                        this.base = base;
                    }

                    int add(final int value) {
                        return this.base + value;
                    }

                    record Pair(int first, int second) {
                    }

                    abstract static class Shape {
                        abstract int area(int side);
                    }
                }
                """);
        source("IFinalParametersHeld", """
                interface IFinalParametersHeld {
                    void run(int value);

                    default int twice(int value) {
                        return value * 2;
                    }

                    static int one(int value) {
                        return value;
                    }
                }
                """);
        source("FinalParametersBroken", """
                final class FinalParametersBroken {
                    int add(int value) {
                        return value;
                    }
                }
                """);

        // FinalLocalVariable: a local that is never reassigned is final; one that changes, and an enhanced-for
        // variable, are not.
        source("FinalLocalVariableHeld", """
                import java.util.List;

                final class FinalLocalVariableHeld {
                    int sum(final List<Integer> values) {
                        final int base = 1;
                        int total = base;
                        for (Integer value : values) {
                            total += value;
                        }
                        return total;
                    }
                }
                """);
        source("FinalLocalVariableBroken", """
                final class FinalLocalVariableBroken {
                    int twice(final int value) {
                        int doubled = value * 2;
                        return doubled;
                    }
                }
                """);

        // RequireThis: instance fields and methods use this.; static members do not.
        source("RequireThisHeld", """
                final class RequireThisHeld {
                    private static final int LIMIT = 4;
                    private final int value;

                    RequireThisHeld(final int value) {
                        this.value = value;
                    }

                    private static int clamp(final int input) {
                        return Math.min(input, LIMIT);
                    }

                    int get() {
                        return clamp(this.value) + this.twice();
                    }

                    private int twice() {
                        return this.value * 2;
                    }
                }
                """);
        source("RequireThisBroken", """
                final class RequireThisBroken {
                    private final int value = 1;

                    int get() {
                        return value + twice();
                    }

                    private int twice() {
                        return this.value * 2;
                    }
                }
                """);

        // NeedBraces: braced control flow.
        source("NeedBracesHeld", """
                final class NeedBracesHeld {
                    int pick(final int value) {
                        if (value > 0) {
                            return value;
                        } else if (value < -1) {
                            return -1;
                        }
                        return 0;
                    }
                }
                """);
        source("NeedBracesBroken", """
                final class NeedBracesBroken {
                    int pick(final int value) {
                        if (value > 0) return value;
                        return 0;
                    }
                }
                """);

        // IllegalImport: nullability annotations come from org.jetbrains.annotations, never org.jspecify.
        source("IllegalImportHeld", """
                import org.jetbrains.annotations.Nullable;

                final class IllegalImportHeld {
                    @Nullable String name() {
                        return null;
                    }
                }
                """);
        source("IllegalImportBroken", """
                import org.jspecify.annotations.Nullable;

                final class IllegalImportBroken {
                    @Nullable String name() {
                        return null;
                    }
                }
                """);

        source("IllegalImportJsr305Broken", """
                import javax.annotation.Nullable;

                final class IllegalImportJsr305Broken {
                    @Nullable String name() {
                        return null;
                    }
                }
                """);

        // MemberName: lower camel case fields, and mixin names with a $.
        source("MemberNameHeld", """
                final class MemberNameHeld {
                    private int tickCount;
                    private int fixture$helper;

                    int total() {
                        return this.tickCount + this.fixture$helper;
                    }
                }
                """);
        source("MemberNameBroken", """
                final class MemberNameBroken {
                    private int Tick_Count;

                    int total() {
                        return this.Tick_Count;
                    }
                }
                """);

        // StaticVariableName: a non-final static field is lower camel case, like any other member.
        source("StaticVariableNameBroken", """
                final class StaticVariableNameBroken {
                    private static int Tick_Count;

                    static int total() {
                        return Tick_Count;
                    }
                }
                """);

        source("MagicNumberHeld", """
                final class MagicNumberHeld {
                    static final int LIMIT = 42;
                    private final int base;

                    MagicNumberHeld(final int base) {
                        this.base = base;
                    }

                    int next(final int value) {
                        return value * 2 + 1 - (-1) + 0 + LIMIT;
                    }

                    @Override
                    public boolean equals(final Object other) {
                        return other instanceof MagicNumberHeld held && this.base == held.base;
                    }

                    @Override
                    public int hashCode() {
                        return 31 * this.base;
                    }
                }
                """);
        source("MagicNumberBroken", """
                final class MagicNumberBroken {
                    int limit() {
                        return 42;
                    }
                }
                """);
        write("src/test/java/NonProductionHeld.java", """
                final class NonProductionHeld {
                    void check(final int value) {
                        assert value == 42;
                    }
                }
                """);

        // IllegalToken: assert is skipped unless the JVM runs with -ea, so input is checked and rejected instead.
        source("IllegalTokenHeld", """
                final class IllegalTokenHeld {
                    int check(final int value) {
                        if (value < 0) {
                            throw new IllegalArgumentException("value");
                        }
                        return value;
                    }
                }
                """);
        source("IllegalTokenBroken", """
                final class IllegalTokenBroken {
                    void check(final int value) {
                        assert value > 0 : "positive";
                    }
                }
                """);

        // MethodName: lower camel case, and target$purpose or modid$name with a $.
        source("MethodNameHeld", """
                final class MethodNameHeld {
                    void tickCount() {
                    }

                    void update$head() {
                    }

                    void __init__$tail() {
                    }

                    void fixture$helper() {
                    }
                }
                """);
        source("MethodNameBroken", """
                final class MethodNameBroken {
                    void Bad_Name() {
                    }
                }
                """);

        // ConstantName: public constants are uppercase; a private static service object stays lower camel case.
        source("ConstantNameHeld", """
                final class ConstantNameHeld {
                    public static final int MAX_COUNT = 1;
                    public static final int fixture$MAX_DEPTH = 2;
                    private static final StringBuilder logger = new StringBuilder();
                    private static int tickCount;

                    int count() {
                        return MAX_COUNT + fixture$MAX_DEPTH + logger.length() + tickCount;
                    }
                }
                """);
        source("ConstantNameBroken", """
                final class ConstantNameBroken {
                    public static final StringBuilder shared = new StringBuilder();
                }
                """);

        // TypeName for enums: a choice enum is Enum...; an empty enum of static utilities keeps its utility name.
        source("EnumNameHeld", """
                enum EnumNameHeld {
                    RED,
                    GREEN
                }
                """);
        source("ColorUtil", """
                enum ColorUtil {
                    ;

                    static int one() {
                        return 1;
                    }
                }
                """);
        source("EnumNameBroken", """
                enum Color {
                    RED
                }
                """);

        // TypeName for interfaces: utility interfaces are I..., extensions and mixins keep their suffix.
        source("IInterfaceNameHeld", """
                interface IInterfaceNameHeld {
                    int sides();
                }
                """);
        source("ShapeExtension", """
                interface ShapeExtension {
                    int fixture$sides();
                }
                """);
        source("ShapeMixin", """
                interface ShapeMixin {
                    int fixture$sides();
                }
                """);
        source("InterfaceNameBroken", """
                interface Shape {
                    int sides();
                }
                """);
    }

    /** Which module each source file breaks; a file that holds is absent. */
    private static final Map<String, String> BROKEN = Map.ofEntries(
            Map.entry("FinalParametersBroken", "FinalParametersCheck"),
            Map.entry("FinalLocalVariableBroken", "FinalLocalVariableCheck"),
            Map.entry("RequireThisBroken", "RequireThisCheck"),
            Map.entry("NeedBracesBroken", "NeedBracesCheck"),
            Map.entry("IllegalImportBroken", "IllegalImportCheck"),
            Map.entry("IllegalImportJsr305Broken", "IllegalImportCheck"),
            Map.entry("MemberNameBroken", "MemberNameCheck"),
            Map.entry("StaticVariableNameBroken", "StaticVariableNameCheck"),
            Map.entry("MethodNameBroken", "MethodNameCheck"),
            Map.entry("MagicNumberBroken", "MagicNumberCheck"),
            Map.entry("IllegalTokenBroken", "IllegalTokenCheck"),
            Map.entry("ConstantNameBroken", "ConstantNameCheck"),
            Map.entry("EnumNameBroken", "TypeNameCheck"),
            Map.entry("InterfaceNameBroken", "TypeNameCheck"));

    @Test
    void everyBrokenFixtureIsReportedAsAnErrorAndEveryHeldFixturePasses() throws Exception {
        BuildResult result = runner("checkstyleMain", "checkstyleTest", "--continue")
                .buildAndFail();

        assertEquals(TaskOutcome.FAILED, result.task(":checkstyleMain").getOutcome(), result.getOutput());
        assertEquals(TaskOutcome.SUCCESS, result.task(":checkstyleTest").getOutcome(), result.getOutput());
        Map<String, Set<String>> reported = reportedChecks();
        Map<String, Set<String>> expected = new TreeMap<>();
        BROKEN.forEach((file, check) -> expected.put(file, Set.of(check)));
        assertEquals(expected, reported, result.getOutput());
        assertTrue(severities().stream().allMatch("error"::equals), "every module reports an error");
    }

    @Test
    void theProductionRulesFollowTheSourceSetNotTheDirectoryName() throws Exception {
        clearSources();
        write("build.gradle", Files.readString(projectDir.resolve("build.gradle"))
                + "\nsourceSets.test.java.srcDirs = ['tests/java']\n");
        write("tests/java/Relocated.java", "final class Relocated {\n    void f(final int value) {\n"
                + "        assert value == 42;\n    }\n}\n");
        write("src/main/java/example/src/test/java/Odd.java", "package example.src.test.java;\n\nfinal class Odd {\n"
                + "    void f(final int value) {\n        assert value > 0;\n    }\n}\n");

        BuildResult tests = runner("checkstyleTest").build();
        BuildResult main = runner("checkstyleMain").buildAndFail();

        assertEquals(TaskOutcome.SUCCESS, tests.task(":checkstyleTest").getOutcome(), tests.getOutput());
        assertTrue(main.getOutput().contains("Odd.java:5:9: assert is skipped unless the JVM runs with -ea"), main.getOutput());
    }

    @Test
    void strictQualityFalseTurnsTheStyleModulesOffWithTheRest() throws Exception {
        BuildResult result = runner("checkstyleMain", "-PstrictQuality=false").build();

        assertEquals(TaskOutcome.SKIPPED, result.task(":checkstyleMain").getOutcome(), result.getOutput());
        assertFalse(Files.exists(projectDir.resolve(REPORT)));
    }

    @Test
    void fixStyleAddsFinalAndThisSoTheStrictChecksHold() throws Exception {
        write("src/main/java/Fixable.java", """
                final class Fixable {
                    private int count;
                    private int total = 1;
                    private Fixable peer;

                    Fixable(int count) {
                        this.count = count;
                        this.peer = this;
                    }

                    int combine(int step) {
                        int result;
                        result = step + 1;
                        return result + peer.total;
                    }

                    int next(int step) {
                        if (step < 0) return 0;
                        int doubled = step * 2;
                        this.total += doubled;
                        return doubled + count + helper();
                    }

                    private int helper() {
                        return total;
                    }
                }
                """);
        write("src/main/java/IFixable.java", """
                interface IFixable {
                    default int twice(int value) {
                        return value * 2;
                    }
                }
                """);
        // Only the fixable files are under test: the broken fixtures would keep Checkstyle red.
        try (var files = Files.list(projectDir.resolve("src/main/java"))) {
            for (Path file : files.filter(path -> !Set.of("Fixable.java", "IFixable.java")
                    .contains(path.getFileName().toString())).toList()) {
                Files.delete(file);
            }
        }

        BuildResult fixed = runner(FIX_STYLE_TASK).build();

        assertEquals(TaskOutcome.SUCCESS, fixed.task(":" + FIX_STYLE_TASK).getOutcome(), fixed.getOutput());
        String source = Files.readString(projectDir.resolve("src/main/java/Fixable.java"));
        assertTrue(source.contains("private final int count;"), source);
        assertTrue(source.contains("Fixable(final int count)"), source);
        assertTrue(source.contains("int next(final int step)"), source);
        assertTrue(source.contains("final int doubled = step * 2;"), source);
        assertTrue(source.contains("if (step < 0) {"), "a single statement gets braces: " + source);
        assertTrue(source.contains("this.count") && source.contains("this.helper()"), source);
        assertTrue(source.contains("final int result;"), "a local assigned after its declaration: " + source);
        assertTrue(source.contains("this.peer.total"), "a field that is the receiver of a field access: " + source);
        assertTrue(source.contains("private int total = 1;"), "a field that changes stays non-final: " + source);
        String fixableInterface = Files.readString(projectDir.resolve("src/main/java/IFixable.java"));
        assertTrue(fixableInterface.contains("default int twice(int value)"),
                "interface method parameters stay as written: " + fixableInterface);

        BuildResult checked = runner("checkstyleMain").build();
        assertEquals(TaskOutcome.SUCCESS, checked.task(":checkstyleMain").getOutcome(), checked.getOutput());
    }

    @Test
    void enhancedForVariablesAreFinalUnlessReassigned() throws Exception {
        clearSources();
        source("EnhancedFor", """
                final class EnhancedFor {
                    int sum(final int[] values) {
                        int total = 0;
                        for (int value : values) {
                            total += value;
                        }
                        for (int value : values) {
                            value++;
                            total += value;
                        }
                        return total;
                    }
                }
                """);

        BuildResult broken = runner("checkstyleMain").buildAndFail();
        assertTrue(broken.getOutput().contains("Variable 'value' should be declared final."), broken.getOutput());

        runner(FIX_STYLE_TASK).build();
        String fixed = Files.readString(projectDir.resolve("src/main/java/EnhancedFor.java"));
        assertTrue(fixed.contains("for (final int value : values)"), fixed);
        assertTrue(fixed.contains("for (int value : values)"), "a reassigned iteration variable stays mutable:\n" + fixed);
        runner("checkstyleMain").build();
    }

    @Test
    void oneFixStyleRunOfTheReportedJsonFileTestIsFinal() throws Exception {
        clearSources();
        write("settings.gradle", "rootProject.name = 'fixture'\ninclude 'common', 'loader'\n");
        write("build.gradle", """
                plugins {
                    id 'base'
                    id '%s'
                }
                subprojects {
                    apply plugin: 'java'
                    repositories { mavenCentral() }
                    dependencies {
                        implementation 'com.google.code.gson:gson:2.13.2'
                        implementation 'org.slf4j:slf4j-api:2.0.17'
                        testImplementation 'org.junit.jupiter:junit-jupiter-api:5.13.4'
                    }
                }
                project(':loader') {
                    dependencies { implementation project(':common') }
                }
                """.formatted(PLUGIN_ID));
        String storage = "io/github/brainage04/brainagelib/storage/";
        Path fixtures = Path.of("src/test/resources/brainagelib-fixpoint");
        for (String name : List.of("JsonFile", "AtomicFiles")) {
            write("common/src/main/java/" + storage + name + ".java",
                    Files.readString(fixtures.resolve(name + ".java.fixture")));
        }
        String testPath = "loader/src/test/java/" + storage + "JsonFileTest.java";
        write(testPath, Files.readString(fixtures.resolve("JsonFileTest.java.fixture")));
        write("common/src/main/java/io/github/brainage04/brainagelib/BrainageLib.java", """
                package io.github.brainage04.brainagelib;

                public final class BrainageLib {
                    public static final org.slf4j.Logger LOGGER =
                            org.slf4j.LoggerFactory.getLogger(BrainageLib.class);
                }
                """);

        runner("rewriteRun").build();
        git("init", "--quiet");
        git("add", testPath);
        git("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
                "commit", "--quiet", "-m", "Formatted source");
        runner(FIX_STYLE_TASK).build();
        String once = Files.readString(projectDir.resolve(testPath));
        write(testPath, Files.readString(fixtures.resolve("JsonFileTest.java.fixture")));
        runner(FIX_STYLE_TASK).build();
        assertEquals(once, Files.readString(projectDir.resolve(testPath)),
                "restored worktree bytes are formatted even when the result equals Git HEAD");
        runner(FIX_STYLE_TASK).build();

        assertEquals(once, Files.readString(projectDir.resolve(testPath)),
                "a second fixStyle run changes nothing in the reported JsonFileTest bytes");
        assertTrue(once.contains("if (settings.version != 1) {"), once);
    }

    @Test
    void oneFixStyleRunOfAMultiLoaderLayoutIsFinal() throws Exception {
        clearSources();
        write("settings.gradle", "rootProject.name = 'fixture'\ninclude 'common', 'loader'\n");
        write("build.gradle", """
                plugins {
                    id 'base'
                    id '%s'
                }

                allprojects {
                    repositories {
                        mavenCentral()
                    }
                }
                """.formatted(PLUGIN_ID));
        write("common/build.gradle", "plugins {\n    id 'java'\n}\n");
        write("loader/build.gradle", """
                plugins {
                    id 'java'
                }

                sourceSets {
                    gametest {
                        java.srcDir('../common/src/gametest/java')
                    }
                }
                """);
        write("loader/build.gradle", Files.readString(projectDir.resolve("loader/build.gradle"))
                + "\ndependencies { gametestImplementation 'com.google.code.gson:gson:2.13.2' }\n");
        String wide = """
                final class Wide {
                    int combine(int firstOperand, int secondOperand, int thirdOperand, int fourth, int fifth) {
                        int total = firstOperand + secondOperand + thirdOperand + fourth + fifth + 1;
                        return total;
                    }

                    private static final com.google.gson.Gson GSON = new com.google.gson.Gson();

                    java.util.function.Function<String, Settings> decoder() {
                        return document -> {
                            Settings settings = GSON.fromJson(document, Settings.class);
                            if (settings.version != 1)
                                throw new com.google.gson.JsonParseException(
                                        "Unsupported version " + settings.version);
                            return settings;
                        };
                    }

                    private record Settings(int version, boolean enabled) {}
                }
                """;
        Path file = projectDir.resolve("common/src/gametest/java/Wide.java");
        write("common/src/gametest/java/Wide.java", wide);

        runner(FIX_STYLE_TASK).build();
        String once = Files.readString(file);
        runner(FIX_STYLE_TASK).build();

        assertTrue(once.contains("final int firstOperand"), once);
        assertEquals(once, Files.readString(file), "a second fixStyle run changes nothing");
    }

    @Test
    void fixStyleKeepsTheRecipesOfTheProjectsOwnRewriteYml() throws Exception {
        clearSources();
        write("rewrite.yml", """
                type: specs.openrewrite.org/v1beta/recipe
                name: fixture.Lowercase
                recipeList:
                  - org.openrewrite.java.ChangeMethodName:
                      methodPattern: java.lang.String toUpperCase()
                      newMethodName: toLowerCase
                """);
        write("src/main/java/Stars.java", """
                import java.util.*;

                final class Stars {
                    private final List<String> names = new ArrayList<>();

                    String first() {
                        return this.names.get(0).toUpperCase();
                    }
                }
                """);
        write("build.gradle", Files.readString(projectDir.resolve("build.gradle"))
                + "\nrewrite { activeRecipe('fixture.Lowercase') }\n");

        runner(FIX_STYLE_TASK).build();

        String fixed = Files.readString(projectDir.resolve("src/main/java/Stars.java"));
        assertTrue(fixed.contains("toLowerCase()"), "the project's own recipe ran:\n" + fixed);
        assertTrue(fixed.contains("import java.util.ArrayList;") && fixed.contains("import java.util.List;"),
                "the star import was expanded:\n" + fixed);
    }

    @Test
    void fixStyleReplacesAStarImportWithTheTypesTheFileUses() throws Exception {
        clearSources();
        write("src/main/java/Stars.java", """
                import static java.lang.Math.*;
                import java.util.*;

                final class Stars {
                    private final Map<String, Integer> sizes = new HashMap<>();

                    int pick(final List<Integer> values) {
                        return max(values.get(0), abs(values.get(1)));
                    }
                }
                """);

        runner(FIX_STYLE_TASK).build();

        String fixed = Files.readString(projectDir.resolve("src/main/java/Stars.java"));
        assertFalse(fixed.contains("*;"), fixed);
        for (String expected : List.of("import static java.lang.Math.abs;", "import static java.lang.Math.max;",
                "import java.util.HashMap;", "import java.util.List;", "import java.util.Map;")) {
            assertTrue(fixed.contains(expected), expected + " in\n" + fixed);
        }
        runner("checkstyleMain").build();
    }

    @Test
    void fixStyleLeavesCompilingFormattedCodeWhereItCannotAddFinal() throws Exception {
        try (var files = Files.list(projectDir.resolve("src/main/java"))) {
            for (Path file : files.toList()) {
                Files.delete(file);
            }
        }
        write("src/main/java/Tricky.java", """
                final class Tricky {
                    private final Holder holder = new Holder();

                    final class Inner {
                        int value() {
                            return holder.value;
                        }
                    }

                    static final class Holder {
                        int value;
                    }

                    int siblings(int step, int count) {
                        int first, second;
                        first = 1;
                        second = 2;
                        second++;
                        ++ /* working counter */ count;
                        return first + second + step + count;
                    }
                }
                """);

        BuildResult fixed = runner(FIX_STYLE_TASK).build();

        assertEquals(TaskOutcome.SUCCESS, fixed.task(":" + FIX_STYLE_TASK).getOutcome(), fixed.getOutput());
        String source = Files.readString(projectDir.resolve("src/main/java/Tricky.java"));
        assertTrue(source.contains("Tricky.this.holder.value"), "the enclosing instance is named: " + source);
        assertTrue(source.contains("int first, second;"), "a declaration with a variable that changes: " + source);
        assertTrue(source.contains("int count"), "a parameter that the body increments: " + source);
        assertTrue(source.contains("final int step"), source);
        BuildResult built = runner("compileJava", "spotlessCheck").build();
        assertEquals(TaskOutcome.SUCCESS, built.task(":compileJava").getOutcome(), built.getOutput());
        assertEquals(TaskOutcome.SUCCESS, built.task(":spotlessJava").getOutcome(), built.getOutput());
    }

    @Test
    void fixStyleCoversAJavaRootAndItsJavaSubproject() throws Exception {
        try (var files = Files.walk(projectDir.resolve("src"))) {
            for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        }
        write("settings.gradle", "rootProject.name = 'fixture'\ninclude 'sub'\n");
        write("build.gradle", """
                plugins {
                    id 'java'
                    id '%s'
                }

                allprojects {
                    repositories {
                        mavenCentral()
                    }
                }
                """.formatted(PLUGIN_ID));
        write("sub/build.gradle", "plugins {\n    id 'java'\n}\n");
        String unfixed = """
                final class %s {
                    int twice(int value) {
                        int doubled = value * 2;
                        return doubled;
                    }
                }
                """;
        write("src/main/java/RootFixable.java", unfixed.formatted("RootFixable"));
        write("sub/src/main/java/SubFixable.java", unfixed.formatted("SubFixable"));

        BuildResult fixed = runner(FIX_STYLE_TASK).build();

        assertEquals(TaskOutcome.SUCCESS, fixed.task(":" + FIX_STYLE_TASK).getOutcome(), fixed.getOutput());
        assertTrue(Files.readString(projectDir.resolve("src/main/java/RootFixable.java"))
                .contains("int twice(final int value)"));
        String child = Files.readString(projectDir.resolve("sub/src/main/java/SubFixable.java"));
        assertTrue(child.contains("int twice(final int value)"), "the root's rewrite covers the subproject: " + child);
        assertTrue(child.contains("final int doubled"), child);
    }

    private static final String FIX_STYLE_TASK = "fixStyle";

    private void clearSources() throws IOException {
        try (var files = Files.walk(projectDir.resolve("src"))) {
            for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        }
    }

    private GradleRunner runner(String... arguments) {
        return GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withPluginClasspath()
                .withArguments(arguments);
    }

    private void git(String... arguments) throws Exception {
        List<String> command = new java.util.ArrayList<>(List.of("git"));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).directory(projectDir.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), output);
    }

    private void source(String name, String content) throws IOException {
        write("src/main/java/" + name + ".java", content);
    }

    private void write(String relative, String content) throws IOException {
        Path file = projectDir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    /** File simple name to the Checkstyle check classes that reported on it. */
    private Map<String, Set<String>> reportedChecks() throws Exception {
        Map<String, Set<String>> byFile = new TreeMap<>();
        NodeList files = report().getElementsByTagName("file");
        for (int index = 0; index < files.getLength(); index++) {
            Element file = (Element) files.item(index);
            NodeList errors = file.getElementsByTagName("error");
            if (errors.getLength() == 0) {
                continue;
            }
            String name = Path.of(file.getAttribute("name")).getFileName().toString().replace(".java", "");
            Set<String> checks = new TreeSet<>();
            for (int error = 0; error < errors.getLength(); error++) {
                String source = ((Element) errors.item(error)).getAttribute("source");
                checks.add(source.substring(source.lastIndexOf('.') + 1));
            }
            byFile.put(name, checks);
        }
        return byFile;
    }

    private Set<String> severities() throws Exception {
        Set<String> severities = new TreeSet<>();
        NodeList errors = report().getElementsByTagName("error");
        for (int index = 0; index < errors.getLength(); index++) {
            severities.add(((Element) errors.item(index)).getAttribute("severity"));
        }
        return severities;
    }

    private Document report() throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(projectDir.resolve(REPORT).toFile());
    }
}
