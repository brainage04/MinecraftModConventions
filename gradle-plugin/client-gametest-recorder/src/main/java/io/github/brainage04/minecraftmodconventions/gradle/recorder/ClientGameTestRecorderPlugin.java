package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import io.github.brainage04.minecraftmodconventions.gradle.production.ClientGameTestOptions;
import io.github.brainage04.minecraftmodconventions.gradle.production.ClientGameTestProductionRunTask;
import io.github.brainage04.minecraftmodconventions.gradle.production.ClientLaunchEnvironment;
import io.github.brainage04.minecraftmodconventions.gradle.production.PrepareProductionGameTestRunsTask;
import io.github.brainage04.minecraftmodconventions.gradle.production.ProductionGameTestExtension;
import io.github.brainage04.minecraftmodconventions.gradle.production.ProductionGameTestsPlugin;
import io.github.brainage04.minecraftmodconventions.gradle.production.RequireNewestConventionsTask;
import net.fabricmc.loom.api.LoomGradleExtensionAPI;
import net.fabricmc.loom.task.AbstractRunTask;
import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.file.FileCollection;
import org.gradle.api.provider.Provider;
import org.gradle.api.provider.ProviderFactory;
import org.gradle.api.tasks.JavaExec;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

public final class ClientGameTestRecorderPlugin implements Plugin<Project> {
    public static final String PLUGIN_ID = "io.github.brainage04.client-gametest-recorder";
    private static final String PRODUCTION_GAMETESTS_PLUGIN_ID = "io.github.brainage04.production-gametests";
    private static final String CLIENT_GAMETEST_ENABLED_PROPERTY = "minecraftmodconventions.clientGameTest";
    private static final String RUNTIME_HELPER_GROUP = "io.github.brainage04";
    private static final String RUNTIME_HELPER_NAME = "minecraftmodconventions";
    static final String RUNTIME_HELPER_VERSION_PROPERTY = "minecraftmodconventions_version";
    private static final String RUNTIME_PROPERTY_PREFIX = "minecraftmodconventions.clientGameTestRecorder.";

    @Override
    public void apply(Project project) {
        requireLoom(project);
        ClientGameTestRecorderExtension extension = project.getExtensions().create(
                "clientGameTestRecorder",
                ClientGameTestRecorderExtension.class,
                project.getObjects(),
                project.getLayout(),
                project.getProviders()
        );
        project.getPluginManager().withPlugin(
                PRODUCTION_GAMETESTS_PLUGIN_ID,
                _ -> configureProductionGameTests(project, extension)
        );
        String recordingRunDirectory = project.getProviders()
                .environmentVariable("GTR_RECORDING_RUN_DIR")
                .getOrNull();
        if (recordingRunDirectory != null && !recordingRunDirectory.isBlank()) {
            extension.getRunDir().fileValue(project.file(recordingRunDirectory));
        }

        TaskProvider<PrepareClientGameTestRunTask> prepareTask = project.getTasks().register(
                "prepareClientGameTestRun",
                PrepareClientGameTestRunTask.class,
                task -> configurePrepareTask(project, extension, task)
        );
        prepareTask.configure(task -> task.mustRunAfter(project.getTasks().matching(candidate -> candidate.getName().equals("deleteGameTestRunDir"))));

        TaskProvider<RecordClientGameTestTask> record = project.getTasks().register("recordClientGameTest", RecordClientGameTestTask.class, task -> {
            task.setGroup("verification");
            task.setDescription("Runs the Fabric client GameTest task under a recorded Xvfb/PipeWire/ffmpeg session.");
            task.getProjectDirectory().convention(project.getRootProject().getLayout().getProjectDirectory());
            task.getRunDirectory().convention(extension.getRunDir());
            task.getRecordingAudioDeviceProjectProperty().convention(extension.getRecordingAudioDeviceProperty());
            task.getRunTaskName().convention(clientGameTestTaskPath(project.getPath()));
            task.getForwardedGradleArguments().convention(forwardedGradleArguments(project, extension));
            task.getRecordingDisplay().convention(recordingDisplay(project));
            task.getExpectedRenderer().convention(expectedRenderer(project));
            task.getRealPace().convention(extension.getRealPace());
            task.getFilmClasses().from(project.provider(() -> hasRecordingSources(project)
                    ? classes(project, SourceSet.MAIN_SOURCE_SET_NAME, "client", ProductionGameTestsPlugin.RECORDING_SOURCE_SET)
                    : classes(project, SourceSet.MAIN_SOURCE_SET_NAME, "client", "gametest")));
            task.getGameTestClasses().from(project.provider(() -> classes(project, "gametest")));
            task.getOutputs().upToDateWhen(_ -> false);
        });
        RequireNewestConventionsTask.requireFor(project, record);

        project.afterEvaluate(_ -> project.getTasks()
                .matching(task -> task.getName().equals("runClientGameTest"))
                .configureEach(task -> configureRunClientGameTest(project, extension, prepareTask, task)));
    }

