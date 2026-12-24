package io.github.brainage04.minecraftmodconventions.gradle.integration;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.UntrackedTask;
import org.gradle.process.ExecOperations;

import javax.inject.Inject;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * Builds the release JARs of a Git mod once per Gradle user home and commit. The commit hash alone is the key: it names
 * the same sources whichever repo serves it.
 */
@UntrackedTask(because = "Its output is shared by every build of this Gradle user home, under a lock of its own.")
public abstract class BuildGitModTask extends DefaultTask {
    private static final String BUILD_TASK = "collectReleaseArtifacts";
    private static final String CACHE_DIRECTORY = "caches/minecraftmodconventions/git-mods";
    private static final String PROJECT_PROPERTY_VARIABLE_PREFIX = "ORG_GRADLE_PROJECT_";

    @Internal
    public abstract Property<GitMod> getGitMod();

    /** Holds nothing but the read-only release JARs. It does not exist until a build of the commit has finished. */
    @Internal
    public abstract DirectoryProperty getReleaseJarsDirectory();

    @Inject
    protected abstract ExecOperations getExecOperations();

    @Inject
    protected abstract FileSystemOperations getFileSystemOperations();

    /** The root project's task for {@code gitMod}, registered by the first caller. */
    public static TaskProvider<BuildGitModTask> register(Project project, GitMod gitMod) {
        Project root = project.getRootProject();
        String name = gitMod.name();
        String taskName = "buildGitMod" + Character.toUpperCase(name.charAt(0)) + name.substring(1) + gitMod.shortCommit();
        if (root.getTasks().getNames().contains(taskName)) {
            return root.getTasks().named(taskName, BuildGitModTask.class);
        }
        return root.getTasks().register(taskName, BuildGitModTask.class, task -> {
            task.setGroup("build");
            task.setDescription("Builds the release JARs of " + gitMod.repository() + " at " + gitMod.commit() + ".");
            task.getGitMod().set(gitMod);
            task.getReleaseJarsDirectory().fileValue(new File(root.getGradle().getGradleUserHomeDir(),
                    CACHE_DIRECTORY + "/" + gitMod.commit()));
        });
    }

    @TaskAction
    public void build() throws IOException {
        GitMod gitMod = getGitMod().get();
        Path releaseJars = getReleaseJarsDirectory().get().getAsFile().toPath();
        Path cache = Files.createDirectories(releaseJars.getParent());
        Path lockFile = cache.resolve(gitMod.commit() + ".lock");
        // Included builds run in one JVM, where a file lock throws instead of waiting, and may load this class twice.
        // An interned string is the same object for all of them.
        synchronized (lockFile.toString().intern()) {
            try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock _ = lock(channel, gitMod)) {
                // The age of the lock file tells a cleanup when a build last used the commit. Files.setLastModifiedTime
                // would open and close the file once more, and on Linux closing any descriptor of it drops the lock.
                channel.write(ByteBuffer.allocate(1), 0);
                if (!Files.isDirectory(releaseJars)) {
                    deleteLeftovers(cache, gitMod);
                    Path work = Files.createTempDirectory(cache, gitMod.commit() + ".building");
                    try {
                        Files.move(buildReleaseJars(work, gitMod), releaseJars, StandardCopyOption.ATOMIC_MOVE);
                    } finally {
                        getFileSystemOperations().delete(spec -> spec.delete(work));
                    }
                }
            }
        }
    }

    private FileLock lock(FileChannel channel, GitMod gitMod) throws IOException {
        FileLock lock = channel.tryLock();
        if (lock != null) {
            return lock;
        }
        getLogger().lifecycle("Waiting for another build of {} at {}", gitMod.repository(), gitMod.commit());
        return channel.lock();
    }

    private void deleteLeftovers(Path cache, GitMod gitMod) throws IOException {
        try (DirectoryStream<Path> leftovers = Files.newDirectoryStream(cache, gitMod.commit() + ".building*")) {
            getFileSystemOperations().delete(spec -> spec.delete(leftovers));
        }
    }

    private Path buildReleaseJars(Path work, GitMod gitMod) throws IOException {
        Path checkout = Files.createDirectory(work.resolve(gitMod.name()));
        getLogger().lifecycle("Building {} at {}", gitMod.repository(), gitMod.commit());
        git(checkout, "init", "--quiet");
        git(checkout, "fetch", "--quiet", "--depth", "1", gitMod.repository(), gitMod.commit());
        git(checkout, "checkout", "--quiet", "--detach", gitMod.commit());
        getExecOperations().exec(spec -> {
            spec.setWorkingDir(checkout);
            spec.setExecutable(checkout.resolve("gradlew").toString());
            spec.setArgs(List.of("--no-daemon", "--console=plain", BUILD_TASK));
            // Every other build gets this result, so the properties of this one must not reach it.
            spec.getEnvironment().keySet().removeIf(variable -> variable.startsWith(PROJECT_PROPERTY_VARIABLE_PREFIX));
            spec.environment("JAVA_HOME", System.getProperty("java.home"));
        });

        Path libs = checkout.resolve("build/libs");
        Path collected = Files.createDirectory(work.resolve("release-jars"));
        boolean empty = true;
        if (Files.isDirectory(libs)) {
            try (DirectoryStream<Path> jars = Files.newDirectoryStream(libs, "*.jar")) {
                for (Path jar : jars) {
                    empty = false;
                    Path target = Files.move(jar, collected.resolve(jar.getFileName()));
                    try (FileChannel written = FileChannel.open(target, StandardOpenOption.WRITE)) {
                        written.force(true);
                    }
                    if (!target.toFile().setReadOnly()) {
                        throw new GradleException("Cannot make " + target + " read-only.");
                    }
                }
            }
        }
        if (empty) {
            throw new GradleException(BUILD_TASK + " of " + gitMod.repository() + " at " + gitMod.commit()
                    + " left no JAR in build/libs.");
        }
        return collected;
    }

    private void git(Path checkout, String... arguments) {
        getExecOperations().exec(spec -> {
            spec.setWorkingDir(checkout);
            spec.setExecutable("git");
            spec.setArgs(List.of(arguments));
        });
    }
}
