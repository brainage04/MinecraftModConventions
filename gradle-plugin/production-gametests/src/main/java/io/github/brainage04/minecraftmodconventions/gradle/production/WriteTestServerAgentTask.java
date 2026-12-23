package io.github.brainage04.minecraftmodconventions.gradle.production;

import org.gradle.api.DefaultTask;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.JavaExec;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.work.DisableCachingByDefault;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.function.Function;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

@DisableCachingByDefault(because = "Writes one small JAR; caching costs more than writing it again")
public abstract class WriteTestServerAgentTask extends DefaultTask {
    public static final String NAME = "writeTestServerAgent";
    private static final String AGENT_CLASS_FILE = TestServerAgent.class.getName().replace('.', '/') + ".class";

    @Input
    public byte[] getAgentClass() {
        try (InputStream agent = TestServerAgent.class.getClassLoader().getResourceAsStream(AGENT_CLASS_FILE)) {
            return agent.readAllBytes();
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot read " + AGENT_CLASS_FILE, exception);
        }
    }

    @OutputFile
    public abstract RegularFileProperty getAgentJar();

    @TaskAction
    public void write() throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().putValue("Premain-Class", TestServerAgent.class.getName());
        try (JarOutputStream jar = new JarOutputStream(
                Files.newOutputStream(getAgentJar().get().getAsFile().toPath()), manifest)) {
            jar.putNextEntry(new JarEntry(AGENT_CLASS_FILE));
            jar.write(getAgentClass());
        }
    }

    private static TaskProvider<WriteTestServerAgentTask> agent(Project project) {
        if (project.getTasks().getNames().contains(NAME)) {
            return project.getTasks().named(NAME, WriteTestServerAgentTask.class);
        }
        return project.getTasks().register(NAME, WriteTestServerAgentTask.class, task -> {
            task.setDescription("Writes the Java agent that stops the GameTest servers from waiting for the disk.");
            task.getAgentJar().set(project.getLayout().getBuildDirectory()
                    .file("minecraftmodconventions/test-server-agent.jar"));
        });
    }

    /** Loads the agent into the development GameTest server that the Loom task {@code runName} starts. */
    public static void loadIntoDevelopmentRun(Project project, String runName) {
        TaskProvider<WriteTestServerAgentTask> agent = agent(project);
        project.getTasks().withType(JavaExec.class).matching(run -> run.getName().equals(runName)).configureEach(run -> {
            run.dependsOn(agent);
            run.jvmArgs(jvmArgument(agent));
        });
    }

    /** Loads the agent into the production GameTest server that {@code run} starts. */
    public static <T extends Task> void loadIntoProductionRun(
            Project project,
            TaskProvider<T> run,
            Function<T, ListProperty<String>> jvmArguments
    ) {
        TaskProvider<WriteTestServerAgentTask> agent = agent(project);
        run.configure(task -> {
            task.dependsOn(agent);
            jvmArguments.apply(task).add(jvmArgument(agent));
        });
    }

    private static String jvmArgument(TaskProvider<WriteTestServerAgentTask> agent) {
        return "-javaagent:" + agent.get().getAgentJar().get().getAsFile().getAbsolutePath();
    }
}