    private static List<FileCollection> classes(Project project, String... names) {
        List<FileCollection> classes = new ArrayList<>();
        Project common = project.getRootProject().findProject(":common");
        for (Project module : common == null ? List.of(project) : List.of(project, common)) {
            SourceSetContainer sourceSets = module.getExtensions().getByType(SourceSetContainer.class);
            for (String name : names) {
                SourceSet sourceSet = sourceSets.findByName(name);
                if (sourceSet != null) {
                    classes.add(sourceSet.getOutput().getClassesDirs());
                }
            }
        }
        return classes;
    }

    /** Without its own source set, a film is code of the GameTests. */
    private static boolean hasRecordingSources(Project project) {
        SourceSet recording = project.getExtensions().getByType(SourceSetContainer.class)
                .findByName(ProductionGameTestsPlugin.RECORDING_SOURCE_SET);
        return recording != null && !recording.getJava().isEmpty();
    }

    static boolean drivesLoomClientGameTestRun(Project project) {
        String configuredRun = project.getTasks()
                .named("recordClientGameTest", RecordClientGameTestTask.class)
                .map(task -> task.getRunTaskName().getOrElse(""))
                .getOrElse("");
        return configuredRun.endsWith("runClientGameTest");
    }

    static String clientGameTestTaskPath(String projectPath) {
        return ":".equals(projectPath) ? "runClientGameTest" : projectPath + ":runClientGameTest";
    }

    static String clientGameTestRunDirectory(Project project, File runDirectory) {
        return project.relativePath(runDirectory);
    }

    private static void configureProductionGameTests(Project project, ClientGameTestRecorderExtension extension) {
        addRuntimeHelperDependencies(project, extension);
        Provider<Boolean> recorderManaged = project.getProviders().environmentVariable("GTR_RECORDING_MANAGED_XVFB")
                .map(Boolean::parseBoolean)
                .orElse(false);
        ProductionGameTestExtension production = project.getExtensions().getByType(ProductionGameTestExtension.class);
        production.getClientUseXvfb().convention(recorderManaged.map(managed -> !managed));
        production.getClientSilenceAudio().convention(recorderManaged.map(managed -> !managed));
        project.getTasks().withType(PrepareProductionGameTestRunsTask.class).configureEach(task -> {
            task.getClientSoundDevice().set(recordingAudioDevice(project, extension));
            task.getDisableSocialInteractionsToast().set(extension.getDisableSocialInteractionsToast());
            task.getGpuRendering().set(gpuRendering(project));
        });
        project.getTasks().withType(ClientGameTestProductionRunTask.class).configureEach(task -> {
            task.getJvmArgs().add(runtimeProperty("inputOverlay", extension.effectiveInputOverlay().get()));
            task.getJvmArgs().add(runtimeProperty("film", extension.effectiveFilm().get()));
            task.getJvmArgs().add(runtimeProperty("realPace", extension.getRealPace().getOrElse(false)));
            task.getJvmArgs().add(modId(project));
            task.getJvmArgs().add(advancements(project));
            ClientStartupDeadline.install(
                    task,
                    readyFile(project, task),
                    extension.getClientStartupTimeoutSeconds(),
                    task.getJvmArgs()::add
            );
        });
    }

    private static Path readyFile(Project project, Task task) {
        return project.getLayout().getBuildDirectory()
                .file("minecraftmodconventions/client-ready/" + task.getName())
                .get().getAsFile().toPath();
    }

    private static Provider<String> recordingAudioDevice(Project project, ClientGameTestRecorderExtension extension) {
        ProviderFactory providers = project.getProviders();
        return extension.getRecordingAudioDeviceProperty()
                .flatMap(providers::gradleProperty)
                .orElse(extension.getRecordingAudioDeviceEnv().flatMap(providers::environmentVariable))
                .orElse("");
    }

