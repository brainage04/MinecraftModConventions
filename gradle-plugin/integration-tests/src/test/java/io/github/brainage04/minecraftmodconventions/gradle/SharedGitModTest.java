package io.github.brainage04.minecraftmodconventions.gradle;

import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Builds of the Git mod {@code extramod}, whose {@code gradlew} is a shell script, from several projects. */
@Timeout(value = 10, unit = TimeUnit.MINUTES)
class SharedGitModTest {
    private static final String INVOCATION = "--no-daemon --console=plain collectReleaseArtifacts";
    private static final String WAITING = "Waiting for another build of ";
    private static final String WRITE_JARS = """
            mkdir -p build/libs
            echo "%1$s fabric" > build/libs/extramod-1.0.0.jar
            echo "%1$s neoforge" > build/libs/extramod-neoforge-1.0.0.jar
            """;

    @TempDir
    Path directory;

    private Path cache;
    private Path builds;
    private final List<String> commits = new ArrayList<>();

    @BeforeEach
    void createRepository() throws Exception {
        builds = directory.resolve("builds.log");
        git("init", "--quiet", "extramod");
    }

    @AfterEach
    void removeCommitsFromTheTestKitHome() throws IOException {
        if (cache == null) {
            return;
        }
        for (String commit : commits) {
            for (Path entry : entries(commit)) {
                try (Stream<Path> files = Files.walk(entry)) {
                    for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                        Files.delete(file);
                    }
                }
            }
        }
    }

    @Test
    void twoBuildsOfOneCommitAtOnceBuildItOnce() throws Exception {
        Path waiting = directory.resolve("waiting");
        String commit = commit("while [ ! -e '" + waiting + "' ]; do sleep 0.1; done\n" + WRITE_JARS.formatted("one"));
        Path first = project("first", "extramod", commit);
        Path second = project("second", "extramod", commit);

        StringWriter firstOutput = new StringWriter();
        StringWriter secondOutput = new StringWriter();
        CompletableFuture<Void> both = CompletableFuture.allOf(
                CompletableFuture.runAsync(() -> runner(first).forwardStdOutput(firstOutput).build()),
                CompletableFuture.runAsync(() -> runner(second).forwardStdOutput(secondOutput).build()));
        while (!both.isDone() && !(firstOutput + "" + secondOutput).contains(WAITING)
                && (!Files.exists(builds) || Files.readAllLines(builds).size() < 2)) {
            Thread.sleep(100);
        }
        Files.createFile(waiting);
        both.join();

        assertTrue((firstOutput + "" + secondOutput).contains(WAITING));
        assertEquals(List.of(INVOCATION), Files.readAllLines(builds));
        for (Path project : List.of(first, second)) {
            assertEquals("extramod-1.0.0.jar=one fabric\nextramod-neoforge-1.0.0.jar=one neoforge\n", result(project));
            assertFalse(Files.exists(project.resolve(".gradle/minecraftmodconventions")));
        }
        Path releaseJars = cache.resolve(commit);
        assertEquals(List.of(releaseJars, cache.resolve(commit + ".lock")), entries(commit));
        assertFalse(Files.isWritable(releaseJars.resolve("extramod-1.0.0.jar")));
    }

    @Test
    void twoIncludedBuildsOfOneGradleRunBuildTheCommitOnce() throws Exception {
        String commit = commit("sleep 5\n" + WRITE_JARS.formatted("one"));
        Path first = project("first", "extramod", commit);
        Path second = project("second", "extramod", commit);
        Path composite = Files.createDirectories(directory.resolve("composite"));
        Files.writeString(composite.resolve("settings.gradle"), "includeBuild '../first'\nincludeBuild '../second'\n");
        Files.writeString(composite.resolve("build.gradle"), """
                tasks.register('useExtraMod') {
                    dependsOn gradle.includedBuild('first').task(':useExtraMod')
                    dependsOn gradle.includedBuild('second').task(':useExtraMod')
                }
                """);

        runner(composite).build();

        assertEquals(List.of(INVOCATION), Files.readAllLines(builds));
        assertEquals(result(first), result(second));
    }

    @Test
    void aChangedCommitIsBuiltAndAnotherAddressOfABuiltOneIsNot() throws Exception {
        String old = commit(WRITE_JARS.formatted("old"));
        Path project = project("project", "extramod", old);
        runner(project).build();
        String changed = commit(WRITE_JARS.formatted("changed"));
        project("project", "extramod", changed);
        runner(project).build();
        assertEquals("extramod-1.0.0.jar=changed fabric\nextramod-neoforge-1.0.0.jar=changed neoforge\n", result(project));
        assertEquals(2, Files.readAllLines(builds).size());

        project("project", "no-such-mirror", old);
        runner(project).build();
        assertEquals("extramod-1.0.0.jar=old fabric\nextramod-neoforge-1.0.0.jar=old neoforge\n", result(project));
        assertEquals(2, Files.readAllLines(builds).size());
    }

    @Test
    void aBuildKilledHalfwayLeavesNothingThatALaterOneUses() throws Exception {
        Path killed = directory.resolve("killed");
        String commit = commit("""
                if [ ! -e '%1$s' ]; then
                  touch '%1$s'
                  mkdir -p build/libs
                  echo half > build/libs/extramod-1.0.0.jar
                  kill -9 $PPID
                  exit 1
                fi
                """.formatted(killed) + WRITE_JARS.formatted("whole"));
        Path project = project("project", "extramod", commit);

        assertThrows(RuntimeException.class, () -> runner(project).build());
        findCache(project);
        assertFalse(Files.exists(cache.resolve(commit)));
        assertEquals(2, entries(commit).size(), "the lock file and the work directory of the killed build");

        runner(project).build();
        assertEquals("extramod-1.0.0.jar=whole fabric\nextramod-neoforge-1.0.0.jar=whole neoforge\n", result(project));
        assertEquals(List.of(cache.resolve(commit), cache.resolve(commit + ".lock")), entries(commit));

        Files.createDirectories(cache.resolve(commit + ".building1/extramod"));
        runner(project("other", "extramod", commit)).build();
        assertEquals(List.of(cache.resolve(commit), cache.resolve(commit + ".lock")), entries(commit));
    }

    @Test
    void theProjectPropertiesOfOneBuildDoNotReachTheSharedOne() throws Exception {
        String commit = commit(WRITE_JARS.formatted("${ORG_GRADLE_PROJECT_own-none} ${UNRELATED-none}"));
        Path project = project("project", "extramod", commit);
        Map<String, String> environment = new HashMap<>(System.getenv());
        environment.put("ORG_GRADLE_PROJECT_own", "property");
        environment.put("UNRELATED", "variable");

        runner(project).withEnvironment(environment).build();

        assertEquals("extramod-1.0.0.jar=none variable fabric\nextramod-neoforge-1.0.0.jar=none variable neoforge\n", result(project));
    }

    @Test
    void aBuildWithoutReleaseJarsFailsAndIsNotKept() throws Exception {
        String commit = commit("mkdir -p build/libs\n");
        Path project = project("project", "extramod", commit);

        assertTrue(runner(project).buildAndFail().getOutput().contains("left no JAR in build/libs"));
        findCache(project);
        assertEquals(List.of(cache.resolve(commit + ".lock")), entries(commit));
    }

    /** Commits a {@code gradlew} that logs its arguments and then runs {@code script}. */
    private String commit(String script) throws Exception {
        Path repository = directory.resolve("extramod");
        Path gradlew = repository.resolve("gradlew");
        // The path of this test's directory makes the commit unlike that of any earlier run.
        Files.writeString(gradlew, "#!/bin/sh\nset -e\necho \"$*\" >> '" + builds + "'\n" + script);
        assertTrue(gradlew.toFile().setExecutable(true));
        git("-C", "extramod", "add", "gradlew");
        git("-C", "extramod", "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
                "-c", "commit.gpgSign=false", "commit", "--quiet", "-m", "Change");
        String commit = git("-C", "extramod", "rev-parse", "HEAD").strip();
        commits.add(commit);
        return commit;
    }

    private String git(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), output);
        return output;
    }

    private Path project(String name, String repository, String commit) throws IOException {
        Path project = Files.createDirectories(directory.resolve(name));
        Files.writeString(project.resolve("settings.gradle"), """
                pluginManagement {
                    repositories {
                        exclusiveContent {
                            forRepository { maven { url = uri('%s') } }
                            filter {
                                includeGroup('io.github.brainage04')
                                includeGroup('io.github.brainage04.integration-gametests')
                            }
                        }
                        mavenCentral()
                    }
                }
                rootProject.name = 'consumer'
                """.formatted(Path.of(System.getProperty("pluginTestRepository")).toUri()));
        Files.writeString(project.resolve("build.gradle"), """
                import io.github.brainage04.minecraftmodconventions.gradle.integration.BuildGitModTask
                import io.github.brainage04.minecraftmodconventions.gradle.integration.GitMod

                plugins {
                    id 'io.github.brainage04.integration-gametests' version '%s' apply false
                }

                def extraMod = BuildGitModTask.register(project, new GitMod('%s', '%s'))
                def releaseJars = extraMod.get().releaseJarsDirectory.get().asFile
                file('cache.txt').text = releaseJars.parent
                tasks.register('useExtraMod') {
                    dependsOn extraMod
                    doLast {
                        file('result.txt').text = releaseJars.listFiles().sort()
                                .collect { it.name + '=' + it.text }.join('')
                    }
                }
                """.formatted(System.getProperty("pluginTestVersion"), directory.resolve(repository), commit));
        return project;
    }

    private static GradleRunner runner(Path project) {
        return GradleRunner.create().withProjectDir(project.toFile()).withArguments("useExtraMod");
    }

    private String result(Path project) throws IOException {
        findCache(project);
        return Files.readString(project.resolve("result.txt"));
    }

    private void findCache(Path project) throws IOException {
        cache = Path.of(Files.readString(project.resolve("cache.txt")));
    }

    private List<Path> entries(String commit) throws IOException {
        try (Stream<Path> entries = Files.list(cache)) {
            return entries.filter(entry -> entry.getFileName().toString().startsWith(commit)).sorted().toList();
        }
    }
}
