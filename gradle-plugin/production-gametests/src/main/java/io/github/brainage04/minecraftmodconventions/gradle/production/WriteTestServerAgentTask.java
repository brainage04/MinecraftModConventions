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
import java.util.List;
import java.util.function.Function;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

@DisableCachingByDefault(because = "Writes one small JAR; caching costs more than writing it again")
public abstract class WriteTestServerAgentTask extends DefaultTask {
    public static final String NAME = "writeTestServerAgent";
    private static final String AGENT_JAR = "test-server-agent.jar";
    private static final String JVM_ARGUMENT = "-javaagent:";
    private static final String AGENT_PACKAGE = TestServerAgent.class.getPackageName().replace('.', '/') + "/";
    private static final List<String> AGENT_CLASSES = List.of(
            "TestServerAgent.class", "MessageCollector.class", "MessageCollector$1.class", "MessageCollector$Hook.class",
            "MessageCollector$Burst.class", "MessageCollector$Text.class");

    @Input
    public List<byte[]> getAgentClasses() {
        return AGENT_CLASSES.stream().map(WriteTestServerAgentTask::read).toList();
    }

    private static byte[] read(String agentClass) {
        try (InputStream agent = TestServerAgent.class.getResourceAsStream(agentClass)) {
            return agent.readAllBytes();
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot read " + agentClass, exception);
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
            List<byte[]> classes = getAgentClasses();
            for (int index = 0; index < classes.size(); index++) {
                jar.putNextEntry(new JarEntry(AGENT_PACKAGE + AGENT_CLASSES.get(index)));
                jar.write(classes.get(index));
            }
        }
    }

    private static TaskProvider<WriteTestServerAgentTask> agent(Project project) {
        if (project.getTasks().getNames().contains(NAME)) {
            return project.getTasks().named(NAME, WriteTestServerAgentTask.class);
        }
        return project.getTasks().register(NAME, WriteTestServerAgentTask.class, task -> {
            task.setDescription("Writes the Java agent that stops the GameTest servers from waiting for the disk and collects the messages.");
            task.getAgentJar().set(project.getLayout().getBuildDirectory()
                    .file("minecraftmodconventions/" + AGENT_JAR));
        });
    }

    public static void loadIntoDevelopmentRun(Project project, String runName) {
        TaskProvider<WriteTestServerAgentTask> agent = agent(project);
        MessageCheck.register(project, runName);
        project.getTasks().withType(JavaExec.class).matching(run -> run.getName().equals(runName)).configureEach(run -> {
            run.dependsOn(agent);
            run.jvmArgs(jvmArgument(project, run, agent));
            MessageCheck.surround(run);
        });
    }

    public static <T extends Task> void loadIntoProductionRun(
            Project project,
            TaskProvider<T> run,
            Function<T, ListProperty<String>> jvmArguments
    ) {
        TaskProvider<WriteTestServerAgentTask> agent = agent(project);
        MessageCheck.register(project, run.getName());
        run.configure(task -> {
            task.dependsOn(agent);
            jvmArguments.apply(task).add(jvmArgument(project, task, agent));
            MessageCheck.surround(task);
        });
    }

    /** The JVM arguments of one run for another run, which gets the agent with a folder of its own. */
    public static List<String> withoutAgent(List<String> jvmArguments) {
        return jvmArguments.stream().filter(argument -> !(argument.startsWith(JVM_ARGUMENT) && argument.contains(AGENT_JAR + "="))).toList();
    }

    private static String jvmArgument(Project project, Task run, TaskProvider<WriteTestServerAgentTask> agent) {
        return JVM_ARGUMENT + agent.get().getAgentJar().get().getAsFile().getAbsolutePath()
                + "=" + MessageCheck.directory(project, run.getName()).getAbsolutePath();
    }
}