    private static Provider<String> recordingDisplay(Project project) {
        Provider<String> property = project.getProviders().gradleProperty(ClientGpuCapture.DISPLAY_PROPERTY);
        Provider<String> environment = project.getProviders().environmentVariable(ClientGpuCapture.DISPLAY_ENV);
        Provider<ClientGpuCapture.HostDisplay> host = hostDisplay(project);
        return project.getProviders()
                .provider(() -> ClientGpuCapture.resolveDisplay(
                        property.getOrNull(),
                        environment.getOrNull(),
                        host.get(),
                        System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux"),
                        gameCapture(project.getProviders()
                                .environmentVariable(RecordClientGameTestTask.CAPTURE_SOURCE_ENV)
                                .getOrNull())))
                .map(String::strip);
    }

    static boolean gameCapture(String captureSource) {
        return RecordClientGameTestTask.capturesGame(
                captureSource == null || captureSource.isBlank()
                        ? RecordClientGameTestTask.DEFAULT_CAPTURE_SOURCE
                        : captureSource.strip());
    }

    private static Provider<ClientGpuCapture.HostDisplay> hostDisplay(Project project) {
        File hostFile = new File(project.getProviders()
                .environmentVariable(ClientGpuCapture.DISPLAY_FILE_ENV)
                .getOrElse(ClientGpuCapture.DISPLAY_FILE));
        return project.getProviders().provider(() -> ClientGpuCapture.readHostFile(hostFile));
    }

    private static Provider<String> expectedRenderer(Project project) {
        return hostDisplay(project).map(ClientGpuCapture.HostDisplay::expectedRenderer);
    }

    private static Provider<Boolean> gpuRendering(Project project) {
        return project.getProviders()
                .environmentVariable(ClientGpuCapture.DISPLAY_ENV)
                .map(value -> ClientGpuCapture.display(value) != null)
                .orElse(false);
    }

    private static void addRuntimeHelperDependencies(Project project, ClientGameTestRecorderExtension extension) {
        Object version = project.findProperty(RUNTIME_HELPER_VERSION_PROPERTY);
        if (version == null || version.toString().isBlank()) {
            throw new GradleException(
                    PLUGIN_ID + " requires project property 'minecraftmodconventions_version' "
                            + "when " + PRODUCTION_GAMETESTS_PLUGIN_ID + " is applied."
            );
        }
        extension.getRuntimeHelperVersion().set(version.toString().strip());
        String dependency = RUNTIME_HELPER_GROUP + ":" + RUNTIME_HELPER_NAME + ":" + version.toString().strip();
        project.getDependencies().add("gametestImplementation", dependency);
        project.getDependencies().add("productionRuntimeMods", dependency);
    }

    private static void configurePrepareTask(Project project, ClientGameTestRecorderExtension extension, PrepareClientGameTestRunTask task) {
        task.getRecordingAudioDevice().convention(recordingAudioDevice(project, extension));
        task.getProfile().convention(ClientGameTestOptions.profile(
                ClientGameTestOptions.recording(project.getProviders()), task.getRecordingAudioDevice()));
        task.getDisableSocialInteractionsToast().convention(extension.getDisableSocialInteractionsToast());
        task.getGpuRendering().convention(gpuRendering(project));
        task.getOptionsFile().convention(extension.getRunDir().file("options.txt"));
    }

