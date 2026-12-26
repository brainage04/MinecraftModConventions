package io.github.brainage04.minecraftmodconventions.gradle.production;

import net.fabricmc.loom.api.fabricapi.FabricApiExtension;
import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.file.Directory;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.compile.JavaCompile;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public final class ProductionGameTestsPlugin implements Plugin<Project> {
    public static final String PLUGIN_ID = "io.github.brainage04.production-gametests";
    public static final String VANILLA_SERVER_CLIENT_GAMETEST_TASK = "runVanillaServerClientGameTest";
    public static final String GAMETEST_SOURCE_SET = "gametest";
    public static final String RECORDING_SOURCE_SET = "recording";
    /**
     * Without a name the clock picks one, and with it another skin in each film (Main.java:99 and :206 in 26.3).
     * Loom gives its own client GameTest run this name (FabricApiTesting in 1.19.3).
     */
    public static final String PLAYER_NAME = "Player0";
    private static final String DEVELOPMENT_GAMETEST_TASK = "runGameTest";
    public static final String DEVELOPMENT_CLIENT_GAMETEST_TASK = "runClientGameTest";
    private static final String RUNTIME_LIBRARIES_CONFIGURATION = "productionGameTestRuntimeLibraries";
    private static final String GALLERY_TERRAIN_PROPERTY = "galleryTerrain";
    private static final String FIRST_COMPILER_ONLY = "-XX:TieredStopAtLevel=1";
    private static final String CLIENT_GAMETEST_ENABLED_PROPERTY = "minecraftmodconventions.clientGameTest";
    public static final String DEVELOPMENT_CLIENT_GAMETEST_RUN_PROPERTY =
            "minecraftmodconventions.developmentClientGameTestRun";
    public static final String GALLERY_TASK = "captureGallery";
    public static final String GALLERY_ENTRYPOINT_PROPERTY = "gallery_entrypoint";
    public static final String GALLERY_MIXINS_PROPERTY = "gallery_mixins";
    public static final String AGGREGATE_TASK_PROPERTY = "minecraftmodconventions.productionGameTestsAggregate";

    @Override
    public void apply(Project project) {
        requireFabricApi(project);
        ModSide modSide = ModSide.from(project);
        configureDevelopmentGameTests(project, modSide);
        ProductionGameTestExtension extension = project.getExtensions().create(
                "productionGameTests",
                ProductionGameTestExtension.class,
                project.getObjects(),
                project.getLayout()
        );
        extension.getIncludeClient().convention(modSide != ModSide.SERVER);
        extension.getIncludeServer().convention(modSide != ModSide.CLIENT);
        project.afterEvaluate(_ -> configureProductionGameTests(project, extension));
    }

    private static void configureDevelopmentGameTests(Project project, ModSide modSide) {
        FabricApiExtension fabricApi = project.getExtensions().getByType(FabricApiExtension.class);
        Object modId = project.findProperty("mod_id");
        if (modId == null || modId.toString().isBlank()) {
            throw new GradleException(PLUGIN_ID + " requires project property 'mod_id'.");
        }
        boolean developmentClientRun = !isDisabled(project, DEVELOPMENT_CLIENT_GAMETEST_RUN_PROPERTY);
        fabricApi.configureTests(settings -> {
            settings.getCreateSourceSet().set(true);
            settings.getModId().set(modId.toString().strip() + "-gametest");
            settings.getEnableGameTests().set(modSide != ModSide.CLIENT);
            settings.getEnableClientGameTests().set(modSide != ModSide.SERVER && developmentClientRun);
            settings.getEula().set(modSide != ModSide.SERVER && developmentClientRun);
        });
        WriteTestServerAgentTask.loadIntoDevelopmentRun(project, DEVELOPMENT_GAMETEST_TASK);
        WriteTestServerAgentTask.loadIntoDevelopmentRun(project, DEVELOPMENT_CLIENT_GAMETEST_TASK);
    }

    private static void configureProductionGameTests(Project project, ProductionGameTestExtension extension) {
        SourceSet gameTest = sourceSets(project).findByName(GAMETEST_SOURCE_SET);
        if (gameTest != null) {
            registerRecordingSourceSet(project, gameTest);
        }
        if (!extension.getIncludeClient().get() && !extension.getIncludeServer().get()
                && project.findProperty(GALLERY_ENTRYPOINT_PROPERTY) == null) {
            return;
        }

        addProductionFabricApiDependency(project, extension);
        Configuration runtimeLibraries = createProductionRuntimeLibraries(project, extension);
        registerGallery(project, runtimeLibraries);
        TaskProvider<Jar> gameTestJar = registerProductionGameTestJar(project);
        TaskProvider<PrepareProductionGameTestRunsTask> prepareRuns =
                registerPrepareProductionGameTestRuns(project, extension);
        List<TaskProvider<? extends Task>> productionTasks = new ArrayList<>();
        if (extension.getIncludeServer().get()) {
            productionTasks.add(registerServerProductionGameTest(
                    project,
                    extension,
                    gameTestJar,
                    prepareRuns,
                    runtimeLibraries
            ));
        }
        if (extension.getIncludeClient().get()) {
            TaskProvider<? extends Task> clientRun = registerClientProductionGameTest(
                    project,
                    extension,
                    gameTestJar,
                    prepareRuns,
                    runtimeLibraries
            );
            productionTasks.add(clientRun);
            registerVanillaServerClientGameTest(project, extension, gameTestJar, prepareRuns, runtimeLibraries, clientRun);
        }

        if (isDisabled(project, AGGREGATE_TASK_PROPERTY)) {
            return;
        }
        project.getTasks().register("runAllProductionGameTests", task -> {
            task.setGroup("verification");
            task.setDescription("Runs every configured production GameTest task.");
            productionTasks.forEach(task::dependsOn);
        });
    }

    private static TaskProvider<? extends Task> registerClientProductionGameTest(
            Project project,
            ProductionGameTestExtension productionExtension,
            TaskProvider<Jar> gameTestJar,
            TaskProvider<PrepareProductionGameTestRunsTask> prepareRuns,
            Configuration runtimeLibraries
    ) {
        TaskProvider<ClientGameTestProductionRunTask> run = project.getTasks().register(
                "runProductionClientGameTest",
                ClientGameTestProductionRunTask.class,
                task -> {
                    task.setGroup("verification");
                    task.setDescription("Runs Fabric client GameTests in Loom's production client environment.");
                    task.getJvmArgs().addAll(ClientGameTestOptions.recording(project.getProviders())
                            .map(recording -> recording ? List.of() : List.of(FIRST_COMPILER_ONLY)));
                    configureClientRun(task, productionExtension, gameTestJar, prepareRuns, runtimeLibraries);
                }
        );
        WriteTestServerAgentTask.loadIntoProductionRun(project, run, ClientGameTestProductionRunTask::getJvmArgs);
        return run;
    }

    private static void configureClientRun(
            ClientGameTestProductionRunTask task,
            ProductionGameTestExtension productionExtension,
            TaskProvider<Jar> gameTestJar,
            TaskProvider<PrepareProductionGameTestRunsTask> prepareRuns,
            Configuration runtimeLibraries
    ) {
        task.getRunDir().convention(productionExtension.getClientRunDir());
        task.dependsOn(gameTestJar);
        task.dependsOn(prepareRuns);
        task.getMods().from(gameTestJar.flatMap(Jar::getArchiveFile));
        task.getRuntimeLibraries().from(runtimeLibraries);
        task.includeRuntimeLibrariesInClasspath();
        task.getUseXVFB().convention(productionExtension.getClientUseXvfb());
        task.getSilenceAudio().convention(productionExtension.getClientSilenceAudio());
        task.getJvmArgs().add("-Dfabric.client.gametest");
        if (productionExtension.getDisableClientNetworkSynchronizer().get()) {
            task.getJvmArgs().add("-Dfabric.client.gametest.disableNetworkSynchronizer=true");
        }
        task.getJvmArgs().add(
                "-D" + CLIENT_GAMETEST_ENABLED_PROPERTY + "=true"
        );
        task.getJvmArgs().addAll(productionExtension.getClientJvmArgs());
        task.getProgramArgs().addAll("--username", PLAYER_NAME);
        task.getProgramArgs().addAll(productionExtension.getClientProgramArgs());
    }

    private static void registerVanillaServerClientGameTest(
            Project project,
            ProductionGameTestExtension productionExtension,
            TaskProvider<Jar> gameTestJar,
            TaskProvider<PrepareProductionGameTestRunsTask> prepareRuns,
            Configuration runtimeLibraries,
            TaskProvider<? extends Task> clientRun
    ) {
        TaskProvider<VanillaServerClientGameTestRunTask> run = project.getTasks().register(
                VANILLA_SERVER_CLIENT_GAMETEST_TASK,
                VanillaServerClientGameTestRunTask.class,
                task -> {
                    task.setGroup("verification");
                    task.setDescription("Runs the Fabric production client GameTests against a plain vanilla server.");
                    task.mustRunAfter(clientRun);
                    configureClientRun(task, productionExtension, gameTestJar, prepareRuns, runtimeLibraries);
                    task.getMinecraftVersion().convention(project.provider(() -> requiredProperty(project, "minecraft_version")));
                    task.getVersionManifestUrl().convention(VanillaServer.DEFAULT_VERSION_MANIFEST);
                    task.getServerMaxHeap().convention("1G");
                    task.getServerStartupTimeoutSeconds().convention(240);
                    task.getServerJarCache().convention(project.getLayout().dir(project.provider(() -> new File(
                            project.getGradle().getGradleUserHomeDir(), "caches/minecraftmodconventions/vanilla-server"))));
                    task.getServerDir().convention(project.getLayout().getBuildDirectory().dir("run/vanillaServer"));
                }
        );
        WriteTestServerAgentTask.loadIntoProductionRun(project, run, VanillaServerClientGameTestRunTask::getJvmArgs);
    }

    private static void registerGallery(Project project, Configuration runtimeLibraries) {
        Object entrypoint = project.findProperty(GALLERY_ENTRYPOINT_PROPERTY);
        if (entrypoint == null) {
            return;
        }
        Provider<Directory> build = project.getLayout().getBuildDirectory();
        TaskProvider<PrepareGalleryTask> prepare =
                project.getTasks().register("prepareGallery", PrepareGalleryTask.class, task -> {
                    task.getModId().set(requiredProperty(project, "mod_id"));
                    task.getEntrypoint().set(entrypoint.toString().strip());
                    task.getMixinConfigs().set(project.getProviders().gradleProperty(GALLERY_MIXINS_PROPERTY)
                            .map(configs -> configs.isBlank() ? List.<String>of() : List.of(configs.strip().split("\\s+")))
                            .orElse(List.of()));
                    task.getModJson().set(build.map(directory -> directory.file("gallery-mod/fabric.mod.json")));
                    task.getRunDir().set(build.map(directory -> directory.dir("run/gallery")));
                });
        TaskProvider<Jar> jar = project.getTasks().register("galleryJar", Jar.class, task -> {
            task.getArchiveClassifier().set("gallery");
            task.from(sourceSets(project).getByName(RECORDING_SOURCE_SET).getOutput());
            task.from(prepare.flatMap(PrepareGalleryTask::getModJson));
        });
        TaskProvider<GalleryCaptureTask> capture = project.getTasks().register(GALLERY_TASK, GalleryCaptureTask.class, task -> {
            task.setGroup("verification");
            task.setDescription("Takes the store pictures. Needs MinecraftModConventions/scripts/gallery.init.gradle.");
            task.dependsOn(prepare);
            task.doFirst("requireGalleryInit", _ -> {
                if (!project.getExtensions().getExtraProperties().has(GALLERY_TERRAIN_PROPERTY)) {
                    throw new GradleException(GALLERY_TASK
                            + " needs -I ../MinecraftModConventions/scripts/gallery.init.gradle");
                }
            });
            task.getRunDir().set(prepare.flatMap(PrepareGalleryTask::getRunDir));
            task.getMods().from(jar.flatMap(Jar::getArchiveFile));
            task.getRuntimeLibraries().from(runtimeLibraries);
            task.includeRuntimeLibrariesInClasspath();
            task.getUseXVFB().set(false);
            task.getProgramArgs().addAll("--width", "1920", "--height", "1080");
            task.getJvmArgs().addAll(
                    "-Dfabric.client.gametest",
                    "-Dfabric.client.gametest.disableNetworkSynchronizer=true",
                    "-D" + CLIENT_GAMETEST_ENABLED_PROPERTY + "=true",
                    "-Dminecraftmodconventions.clientGameTestRecorder.inputOverlay=false",
                    "-Dgallery.outputDir=" + build.get().dir("gallery").getAsFile().getAbsolutePath());
        });
        RequireFilmVersionTask.requireFor(project, capture);
    }

    private static String requiredProperty(Project project, String name) {
        Object value = project.findProperty(name);
        if (value == null || value.toString().isBlank()) {
            throw new GradleException(PLUGIN_ID + " requires project property '" + name + "'.");
        }
        return value.toString().strip();
    }

    private static TaskProvider<? extends Task> registerServerProductionGameTest(
            Project project,
            ProductionGameTestExtension extension,
            TaskProvider<Jar> gameTestJar,
            TaskProvider<PrepareProductionGameTestRunsTask> prepareRuns,
            Configuration runtimeLibraries
    ) {
        TaskProvider<ServerGameTestProductionRunTask> run = project.getTasks().register(
                "runProductionServerGameTest",
                ServerGameTestProductionRunTask.class,
                task -> {
                    task.setGroup("verification");
                    task.setDescription("Runs Fabric server GameTests in Loom's production server environment.");
                    task.getRunDir().convention(extension.getServerRunDir());
                    // Registered after construction so doFirst runs before Loom's inherited @TaskAction.
                    task.doFirst("resetGameTestWorld", _ -> task.resetWorld());
                    task.dependsOn(gameTestJar);
                    task.dependsOn(prepareRuns);
                    task.getMods().from(gameTestJar.flatMap(Jar::getArchiveFile));
                    task.getRuntimeLibraries().from(runtimeLibraries);
                    task.includeRuntimeLibrariesInClasspath();
                    task.getJvmArgs().add("-Dfabric-api.gametest");
                    task.getJvmArgs().addAll(extension.getServerJvmArgs());
                    task.getProgramArgs().addAll(extension.getServerProgramArgs());
                    if (extension.getServerInstallerVersion().isPresent()) {
                        task.getInstallerVersion().set(extension.getServerInstallerVersion().get());
                    }
                }
        );
        WriteTestServerAgentTask.loadIntoProductionRun(project, run, ServerGameTestProductionRunTask::getJvmArgs);
        return run;
    }

    private static TaskProvider<Jar> registerProductionGameTestJar(Project project) {
        SourceSet gameTestSourceSet = sourceSets(project).findByName(GAMETEST_SOURCE_SET);
        if (gameTestSourceSet == null) {
            throw new GradleException(
                    "productionGameTests requires the 'gametest' source set. "
                            + "Configure Fabric API GameTests before the project is evaluated."
            );
        }
        return project.getTasks().register("productionGameTestJar", Jar.class, task -> {
            task.setGroup("build");
            task.setDescription("Packages the consumer GameTest source set for production runs.");
            task.getArchiveClassifier().set("production-gametest");
            task.from(gameTestSourceSet.getOutput());
            SourceSet recording = sourceSets(project).findByName(RECORDING_SOURCE_SET);
            if (recording != null) {
                task.from(recording.getOutput());
            }
        });
    }

    private static void registerRecordingSourceSet(Project project, SourceSet gameTest) {
        if (sourceSets(project).findByName(RECORDING_SOURCE_SET) != null) {
            return;
        }
        SourceSet recording = sourceSets(project).create(RECORDING_SOURCE_SET);
        recording.getJava().setSrcDirs(List.of("src/" + RECORDING_SOURCE_SET + "/java"));
        recording.getResources().setSrcDirs(List.of("src/" + RECORDING_SOURCE_SET + "/resources"));
        recording.setCompileClasspath(project.files(
                project.getConfigurations().getByName(gameTest.getCompileClasspathConfigurationName()),
                gameTest.getCompileClasspath()));
        recording.setRuntimeClasspath(project.files(
                project.getConfigurations().getByName(gameTest.getRuntimeClasspathConfigurationName())));
        project.getConfigurations()
                .getByName(recording.getAnnotationProcessorConfigurationName())
                .extendsFrom(project.getConfigurations().getByName(gameTest.getAnnotationProcessorConfigurationName()));
        project.getTasks().named(gameTest.getCompileJavaTaskName(), JavaCompile.class).configure(task -> {
            task.setClasspath(project.files(task.getClasspath(), recording.getJava().getClassesDirectory()));
            task.dependsOn(recording.getClassesTaskName());
        });
        project.getDependencies()
                .add(gameTest.getRuntimeOnlyConfigurationName(), project.files(recording.getOutput()));
        project.getTasks().named("check").configure(task -> task.dependsOn(recording.getClassesTaskName()));
    }

    private static SourceSetContainer sourceSets(Project project) {
        return project.getExtensions().getByType(JavaPluginExtension.class).getSourceSets();
    }

    private static TaskProvider<PrepareProductionGameTestRunsTask> registerPrepareProductionGameTestRuns(
            Project project,
            ProductionGameTestExtension extension
    ) {
        return project.getTasks().register(
                "prepareProductionGameTestRuns",
                PrepareProductionGameTestRunsTask.class,
                task -> {
                    task.setGroup("verification");
                    task.setDescription("Writes the production client's options and accepts embedded server EULAs.");
                    task.getClientEulaFile().convention(extension.getClientRunDir().file("eula.txt"));
                    task.getClientOptionsFile().convention(extension.getClientRunDir().file("options.txt"));
                    task.getClientSoundDevice().convention(project.getProviders()
                            .environmentVariable(ClientGameTestOptions.RECORDER_AUDIO_DEVICE_ENV)
                            .orElse(""));
                    task.getClientOptionsProfile().convention(ClientGameTestOptions.profile(
                            ClientGameTestOptions.recording(project.getProviders()), task.getClientSoundDevice()));
                    task.getDisableSocialInteractionsToast().convention(true);
                    task.getClientRecorderScreen().convention(ClientGameTestOptions.recorderScreen(project.getProviders()));
                    task.getGpuRendering().convention(false);
                    task.getCaptureFrameRate().convention(ClientGameTestOptions.captureFrameRate(project.getProviders()));
                    task.getServerEulaFile().convention(extension.getServerRunDir().file("eula.txt"));
                }
        );
    }

    private static Configuration createProductionRuntimeLibraries(
            Project project,
            ProductionGameTestExtension extension
    ) {
        Configuration runtimeLibraries = project.getConfigurations().maybeCreate(RUNTIME_LIBRARIES_CONFIGURATION);
        runtimeLibraries.setDescription("Non-mod libraries required by production GameTest runs.");
        runtimeLibraries.setCanBeConsumed(false);
        runtimeLibraries.setCanBeResolved(true);
        extension.getRuntimeLibraryDependencies().get().stream()
                .filter(dependency -> dependency != null && !dependency.isBlank())
                .map(String::strip)
                .forEach(dependency -> project.getDependencies().add(runtimeLibraries.getName(), dependency));
        return runtimeLibraries;
    }

    private static void addProductionFabricApiDependency(Project project, ProductionGameTestExtension extension) {
        if (project.getConfigurations().findByName("productionRuntimeMods") == null) {
            throw new GradleException(
                    "productionGameTests requires a Fabric-compatible Loom plugin's productionRuntimeMods configuration."
            );
        }
        if (extension.getIncludeFabricApiDependency().get()) {
            String propertyName = extension.getFabricApiVersionProperty().get();
            Object version = project.findProperty(propertyName);
            if (version == null || version.toString().isBlank()) {
                throw new GradleException("productionGameTests requires project property '" + propertyName
                        + "' or includeFabricApiDependency=false.");
            }
            project.getDependencies().add("productionRuntimeMods", "net.fabricmc.fabric-api:fabric-api:" + version);
        }
        extension.getRuntimeModDependencies().get().stream()
                .filter(dependency -> dependency != null && !dependency.isBlank())
                .map(String::strip)
                .forEach(dependency -> project.getDependencies().add("productionRuntimeMods", dependency));
    }

    private static boolean isDisabled(Project project, String property) {
        return "false".equalsIgnoreCase(String.valueOf(project.findProperty(property)).strip());
    }

    private static void requireFabricApi(Project project) {
        if (project.getExtensions().findByType(FabricApiExtension.class) == null) {
            throw new GradleException(
                    PLUGIN_ID + " requires a Fabric-compatible Loom plugin with Fabric API support to be applied first."
            );
        }
    }

    private enum ModSide {
        CLIENT,
        SERVER,
        BOTH;

        private static ModSide from(Project project) {
            Object configured = project.findProperty("mod_side");
            if (configured == null || configured.toString().isBlank()) {
                return BOTH;
            }
            return switch (configured.toString().strip().toLowerCase()) {
                case "client" -> CLIENT;
                case "server" -> SERVER;
                case "both" -> BOTH;
                default -> throw new GradleException(
                        PLUGIN_ID + " requires 'mod_side' to be client, server, or both."
                );
            };
        }
    }
}