    private static void configureRunClientGameTest(
            Project project,
            ClientGameTestRecorderExtension extension,
            TaskProvider<PrepareClientGameTestRunTask> prepareTask,
            Task task
    ) {
        task.dependsOn(prepareTask);
        LoomGradleExtensionAPI loom = project.getExtensions().getByType(LoomGradleExtensionAPI.class);
        if (drivesLoomClientGameTestRun(project)) {
            String runDirectory = clientGameTestRunDirectory(project, extension.getRunDir().get().getAsFile());
            loom.getRuns().named("clientGameTest").configure(run -> run.setRunDir(runDirectory));
        }
        AbstractRunTask loomRunTask = requireLoomRunTask(task);
        JavaExec javaExec = requireJavaExec(task);
        javaExec.jvmArgs(List.of(
                "-Dfabric.client.gametest.disableNetworkSynchronizer=true",
                "-D" + CLIENT_GAMETEST_ENABLED_PROPERTY + "=true",
                runtimeProperty("disableUnsecureChatToast", extension.getDisableUnsecureChatToast().get()),
                runtimeProperty("disableRecipeToasts", extension.getDisableRecipeToasts().get()),
                runtimeProperty("disableAdvancementToasts", extension.getDisableAdvancementToasts().get()),
                runtimeProperty("disableAdvancementChatMessages", extension.getDisableAdvancementChatMessages().get()),
                runtimeProperty("inputOverlay", extension.effectiveInputOverlay().get()),
                runtimeProperty("film", extension.effectiveFilm().get()),
                runtimeProperty("realPace", extension.getRealPace().getOrElse(false)),
                modId(project),
                advancements(project)
        ));

        String openAlDrivers = project.getProviders()
                .environmentVariable("ALSOFT_DRIVERS")
                .filter(value -> !value.isBlank())
                .getOrElse("null");
        javaExec.environment("ALSOFT_DRIVERS", openAlDrivers);
        ClientLaunchEnvironment.selectVideoDriver(javaExec);
        for (String name : List.of("ALSOFT_CONF", "ALSOFT_PULSE_DEFAULT", "PULSE_SINK", "PULSE_SERVER", "PULSE_PROP")) {
            String value = project.getProviders().environmentVariable(name).getOrNull();
            if (value != null && !value.isBlank()) {
                javaExec.environment(name, value);
            }
        }

        String managedXvfbValue = project.getProviders().environmentVariable(extension.getManagedXvfbEnv().get()).getOrNull();
        if (truthy(managedXvfbValue)) {
            loomRunTask.getUseXvfb().set(false);
        }
        if (project.getPluginManager().hasPlugin(PRODUCTION_GAMETESTS_PLUGIN_ID)) {
            ClientStartupDeadline.install(
                    task,
                    readyFile(project, task),
                    extension.getClientStartupTimeoutSeconds(),
                    javaExec::jvmArgs
            );
        }
    }

    private static void requireLoom(Project project) {
        if (project.getExtensions().findByType(LoomGradleExtensionAPI.class) == null) {
            throw new GradleException(
                    PLUGIN_ID + " requires a Fabric-compatible Loom plugin to be applied first."
            );
        }
    }

    static Provider<List<String>> forwardedGradleArguments(Project project, ClientGameTestRecorderExtension extension) {
        return project.getProviders().provider(() -> ChildBuildArguments.from(
                project, extension.getRecordingAudioDeviceProperty().get(), extension.getRuntimeHelperVersion().getOrNull()));
    }

    static String advancements(Project project) {
        var ids = new TreeSet<String>();
        for (Project module : project.getRootProject().getAllprojects()) {
            for (String directory : List.of("resources", "generated")) {
                var data = module.fileTree("src/main/" + directory + "/data");
                data.include("*/advancement/**/*.json").exclude("*/advancement/recipes/**");
                data.visit(file -> {
                    if (!file.isDirectory()) {
                        String path = file.getRelativePath().getPathString();
                        String id = path.substring(0, path.length() - ".json".length()).replaceFirst("/advancement/", ":");
                        Object json = new groovy.json.JsonSlurper().parse(file.getFile(), "UTF-8");
                        if (!(json instanceof Map<?, ?> advancement)) {
                            throw new GradleException("Expected an advancement object in " + file.getFile());
                        }
                        boolean announced = advancement.get("display") instanceof Map<?, ?> display
                                && !Boolean.FALSE.equals(display.get("announce_to_chat"));
                        ids.add(announced ? id : "!" + id);
                    }
                });
            }
        }
        return "-D" + RUNTIME_PROPERTY_PREFIX + "advancements=" + String.join(",", ids);
    }

    private static String modId(Project project) {
        Object modId = project.findProperty("mod_id");
        return "-D" + RUNTIME_PROPERTY_PREFIX + "modId=" + (modId == null ? "" : modId);
    }

    private static String runtimeProperty(String name, boolean value) {
        return "-D" + RUNTIME_PROPERTY_PREFIX + name + "=" + value;
    }

    private static JavaExec requireJavaExec(Task task) {
        if (task instanceof JavaExec javaExec) {
            return javaExec;
        }
        throw new GradleException("Task " + task.getPath() + " must be a JavaExec task.");
    }

    private static AbstractRunTask requireLoomRunTask(Task task) {
        if (task instanceof AbstractRunTask loomRunTask) {
            return loomRunTask;
        }
        throw new GradleException("Task " + task.getPath() + " must be a Fabric Loom run task to disable Loom-managed Xvfb.");
    }

    static boolean truthy(String value) {
        String normalized = value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
        return List.of("1", "true", "yes", "on").contains(normalized);
    }
}
