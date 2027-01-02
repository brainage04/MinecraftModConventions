package io.github.brainage04.minecraftmodconventions.gradle.multiloader;

import io.github.brainage04.minecraftmodconventions.gradle.integration.IntegrationGameTestSuite;
import io.github.brainage04.minecraftmodconventions.gradle.integration.IntegrationGameTestsPlugin;
import io.github.brainage04.minecraftmodconventions.gradle.modpublishing.ModPublishingExtension;
import io.github.brainage04.minecraftmodconventions.gradle.production.ClientGameTestProductionRunTask;
import io.github.brainage04.minecraftmodconventions.gradle.production.ClientLaunchEnvironment;
import io.github.brainage04.minecraftmodconventions.gradle.production.ProductionGameTestExtension;
import io.github.brainage04.minecraftmodconventions.gradle.production.ProductionGameTestsPlugin;
import io.github.brainage04.minecraftmodconventions.gradle.production.WriteTestServerAgentTask;
import io.github.brainage04.minecraftmodconventions.gradle.quality.CentralRepositories;
import io.github.brainage04.minecraftmodconventions.gradle.quality.CodeConventionsCheck;
import io.github.brainage04.minecraftmodconventions.gradle.quality.DeprecatedGameTestApiCheck;
import io.github.brainage04.minecraftmodconventions.gradle.quality.FilmSettingsCheck;
import io.github.brainage04.minecraftmodconventions.gradle.quality.SideImportsCheck;
import io.github.brainage04.minecraftmodconventions.gradle.quality.VanillaIdentityCheck;
import io.github.brainage04.minecraftmodconventions.gradle.quality.VanillaTagIdentitiesCheck;
import io.github.brainage04.minecraftmodconventions.gradle.quality.WorldHeightCheck;
import io.github.brainage04.minecraftmodconventions.gradle.recorder.ClientGameTestRecorderExtension;
import io.github.brainage04.minecraftmodconventions.gradle.recorder.PrepareClientGameTestRunTask;
import io.github.brainage04.minecraftmodconventions.gradle.recorder.RecordClientGameTestTask;
import io.github.brainage04.minecraftmodconventions.gradle.workspace.WorkspaceDependenciesExtension;
import info.solidsoft.gradle.pitest.PitestPluginExtension;
import info.solidsoft.gradle.pitest.PitestTask;
import net.fabricmc.loom.api.LoomGradleExtensionAPI;
import net.fabricmc.loom.task.AbstractRunTask;
import org.gradle.api.NamedDomainObjectContainer;
import org.gradle.api.file.DuplicatesStrategy;
import org.gradle.api.GradleException;
import org.gradle.api.JavaVersion;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.ProjectDependency;
import org.gradle.api.artifacts.dsl.DependencyHandler;
import org.gradle.api.artifacts.dsl.RepositoryHandler;
import org.gradle.api.file.FileCollection;
import org.gradle.api.plugins.BasePluginExtension;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.Sync;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.testing.Test;
import org.gradle.jvm.toolchain.JavaLanguageVersion;
import org.gradle.jvm.toolchain.JavaLauncher;
import org.gradle.jvm.toolchain.JavaToolchainService;
import org.gradle.language.jvm.tasks.ProcessResources;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class MultiLoaderModConventionsPlugin implements Plugin<Project> {
    public static final String PLUGIN_ID = "io.github.brainage04.multiloader-mod-conventions";

    private static final Pattern RESOURCE_PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");
    private static final String ARCHITECTURY_LOOM = "dev.architectury.loom";
    private static final String ARCHITECTURY_LOOM_NO_REMAP = "dev.architectury.loom-no-remap";
    private static final String RECORDER_PLUGIN = "io.github.brainage04.client-gametest-recorder";
    private static final String PRODUCTION_GAMETESTS_PLUGIN = "io.github.brainage04.production-gametests";
    private static final String WORKSPACE_DEPENDENCIES_PLUGIN = "io.github.brainage04.workspace-dependencies";
    private static final String MOD_PUBLISHING_PLUGIN = "io.github.brainage04.mod-publishing";
    private static final String JAVA_QUALITY_PLUGIN = "io.github.brainage04.java-quality-conventions";
    private static final String PITEST_PLUGIN = "info.solidsoft.pitest";
    private static final String PITEST_VERSION = "1.30.2";
    private static final String PITEST_JUNIT5_PLUGIN_VERSION = "1.2.3";
    private static final int PITEST_TIMEOUT_MILLIS = 5000;
    private static final String DEVAUTH_GROUP = "me.djtheredstoner";
    private static final String DEVAUTH_VERSION = "1.2.2";
    private static final String DEVAUTH_REPOSITORY =
            "https://pkgs.dev.azure.com/djtheredstoner/DevAuth/_packaging/public/maven/v1";
    private static final String DEVELOPMENT_GAMETEST_TASK = "runGameTest";
    private static final String NEOFORGE_CLIENT_GAMETEST_TASK = "runClientGameTest";
    private static final String NEOFORGE_CLIENT_GAMETEST_PROPERTY = "minecraftmodconventions.neoForgeClientGameTest";
    private static final String NEOFORGE_CLIENT_GAMETEST_PASS = "NEOFORGE_CLIENT_GAMETEST_PASS";
    private static final String PRODUCTION_CLIENT_GAMETEST_TASK = "runProductionClientGameTest";
    private static final String PRODUCTION_SERVER_GAMETEST_TASK = "runProductionServerGameTest";
    private static final String PRODUCTION_GAMETEST_JAR_TASK = "productionGameTestJar";

    private enum Loader {
        FABRIC,
        NEOFORGE,
        FORGE
    }

    @Override
    public void apply(Project root) {
        if (root != root.getRootProject()) {
            throw new GradleException(PLUGIN_ID + " must be applied to the root project.");
        }

        Project common = requiredSubproject(root, "common");
        Project fabric = requiredSubproject(root, "fabric");
        Project neoForge = root.findProject(":neoforge");
        Project forge = root.findProject(":forge");
        MultiLoaderModConventionsExtension extension = root.getExtensions().create(
                "multiLoaderModConventions",
                MultiLoaderModConventionsExtension.class,
                root.getObjects()
        );
        extension.getDevAuth().convention(hasClientSide(root));

        root.getPluginManager().apply("base");
        configureIdentity(root, common, fabric);
        if (neoForge != null) {
            configureIdentity(root, neoForge);
        }
        if (forge != null) {
            configureIdentity(root, forge);
        }
        root.getPluginManager().apply(JAVA_QUALITY_PLUGIN);
        configureCommon(root, common);
        configureFabric(root, common, fabric, extension);
        VanillaIdentityCheck.register(common);
        VanillaIdentityCheck.register(fabric);
        VanillaTagIdentitiesCheck.register(common,
                common.getExtensions().getByType(LoomGradleExtensionAPI.class).getNamedMinecraftJars());
        VanillaTagIdentitiesCheck.register(fabric,
                fabric.getExtensions().getByType(LoomGradleExtensionAPI.class).getNamedMinecraftJars());
        WorldHeightCheck.register(common);
        WorldHeightCheck.register(fabric);
        CodeConventionsCheck.register(common);
        CodeConventionsCheck.register(fabric);
        DeprecatedGameTestApiCheck.register(common);
        DeprecatedGameTestApiCheck.register(fabric);
        boolean clientOnlyMod = property(root, "mod_side", "both").equalsIgnoreCase("client");
        SideImportsCheck.register(common, clientOnlyMod);
        SideImportsCheck.register(fabric, clientOnlyMod);
        FilmSettingsCheck.register(common);
        FilmSettingsCheck.register(fabric);
        if (neoForge != null) {
            configureNeoForge(root, common, fabric, neoForge, extension);
            VanillaIdentityCheck.register(neoForge);
            VanillaTagIdentitiesCheck.register(neoForge,
                neoForge.getExtensions().getByType(LoomGradleExtensionAPI.class).getNamedMinecraftJars());
            WorldHeightCheck.register(neoForge);
            CodeConventionsCheck.register(neoForge);
            DeprecatedGameTestApiCheck.register(neoForge);
            SideImportsCheck.register(neoForge, clientOnlyMod);
            FilmSettingsCheck.register(neoForge);
        }
        if (forge != null) {
            configureForge(root, common, fabric, forge, extension);
            VanillaIdentityCheck.register(forge);
            VanillaTagIdentitiesCheck.register(forge,
                forge.getExtensions().getByType(LoomGradleExtensionAPI.class).getNamedMinecraftJars());
            WorldHeightCheck.register(forge);
            CodeConventionsCheck.register(forge);
            DeprecatedGameTestApiCheck.register(forge);
            SideImportsCheck.register(forge, clientOnlyMod);
            FilmSettingsCheck.register(forge);
        }
        configureRootTasks(root, fabric, neoForge, forge, extension);
    }

    private static void configureIdentity(Project root, Project... subprojects) {
        String group = requiredProperty(root, "maven_group");
        String version = requiredProperty(root, "mod_version");
        root.setGroup(group);
        root.setVersion(version);
        for (Project project : subprojects) {
            project.setGroup(group);
            project.setVersion(version);
            configureRepositories(project);
            configureJava(project, requiredIntegerProperty(root, "java_version"));
        }
    }

    private static void configureRepositories(Project project) {
        RepositoryHandler repositories = project.getRepositories();
        CentralRepositories.leaveLoadersOut(repositories);
        repositories.mavenCentral();
        repositories.maven(repository -> {
            repository.setName("FabricMC");
            repository.setUrl("https://maven.fabricmc.net/");
            repository.content(content -> content.includeGroupAndSubgroups("net.fabricmc"));
        });
        repositories.maven(repository -> {
            repository.setName("NeoForged");
            repository.setUrl("https://maven.neoforged.net/releases/");
            repository.content(content -> content.includeGroupAndSubgroups("net.neoforged"));
        });
        repositories.maven(repository -> {
            repository.setName("MinecraftForge");
            // Loom adds the aggregate Forge proxy separately. Prefer the origin for Forge releases.
            repository.setUrl("https://maven.minecraftforge.net/releases/");
            repository.artifactUrls("https://maven.minecraftforge.net/");
            repository.metadataSources(sources -> {
                sources.mavenPom();
                // MCP requests standalone tool classifiers even when the proxy has no POM.
                sources.artifact();
            });
            repository.content(content -> {
                content.includeGroupAndSubgroups("net.minecraftforge");
                content.includeGroupAndSubgroups("de.oceanlabs.mcp");
                content.includeGroupAndSubgroups("cpw.mods");
            });
        });
        repositories.maven(repository -> {
            repository.setName("Architectury");
            repository.setUrl("https://maven.architectury.dev/");
            repository.content(content -> content.includeGroupAndSubgroups("dev.architectury"));
        });
    }

    private static void configureJava(Project project, int release) {
        project.getPluginManager().apply("java");
        JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
        java.getToolchain().getLanguageVersion().set(JavaLanguageVersion.of(release));
        java.setSourceCompatibility(JavaVersion.toVersion(release));
        java.setTargetCompatibility(JavaVersion.toVersion(release));
        java.withSourcesJar();
        project.getTasks().withType(JavaCompile.class).configureEach(task -> {
            task.getOptions().setEncoding("UTF-8");
            task.getOptions().getRelease().set(release);
        });
    }

    private static void configureCommon(Project root, Project common) {
        common.getPluginManager().apply(ARCHITECTURY_LOOM_NO_REMAP);
        common.getPluginManager().apply(ARCHITECTURY_LOOM);
        common.getPluginManager().apply(WORKSPACE_DEPENDENCIES_PLUGIN);
        common.getExtensions().getByType(BasePluginExtension.class).getArchivesName()
                .set(requiredProperty(root, "archives_base_name") + "-common");
        common.getDependencies().add("minecraft", minecraftDependency(root));
        common.getDependencies().add(
                "compileOnly",
                "net.fabricmc:fabric-loader:" + requiredProperty(root, "loader_version")
        );
        LoomGradleExtensionAPI loom = common.getExtensions().getByType(LoomGradleExtensionAPI.class);
        configureAccessWidener(root, loom);
        loom.getRuns().clear();

        SourceSet commonMain = sourceSets(common).getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        File generatedResources = common.file("src/main/generated");
        if (generatedResources.isDirectory()) {
            commonMain.getResources().srcDir(generatedResources);
        }
        commonMain.getResources().exclude(".cache/**");
        configureJUnit(common);
    }

    private static void configureJUnit(Project project) {
        String version = property(project, "junit_version", "");
        if (version.isEmpty()) {
            return;
        }
        DependencyHandler dependencies = project.getDependencies();
        dependencies.add("testImplementation", dependencies.platform("org.junit:junit-bom:" + version));
        dependencies.add("testImplementation", "org.junit.jupiter:junit-jupiter");
        dependencies.add("testRuntimeOnly", "org.junit.platform:junit-platform-launcher");
        project.getTasks().withType(Test.class).configureEach(Test::useJUnitPlatform);
    }

    private static void configureMutationTests(Project common, Project fabric) {
        fabric.getPluginManager().withPlugin(PITEST_PLUGIN, _ -> {
            PitestPluginExtension pitest = fabric.getExtensions().getByType(PitestPluginExtension.class);
            pitest.getPitestVersion().set(PITEST_VERSION);
            pitest.getJunit5PluginVersion().set(PITEST_JUNIT5_PLUGIN_VERSION);
            pitest.getMainSourceSets().set(List.of(
                    sourceSets(fabric).getByName(SourceSet.MAIN_SOURCE_SET_NAME),
                    sourceSets(common).getByName(SourceSet.MAIN_SOURCE_SET_NAME)));
            pitest.getThreads().set(1);
            pitest.getTimeoutConstInMillis().set(PITEST_TIMEOUT_MILLIS);
            pitest.getOutputFormats().set(List.of("HTML", "XML"));
            pitest.getTimestampedReports().set(false);
            fabric.getTasks().withType(PitestTask.class).configureEach(task -> {
                task.dependsOn(common.getTasks().named("classes"));
                // With fabric-loader-junit on the classpath the tests run, but PIT records no coverage:
                // 0 of 90 lines in SimpleTwitchChat 7d3798b.
                FileCollection classpath = fabric.files(List.copyOf(task.getAdditionalClasspath().getFrom()));
                task.getAdditionalClasspath().setFrom(
                        classpath.filter(file -> !file.getName().startsWith("fabric-loader-junit")));
            });
        });
    }

    private static void configureFabric(
            Project root,
            Project common,
            Project fabric,
            MultiLoaderModConventionsExtension fleetExtension
    ) {
        fabric.getPluginManager().apply(ARCHITECTURY_LOOM_NO_REMAP);
        fabric.getPluginManager().apply(ARCHITECTURY_LOOM);
        LoomGradleExtensionAPI loom = fabric.getExtensions().getByType(LoomGradleExtensionAPI.class);
        if (property(root, "mod_side", "both").equalsIgnoreCase("both")) {
            loom.splitEnvironmentSourceSets();
        }
        fabric.getPluginManager().apply(RECORDER_PLUGIN);
        fabric.getExtensions().getExtraProperties()
                .set(ProductionGameTestsPlugin.DEVELOPMENT_CLIENT_GAMETEST_RUN_PROPERTY, false);
        fabric.getExtensions().getExtraProperties()
                .set(ProductionGameTestsPlugin.AGGREGATE_TASK_PROPERTY, false);
        fabric.getPluginManager().apply(PRODUCTION_GAMETESTS_PLUGIN);
        configureIntegrationGameTests(common, fabric, fleetExtension, Loader.FABRIC);
        fabric.getPluginManager().apply(WORKSPACE_DEPENDENCIES_PLUGIN);
        fabric.getPluginManager().apply(MOD_PUBLISHING_PLUGIN);
        fabric.getExtensions().getByType(BasePluginExtension.class).getArchivesName()
                .set(requiredProperty(root, "archives_base_name"));

        SourceSet commonMain = sourceSets(common).getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        SourceSet fabricMain = sourceSets(fabric).getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        loom.getMods().maybeCreate("main").sourceSet(fabricMain);
        loom.getMods().getByName("main").sourceSet(commonMain);
        SourceSet fabricClient = sourceSets(fabric).findByName("client");
        if (fabricClient != null) {
            loom.getMods().getByName("main").sourceSet(fabricClient);
        }
        configureDefaultRunDirectories(loom);
        selectVideoDriverForRuns(fabric);
        fabric.getTasks().matching(task -> task.getName().equals(DEVELOPMENT_GAMETEST_TASK))
                .configureEach(task -> task.doFirst("resetGameTestWorld", _ ->
                        fabric.delete(fabric.file(loom.getRuns().getByName("gameTest").getRunDir())
                                .toPath().resolve("world"))));
        configureAccessWidener(root, loom);
        SourceSet fabricGameTest = sourceSets(fabric).findByName("gametest");
        if (fabricGameTest != null) {
            addSharedGameTests(root, fabric, common, fabricGameTest, Loader.FABRIC);
        }

        Configuration commonConfiguration = resolvableConfiguration(fabric, "common");
        extendIfPresent(fabric, "compileClasspath", commonConfiguration);
        extendIfPresent(fabric, "runtimeClasspath", commonConfiguration);
        extendIfPresent(fabric, "developmentFabric", commonConfiguration);

        ProjectDependency commonDependency = projectDependency(fabric, common);
        fabric.getDependencies().add("common", commonDependency);
        fabric.getDependencies().add("testImplementation", projectDependency(fabric, common));
        fabric.getDependencies().add("minecraft", minecraftDependency(root));
        fabric.getDependencies().add("implementation", "net.fabricmc:fabric-loader:" + requiredProperty(root, "loader_version"));
        fabric.getDependencies().add(
                "implementation",
                "net.fabricmc.fabric-api:fabric-api:" + requiredProperty(root, "fabric_api_version")
        );
        fabric.getDependencies().add(
                "testImplementation",
                "net.fabricmc:fabric-loader-junit:" + requiredProperty(root, "loader_version")
        );

        configureMergedOutputs(common, fabric);
        configureDevAuth(root, fabric, "DevAuth-fabric", fleetExtension);
        configureJUnit(fabric);
        configureFabricTests(root, fabric);
        configureMutationTests(common, fabric);
        configureFabricGameTests(root, fabric, fleetExtension);
        configureWorkspaceDependency(root, fabric);
        configureFabricPublishing(root, fabric, fleetExtension);
        configureResourceExpansion(root, fabric, "src/main/resources/fabric.mod.json", "fabric.mod.json");
    }

    private static void addSharedGameTests(
            Project root,
            Project loader,
            Project common,
            SourceSet gameTest,
            Loader loaderType
    ) {
        File sharedJava = common.file("src/gametest/java");
        if (sharedJava.isDirectory()) {
            gameTest.getJava().srcDir(sharedJava);
        }
        File sharedResources = common.file("src/gametest/resources");
        if (sharedResources.isDirectory()) {
            gameTest.getResources().srcDir(sharedResources);
        }
        TaskProvider<GenerateSharedGameTestResourcesTask> sharedStructures = loader.getTasks().register(
                "generateSharedGameTestResources",
                GenerateSharedGameTestResourcesTask.class,
                task -> task.getOutputDirectory().convention(
                        loader.getLayout().getBuildDirectory().dir("generated/minecraftmodconventions/gametest-resources")
                )
        );
        gameTest.getResources().srcDir(sharedStructures.flatMap(GenerateSharedGameTestResourcesTask::getOutputDirectory));
        TaskProvider<GenerateSharedGameTestsTask> wiring = loader.getTasks().register(
                "generateSharedGameTests",
                GenerateSharedGameTestsTask.class,
                task -> {
                    for (Project module : List.of(common, loader)) {
                        task.getSources().from(module.fileTree("src/gametest/java", tree -> tree.include("**/*.java")));
                    }
                    task.getModId().set(requiredProperty(root, "mod_id"));
                    task.getModPackage().set(requiredProperty(root, "maven_group"));
                    task.getNeoForge().set(loaderType == Loader.NEOFORGE);
                    task.getForge().set(loaderType == Loader.FORGE);
                    task.getJavaDirectory().convention(loader.getLayout().getBuildDirectory()
                            .dir("generated/minecraftmodconventions/shared-gametests/java"));
                    task.getResourcesDirectory().convention(loader.getLayout().getBuildDirectory()
                            .dir("generated/minecraftmodconventions/shared-gametests/resources"));
                }
        );
        gameTest.getJava().srcDir(wiring.flatMap(GenerateSharedGameTestsTask::getJavaDirectory));
        gameTest.getResources().srcDir(wiring.flatMap(GenerateSharedGameTestsTask::getResourcesDirectory));
    }

    private static void configureIntegrationGameTests(
            Project common,
            Project loader,
            MultiLoaderModConventionsExtension fleetExtension,
            Loader loaderType
    ) {
        loader.getPluginManager().apply(IntegrationGameTestsPlugin.PLUGIN_ID);
        NamedDomainObjectContainer<IntegrationGameTestSuite> suites = integrationGameTestSuites(loader);
        fleetExtension.getIntegrationGameTests().all(shared -> suites.create(shared.getName(), suite -> {
            suite.getFilter().set(shared.getFilter());
            suite.getMods().set(switch (loaderType) {
                case NEOFORGE -> shared.getNeoForgeMods();
                case FORGE -> shared.getForgeMods();
                case FABRIC -> shared.getFabricMods();
            });
            suite.getGitMods().set(shared.getGitMods());
            suite.getSourceRoots().from(common.file("src/" + shared.getName()));
        }));
    }

    @SuppressWarnings("unchecked")
    private static NamedDomainObjectContainer<IntegrationGameTestSuite> integrationGameTestSuites(Project loader) {
        return (NamedDomainObjectContainer<IntegrationGameTestSuite>) loader.getExtensions()
                .getByName(IntegrationGameTestsPlugin.EXTENSION_NAME);
    }

    private static void configureDevAuth(
            Project root,
            Project loader,
            String artifact,
            MultiLoaderModConventionsExtension fleetExtension
    ) {
        if (!hasClientSide(root)) {
            return;
        }
        loader.getRepositories().exclusiveContent(exclusive -> exclusive
                .forRepository(() -> loader.getRepositories().maven(repository -> {
                    repository.setName("DevAuth");
                    repository.setUrl(DEVAUTH_REPOSITORY);
                }))
                .filter(filter -> filter.includeGroup(DEVAUTH_GROUP)));
        String coordinate = DEVAUTH_GROUP + ":" + artifact + ":" + property(root, "devauth_version", DEVAUTH_VERSION);
        loader.getConfigurations().named("localRuntime").configure(configuration ->
                configuration.getDependencies().addAllLater(fleetExtension.getDevAuth().map(enabled -> enabled
                        ? List.of(loader.getDependencies().create(coordinate))
                        : List.of())));
    }

    private static boolean hasClientSide(Project root) {
        return !property(root, "mod_side", "both").equalsIgnoreCase("server");
    }

    private static void configureAccessWidener(Project root, LoomGradleExtensionAPI loom) {
        String modId = requiredProperty(root, "mod_id");
        File accessWidener = root.file("common/src/main/resources/" + modId + ".accesswidener");
        if (!accessWidener.isFile()) {
            accessWidener = root.file("fabric/src/main/resources/" + modId + ".accesswidener");
        }
        if (accessWidener.isFile()) {
            loom.getAccessWidenerPath().fileValue(accessWidener);
        }
    }

    private static void configureDefaultRunDirectories(LoomGradleExtensionAPI loom) {
        loom.getRuns().matching(run -> run.getName().equals("client"))
                .configureEach(run -> run.setRunDir("run/client"));
        loom.getRuns().matching(run -> run.getName().equals("server"))
                .configureEach(run -> run.setRunDir("run/server"));
    }

    private static void selectVideoDriverForRuns(Project loader) {
        loader.getTasks().withType(AbstractRunTask.class)
                .matching(task -> task.getName().contains("GameTest"))
                .configureEach(task -> task.doFirst(
                        "selectVideoDriver",
                        running -> ClientLaunchEnvironment.selectVideoDriver((AbstractRunTask) running)));
    }

    private static void configureFabricTests(Project root, Project fabric) {
        String side = property(root, "mod_side", "both");
        fabric.getTasks().withType(Test.class).configureEach(task -> {
            task.useJUnitPlatform();
            task.systemProperty("fabric.side", side.equalsIgnoreCase("client") ? "client" : "server");
        });
    }

    private static void configureFabricGameTests(
            Project root,
            Project fabric,
            MultiLoaderModConventionsExtension fleetExtension
    ) {
        ClientGameTestRecorderExtension recorder = fabric.getExtensions()
                .getByType(ClientGameTestRecorderExtension.class);
        ProductionGameTestExtension production = fabric.getExtensions()
                .getByType(ProductionGameTestExtension.class);
        production.getIncludeClient().convention(fleetExtension.getFabricClientGameTests());
        production.getIncludeServer().convention(
                property(root, "mod_side", "both").equalsIgnoreCase("client")
                        ? fabric.getProviders().provider(() -> false)
                        : fleetExtension.getFabricServerGameTests()
        );
        production.getClientRunDir().set(recorder.getRunDir());
        fabric.getTasks().named("recordClientGameTest", RecordClientGameTestTask.class).configure(task -> {
            task.getRunTaskName().set("runProductionClientGameTest");
            task.onlyIf("Fabric client GameTests are enabled", spec -> fleetExtension.getFabricClientGameTests().get());
        });
        fabric.afterEvaluate(_ -> {
            if (!fabric.getTasks().getNames().contains(PRODUCTION_CLIENT_GAMETEST_TASK)) {
                fabric.getTasks().register(PRODUCTION_CLIENT_GAMETEST_TASK, task -> {
                    task.setGroup("verification");
                    task.setDescription("Does nothing: Fabric client GameTests are off.");
                });
                fabric.getTasks().named("recordClientGameTest", RecordClientGameTestTask.class).configure(task -> {
                    task.getFilmClasses().setFrom();
                    task.getGameTestClasses().setFrom();
                });
            }
        });
    }

    private static void configureWorkspaceDependency(Project root, Project fabric) {
        WorkspaceDependenciesExtension workspace = fabric.getExtensions()
                .getByType(WorkspaceDependenciesExtension.class);
        workspace.siblingMaven("MinecraftModConventions", declaration -> {
            declaration.getCoordinate().set(
                    "io.github.brainage04:minecraftmodconventions:"
                            + requiredProperty(root, "minecraftmodconventions_version")
            );
            declaration.getSiblingDirectory().set(root.getLayout().getProjectDirectory().dir("../MinecraftModConventions"));
        });
    }

    private static void configureFabricPublishing(
            Project root,
            Project fabric,
            MultiLoaderModConventionsExtension fleetExtension
    ) {
        ModPublishingExtension publishing = fabric.getExtensions().getByType(ModPublishingExtension.class);
        configureSharedPublishing(root, publishing);
        fabric.getTasks().matching(task -> task.getName().startsWith("publish"))
                .configureEach(task -> task.onlyIf(spec -> fleetExtension.getPublishing().get()));
    }

    private static void configureNeoForge(
            Project root,
            Project common,
            Project fabric,
            Project neoForge,
            MultiLoaderModConventionsExtension fleetExtension
    ) {
        neoForge.getPluginManager().apply(ARCHITECTURY_LOOM_NO_REMAP);
        neoForge.getPluginManager().apply(ARCHITECTURY_LOOM);
        neoForge.getPluginManager().apply(WORKSPACE_DEPENDENCIES_PLUGIN);
        configureIntegrationGameTests(common, neoForge, fleetExtension, Loader.NEOFORGE);
        neoForge.getPluginManager().apply(MOD_PUBLISHING_PLUGIN);
        neoForge.getExtensions().getByType(BasePluginExtension.class).getArchivesName()
                .set(requiredProperty(root, "archives_base_name") + "-neoforge");

        SourceSetContainer neoSourceSets = sourceSets(neoForge);
        SourceSet main = neoSourceSets.getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        SourceSet gameTest = neoSourceSets.maybeCreate("gametest");
        gameTest.setCompileClasspath(gameTest.getCompileClasspath()
                .plus(main.getOutput())
                .plus(neoForge.getConfigurations().getByName("compileClasspath")));
        gameTest.setRuntimeClasspath(gameTest.getRuntimeClasspath()
                .plus(gameTest.getOutput())
                .plus(gameTest.getCompileClasspath())
                .plus(neoForge.getConfigurations().getByName("runtimeClasspath")));
        addSharedGameTests(root, neoForge, common, gameTest, Loader.NEOFORGE);

        LoomGradleExtensionAPI loom = neoForge.getExtensions().getByType(LoomGradleExtensionAPI.class);
        File accessTransformer = neoForge.file("src/main/resources/META-INF/accesstransformer.cfg");
        loom.neoForge(extension -> {
            if (accessTransformer.isFile()) {
                extension.accessTransformer(accessTransformer);
            }
        });
        loom.getMods().maybeCreate("main").sourceSet(main);
        loom.getMods().getByName("main").sourceSet(sourceSets(common).getByName(SourceSet.MAIN_SOURCE_SET_NAME));
        loom.getMods().getByName("main").sourceSet(gameTest);
        loom.getRuns().maybeCreate("gameTest").server();
        loom.getRuns().named("gameTest").configure(run -> {
            run.forgeTemplate("gameTestServer");
            run.name("NeoForge Game Tests");
            run.source(gameTest);
            run.runDir("run/gametest");
        });
        configureDefaultRunDirectories(loom);
        selectVideoDriverForRuns(neoForge);

        Configuration commonConfiguration = resolvableConfiguration(neoForge, "common");
        extendIfPresent(neoForge, "compileClasspath", commonConfiguration);
        neoForge.getDependencies().add("minecraft", minecraftDependency(root));
        neoForge.getDependencies().add("neoForge", "net.neoforged:neoforge:" + requiredProperty(root, "neoforge_version"));
        neoForge.getDependencies().add("common", projectDependency(neoForge, common));

        configureMergedOutputs(common, neoForge);
        configureDevAuth(root, neoForge, "DevAuth-neoforge", fleetExtension);
        configureNeoForgePublishing(root, fabric, neoForge, fleetExtension);
        configureResourceExpansion(
                root,
                neoForge,
                "src/main/resources/META-INF/neoforge.mods.toml",
                "META-INF/neoforge.mods.toml"
        );
        neoForge.getTasks().matching(task -> task.getName().equals(DEVELOPMENT_GAMETEST_TASK))
                .configureEach(task -> task.onlyIf(spec -> fleetExtension.getNeoForgeGameTests().get()));
        WriteTestServerAgentTask.loadIntoDevelopmentRun(neoForge, DEVELOPMENT_GAMETEST_TASK);
        neoForge.afterEvaluate(_ -> integrationGameTestSuites(neoForge).forEach(suite -> neoForge.getTasks()
                .named(suite.getRunTaskName())
                .configure(task -> task.onlyIf(spec -> fleetExtension.getNeoForgeGameTests().get()))));
        configureNeoForgeProductionGameTests(root, neoForge, gameTest, fleetExtension);
        // The root script, which sets the option, runs after this and before Loom reads the runs of :neoforge.
        root.afterEvaluate(_ -> {
            if (fleetExtension.getNeoForgeClientGameTest().get()) {
                configureNeoForgeClientGameTest(root, fabric, neoForge, gameTest);
            }
        });
    }

    private static void configureForge(
            Project root,
            Project common,
            Project fabric,
            Project forge,
            MultiLoaderModConventionsExtension fleetExtension
    ) {
        forge.getPluginManager().apply(ARCHITECTURY_LOOM_NO_REMAP);
        forge.getPluginManager().apply(ARCHITECTURY_LOOM);
        ForgeMcpTools.configure(forge);
        forge.getPluginManager().apply(WORKSPACE_DEPENDENCIES_PLUGIN);
        configureIntegrationGameTests(common, forge, fleetExtension, Loader.FORGE);
        forge.getPluginManager().apply(MOD_PUBLISHING_PLUGIN);
        forge.getExtensions().getByType(BasePluginExtension.class).getArchivesName()
                .set(requiredProperty(root, "archives_base_name") + "-forge");

        String modId = requiredProperty(root, "mod_id");
        SourceSetContainer forgeSourceSets = sourceSets(forge);
        SourceSet main = forgeSourceSets.getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        if (!common.file("src/main/resources/pack.mcmeta").isFile()
                && !forge.file("src/main/resources/pack.mcmeta").isFile()) {
            TaskProvider<GenerateForgePackMcmetaTask> packMcmeta = forge.getTasks().register(
                    "generateForgePackMcmeta",
                    GenerateForgePackMcmetaTask.class,
                    task -> {
                        task.getModName().set(requiredProperty(root, "mod_name"));
                        task.getOutputDirectory().convention(forge.getLayout().getBuildDirectory()
                                .dir("generated/minecraftmodconventions/forge-pack-mcmeta"));
                    }
            );
            main.getResources().srcDir(packMcmeta.flatMap(GenerateForgePackMcmetaTask::getOutputDirectory));
        }

        SourceSet gameTest = forgeSourceSets.maybeCreate("gametest");
        gameTest.setCompileClasspath(gameTest.getCompileClasspath()
                .plus(main.getOutput())
                .plus(forge.getConfigurations().getByName("compileClasspath")));
        gameTest.setRuntimeClasspath(gameTest.getRuntimeClasspath()
                .plus(gameTest.getOutput())
                .plus(gameTest.getCompileClasspath())
                .plus(forge.getConfigurations().getByName("runtimeClasspath")));
        addSharedGameTests(root, forge, common, gameTest, Loader.FORGE);

        LoomGradleExtensionAPI loom = forge.getExtensions().getByType(LoomGradleExtensionAPI.class);
        File accessTransformer = forge.file("src/main/resources/META-INF/accesstransformer.cfg");
        List<String> mixinConfigs = new ArrayList<>();
        for (String candidate : List.of(modId + ".mixins.json", modId + ".client.mixins.json", modId + ".forge.mixins.json")) {
            File commonMixinFile = common.file("src/main/resources/" + candidate);
            File forgeMixinFile = forge.file("src/main/resources/" + candidate);
            if (commonMixinFile.isFile() || forgeMixinFile.isFile()) {
                mixinConfigs.add(candidate);
                if (commonMixinFile.isFile() && !forgeMixinFile.isFile()) {
                    // Forge's bundled SpongePowered Mixin rejects JAVA_25; override common's mixin config with JAVA_21.
                    forge.getTasks().named("processResources", ProcessResources.class).configure(task -> task.from(
                            commonMixinFile,
                            spec -> spec.filter(line -> line.replace("\"JAVA_25\"", "\"JAVA_21\""))
                    ));
                }
            }
        }
        loom.forge(extension -> {
            if (accessTransformer.isFile()) {
                extension.accessTransformer(accessTransformer);
            }
            for (String config : mixinConfigs) {
                extension.mixinConfig(config);
            }
        });
        if (!mixinConfigs.isEmpty()) {
            forge.getTasks().named("jar", Jar.class).configure(task ->
                    task.getManifest().getAttributes().put("MixinConfigs", String.join(",", mixinConfigs)));
        }

        SourceSet commonMain = sourceSets(common).getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        SourceSet forgeCommon = forgeSourceSets.create("forgeCommon");
        forge.getTasks().named(forgeCommon.getCompileJavaTaskName()).configure(task -> task.setEnabled(false));
        TaskProvider<NormalizeForgeMixinClassesTask> normalizedCommonClasses = forge.getTasks().register(
                "normalizeForgeCommonClasses",
                NormalizeForgeMixinClassesTask.class,
                task -> {
                    task.dependsOn(common.getTasks().named("compileJava"));
                    task.getCommonClassesDirs().from(commonMain.getOutput().getClassesDirs());
                    task.getOutputDirectory().set(forgeCommon.getJava().getDestinationDirectory());
                }
        );
        forge.getTasks().named(forgeCommon.getClassesTaskName()).configure(task -> task.dependsOn(normalizedCommonClasses));
        forgeCommon.getResources().setSrcDirs(commonMain.getResources().getSrcDirs());
        root.getGradle().projectsEvaluated(_ ->
                forgeCommon.getResources().setSrcDirs(commonMain.getResources().getSrcDirs()));
        forge.getTasks().named(forgeCommon.getProcessResourcesTaskName(), ProcessResources.class).configure(task -> {
            for (String config : mixinConfigs) {
                task.exclude(config);
            }
        });
        loom.getMods().maybeCreate("main").sourceSet(main);
        loom.getMods().getByName("main").sourceSet(forgeCommon);
        loom.getMods().getByName("main").sourceSet(gameTest);
        loom.getRuns().maybeCreate("gameTest").server();
        loom.getRuns().named("gameTest").configure(run -> {
            run.forgeTemplate("gameTestServer");
            run.setEnvironment("gametestserver");
            run.name("Forge Game Tests");
            run.source(gameTest);
            run.runDir("run/gametest");
            run.programArgs("--tests", modId + ":*");
        });
        configureDefaultRunDirectories(loom);
        selectVideoDriverForRuns(forge);
        String commonJarPrefix = requiredProperty(root, "archives_base_name") + "-common-";
        root.getGradle().projectsEvaluated(_ -> {
            Set<File> excludedCommonOutputs = new HashSet<>(commonMain.getOutput().getClassesDirs().getFiles());
            File commonResDir = commonMain.getOutput().getResourcesDir();
            if (commonResDir != null) {
                excludedCommonOutputs.add(commonResDir);
            }
            forge.getTasks().withType(AbstractRunTask.class).configureEach(task -> {
                boolean isClient = task.getName().equals("runClient") || task.getName().contains("Client");
                task.setClasspath(task.getClasspath().filter(file ->
                        (isClient || !file.getName().startsWith("lwjgl-tinyfd"))
                                && !excludedCommonOutputs.contains(file)
                                && !file.getName().startsWith(commonJarPrefix)
                                && !file.getName().startsWith("mixinextras-common-")));
            });
        });
        forge.getTasks().matching(task -> task.getName().equals(DEVELOPMENT_GAMETEST_TASK))
                .configureEach(task -> {
                    task.onlyIf(spec -> fleetExtension.getForgeGameTests().get());
                    task.doFirst("resetGameTestWorld", _ ->
                            forge.delete(forge.file(loom.getRuns().getByName("gameTest").getRunDir())
                                    .toPath().resolve("world")));
                });

        Configuration commonConfiguration = resolvableConfiguration(forge, "common");
        extendIfPresent(forge, "compileClasspath", commonConfiguration);
        forge.getDependencies().add("minecraft", minecraftDependency(root));
        forge.getDependencies().add("forge", "net.minecraftforge:forge:" + requiredProperty(root, "forge_version"));
        forge.getDependencies().add("common", projectDependency(forge, common));

        forge.getTasks().named("jar", Jar.class).configure(task -> {
            task.dependsOn(normalizedCommonClasses, forge.getTasks().named(forgeCommon.getProcessResourcesTaskName()));
            task.from(normalizedCommonClasses.flatMap(NormalizeForgeMixinClassesTask::getOutputDirectory));
            task.from(forgeCommon.getOutput().getResourcesDir());
            task.setDuplicatesStrategy(DuplicatesStrategy.EXCLUDE);
        });
        forge.getTasks().named("sourcesJar", Jar.class).configure(task -> {
            task.from(commonMain.getAllSource());
            task.setDuplicatesStrategy(DuplicatesStrategy.EXCLUDE);
        });
        forge.getTasks().matching(task -> task.getName().startsWith("run"))
                .configureEach(task -> task.dependsOn(
                        common.getTasks().named("jar"),
                        normalizedCommonClasses,
                        forge.getTasks().named(forgeCommon.getProcessResourcesTaskName())));
        configureDevAuth(root, forge, "DevAuth-forge-latest", fleetExtension);
        configureForgePublishing(root, fabric, forge, fleetExtension);
        configureResourceExpansion(
                root,
                forge,
                "src/main/resources/META-INF/mods.toml",
                "META-INF/mods.toml"
        );
        WriteTestServerAgentTask.loadIntoDevelopmentRun(forge, DEVELOPMENT_GAMETEST_TASK);
        forge.afterEvaluate(_ -> integrationGameTestSuites(forge).forEach(suite -> forge.getTasks()
                .named(suite.getRunTaskName())
                .configure(task -> task.onlyIf(spec -> fleetExtension.getForgeGameTests().get()))));
    }

    private static void configureNeoForgeClientGameTest(
            Project root,
            Project fabric,
            Project neoForge,
            SourceSet gameTest
    ) {
        File runDirectory = root.file("run/clientGameTest/neoforge");
        File world = new File(runDirectory, "saves/" + requiredProperty(root, "mod_id") + "-client-gametest");
        File log = new File(runDirectory, "logs/latest.log");
        neoForge.getExtensions().getByType(LoomGradleExtensionAPI.class).getRuns().register("clientGameTest", run -> {
            run.client();
            run.name("NeoForge Client GameTest");
            run.source(gameTest);
            run.runDir(runDirectory.getAbsolutePath());
            run.property(NEOFORGE_CLIENT_GAMETEST_PROPERTY, "true");
            run.property("devauth.enabled", "false");
            run.programArgs("--username", ProductionGameTestsPlugin.PLAYER_NAME);
        });
        WriteTestServerAgentTask.loadIntoDevelopmentRun(
                neoForge, ProductionGameTestsPlugin.DEVELOPMENT_CLIENT_GAMETEST_TASK);
        TaskProvider<PrepareClientGameTestRunTask> prepare = neoForge.getTasks().register(
                "prepareClientGameTestRun",
                PrepareClientGameTestRunTask.class,
                task -> {
                    task.getProfile().set("test");
                    task.getRecordingAudioDevice().set("");
                    task.getDisableSocialInteractionsToast().set(true);
                    task.getOptionsFile().set(new File(runDirectory, "options.txt"));
                }
        );
        neoForge.getTasks().withType(AbstractRunTask.class)
                .matching(task -> task.getName().equals(NEOFORGE_CLIENT_GAMETEST_TASK))
                .configureEach(task -> {
                    task.dependsOn(prepare);
                    task.getUseXvfb().set(true);
                    task.doFirst("clearClientGameTestRun", _ -> {
                        neoForge.delete(world, log);
                    });
                    task.doLast("requireClientGameTestPass", _ -> requirePass(log));
                });
        root.getGradle().projectsEvaluated(_ -> {
            // Both downloads write the same asset folder, which a running client reads.
            List<TaskProvider<Task>> assetDownloads = Stream.of(fabric, neoForge)
                    .map(loader -> loader.getTasks().named("downloadAssets")).toList();
            neoForge.getTasks().named(NEOFORGE_CLIENT_GAMETEST_TASK, task -> task.mustRunAfter(assetDownloads));
            fabric.getTasks().withType(ClientGameTestProductionRunTask.class)
                    .configureEach(task -> task.mustRunAfter(assetDownloads));
        });
    }

    private static void requirePass(File log) {
        try {
            if (log.isFile() && Files.readString(log.toPath()).contains(NEOFORGE_CLIENT_GAMETEST_PASS)) {
                return;
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        throw new GradleException("The NeoForge client GameTest did not log " + NEOFORGE_CLIENT_GAMETEST_PASS
                + ", so an assertion failed or the client stopped early. See " + log);
    }

    private static void configureNeoForgeProductionGameTests(
            Project root,
            Project neoForge,
            SourceSet gameTest,
            MultiLoaderModConventionsExtension fleetExtension
    ) {
        String modId = requiredProperty(root, "mod_id");
        String neoForgeVersion = requiredProperty(root, "neoforge_version");
        TaskProvider<GenerateProductionGameTestTickerTask> ticker = neoForge.getTasks().register(
                "generateProductionGameTestTicker",
                GenerateProductionGameTestTickerTask.class,
                task -> {
                    task.getModId().set(modId);
                    task.getOutputDirectory().convention(
                            neoForge.getLayout().getBuildDirectory().dir("generated/minecraftmodconventions/gametest-java")
                    );
                }
        );
        gameTest.getJava().srcDir(ticker.flatMap(GenerateProductionGameTestTickerTask::getOutputDirectory));

        TaskProvider<Jar> gameTestJar = neoForge.getTasks().register(PRODUCTION_GAMETEST_JAR_TASK, Jar.class, task -> {
            task.setGroup("build");
            task.setDescription("Packages the NeoForge GameTest source set for the production server run.");
            task.getArchiveClassifier().set("production-gametest");
            task.from(gameTest.getOutput());
        });

        Configuration installer = neoForge.getConfigurations().create("productionServerInstaller", configuration -> {
            configuration.setDescription("The official NeoForge installer used to install the production GameTest server.");
            configuration.setCanBeConsumed(false);
            configuration.setCanBeResolved(true);
            configuration.setTransitive(false);
        });
        neoForge.getDependencies().add(installer.getName(), "net.neoforged:neoforge:" + neoForgeVersion + ":installer");
        Provider<JavaLauncher> javaLauncher = neoForge.getExtensions().getByType(JavaToolchainService.class)
                .launcherFor(neoForge.getExtensions().getByType(JavaPluginExtension.class).getToolchain());
        Provider<Boolean> enabled = fleetExtension.getNeoForgeGameTests();

        TaskProvider<InstallNeoForgeServerTask> install = neoForge.getTasks().register(
                "installProductionServer",
                InstallNeoForgeServerTask.class,
                task -> {
                    task.setGroup("verification");
                    task.setDescription("Installs the NeoForge " + neoForgeVersion
                            + " dedicated server for runProductionServerGameTest.");
                    task.getInstaller().from(installer);
                    task.getNeoForgeVersion().set(neoForgeVersion);
                    task.getJavaLauncher().set(javaLauncher);
                    task.getServerDirectory().convention(neoForge.getLayout().getBuildDirectory()
                            .dir("minecraftmodconventions/neoforge-server/" + neoForgeVersion));
                    task.onlyIf("NeoForge GameTests are enabled", spec -> enabled.get());
                }
        );
        NeoForgeProductionRun run = new NeoForgeProductionRun(neoForge, modId, neoForgeVersion, install, gameTestJar,
                javaLauncher, enabled);
        run.register(PRODUCTION_SERVER_GAMETEST_TASK, "Runs the NeoForge server GameTests against the release JAR on a"
                + " production NeoForge server.", neoForge.files(), List.of());
        neoForge.afterEvaluate(_ -> integrationGameTestSuites(neoForge).forEach(suite -> {
            String filter = IntegrationGameTestsPlugin.filter(suite);
            run.register(suite.getProductionRunTaskName(), "Runs the " + suite.getName() + " integration GameTests ("
                            + filter + ") with their extra mods against the release JAR on a production NeoForge server.",
                    IntegrationGameTestsPlugin.suiteMods(neoForge, suite), List.of("--tests", filter));
        }));
    }

    private record NeoForgeProductionRun(
            Project neoForge,
            String modId,
            String neoForgeVersion,
            TaskProvider<InstallNeoForgeServerTask> install,
            TaskProvider<Jar> gameTestJar,
            Provider<JavaLauncher> javaLauncher,
            Provider<Boolean> enabled
    ) {
        void register(String taskName, String description, FileCollection extraMods, List<String> programArgs) {
            TaskProvider<NeoForgeServerGameTestProductionRunTask> run = neoForge.getTasks().register(
                    taskName, NeoForgeServerGameTestProductionRunTask.class, task -> {
                task.setGroup("verification");
                task.setDescription(description);
                task.getServerDirectory().set(install.flatMap(InstallNeoForgeServerTask::getServerDirectory));
                task.getNeoForgeVersion().set(neoForgeVersion);
                task.getModId().set(modId);
                task.getModJar().set(neoForge.getTasks().named("jar", Jar.class).flatMap(Jar::getArchiveFile));
                task.getGameTestJar().set(gameTestJar.flatMap(Jar::getArchiveFile));
                task.getRuntimeMods().from(neoForge.getConfigurations().named("productionRuntimeMods"), extraMods);
                task.getProgramArgs().addAll(programArgs);
                task.getJavaLauncher().set(javaLauncher);
                String runName = Character.toLowerCase(taskName.charAt("run".length())) + taskName.substring("run".length() + 1);
                task.getRunDir().convention(neoForge.getLayout().getBuildDirectory().dir("run/" + runName));
                task.getReportFile().convention(neoForge.getLayout().getBuildDirectory()
                        .file("test-results/" + taskName + "/TEST-gametest.xml"));
                task.onlyIf("NeoForge GameTests are enabled", spec -> enabled.get());
            });
            WriteTestServerAgentTask.loadIntoProductionRun(
                    neoForge, run, NeoForgeServerGameTestProductionRunTask::getJvmArgs);
        }
    }

    private static void configureMergedOutputs(Project common, Project loader) {
        SourceSet commonMain = sourceSets(common).getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        loader.getTasks().named("jar", Jar.class).configure(task -> {
            task.from(commonMain.getOutput());
            task.setDuplicatesStrategy(DuplicatesStrategy.EXCLUDE);
        });
        loader.getTasks().named("sourcesJar", Jar.class).configure(task -> {
            task.from(commonMain.getAllSource());
            task.setDuplicatesStrategy(DuplicatesStrategy.EXCLUDE);
        });
        loader.getTasks().matching(task -> task.getName().startsWith("run"))
                .configureEach(task -> task.dependsOn(common.getTasks().named("jar")));
    }

    private static void configureNeoForgePublishing(
            Project root,
            Project fabric,
            Project neoForge,
            MultiLoaderModConventionsExtension fleetExtension
    ) {
        String version = requiredProperty(root, "mod_version");
        ModPublishingExtension publishing = neoForge.getExtensions().getByType(ModPublishingExtension.class);
        configureSharedPublishing(root, publishing);
        File neoForgeDependencies = root.file(".modrinth/neoforge-dependencies.json");
        if (neoForgeDependencies.isFile()) {
            publishing.getSourceFabricModJson().set(
                    root.getLayout().getProjectDirectory().file(".modrinth/neoforge-dependencies.json")
            );
        }
        publishing.getVersion().set(version + "-neoforge");
        publishing.getReleaseTag().set("v" + version);
        publishing.getDisplayName().set(requiredProperty(root, "mod_name") + " " + version + " (NeoForge)");
        publishing.getModLoaders().set(List.of("neoforge"));
        publishing.getFabricModJson().set(fabric.getLayout().getBuildDirectory().file("resources/main/fabric.mod.json"));
        neoForge.getTasks().named("validateModPublication")
                .configure(task -> task.dependsOn(fabric.getTasks().named("processResources")));
        neoForge.getTasks().matching(task -> task.getName().startsWith("publish"))
                .configureEach(task -> task.onlyIf(spec -> fleetExtension.getPublishing().get()));

        neoForge.getTasks().named("jar", Jar.class).configure(task -> task.from(
                root.file("LICENSE"),
                copy -> copy.rename(fileName -> fileName + "_" + requiredProperty(root, "archives_base_name") + "-neoforge")
        ));
    }

    private static void configureForgePublishing(
            Project root,
            Project fabric,
            Project forge,
            MultiLoaderModConventionsExtension fleetExtension
    ) {
        String version = requiredProperty(root, "mod_version");
        ModPublishingExtension publishing = forge.getExtensions().getByType(ModPublishingExtension.class);
        configureSharedPublishing(root, publishing);
        File forgeDependencies = root.file(".modrinth/forge-dependencies.json");
        if (forgeDependencies.isFile()) {
            publishing.getSourceFabricModJson().set(
                    root.getLayout().getProjectDirectory().file(".modrinth/forge-dependencies.json")
            );
        }
        publishing.getVersion().set(version + "-forge");
        publishing.getReleaseTag().set("v" + version);
        publishing.getDisplayName().set(requiredProperty(root, "mod_name") + " " + version + " (Forge)");
        publishing.getModLoaders().set(List.of("forge"));
        publishing.getFabricModJson().set(fabric.getLayout().getBuildDirectory().file("resources/main/fabric.mod.json"));
        forge.getTasks().named("validateModPublication")
                .configure(task -> task.dependsOn(fabric.getTasks().named("processResources")));
        forge.getTasks().matching(task -> task.getName().startsWith("publish"))
                .configureEach(task -> task.onlyIf(spec -> fleetExtension.getPublishing().get()));

        forge.getTasks().named("jar", Jar.class).configure(task -> task.from(
                root.file("LICENSE"),
                copy -> copy.rename(fileName -> fileName + "_" + requiredProperty(root, "archives_base_name") + "-forge")
        ));
    }

    private static void configureSharedPublishing(Project root, ModPublishingExtension publishing) {
        publishing.getGithub().getRepository().convention("brainage04/" + root.getName());
        String modId = requiredProperty(root, "mod_id");
        String side = property(root, "mod_side", "both").toLowerCase();
        publishing.getCurseforge().getClient().set(!side.equals("server"));
        publishing.getCurseforge().getServer().set(!side.equals("client"));

        File icon = root.file("common/src/main/resources/assets/" + modId + "/icon.png");
        if (!icon.isFile()) {
            icon = root.file("fabric/src/main/resources/assets/" + modId + "/icon.png");
        }
        if (icon.isFile()) {
            publishing.getModrinth().getIconFile().convention(
                    root.getLayout().getProjectDirectory().file(root.relativePath(icon))
            );
        }
    }

    private static void configureResourceExpansion(
            Project root,
            Project project,
            String sourcePath,
            String targetPattern
    ) {
        File resource = project.file(sourcePath);
        if (!resource.isFile()) {
            return;
        }
        Map<String, String> expansion = resourceExpansion(root, project, resource);
        project.getTasks().withType(ProcessResources.class).configureEach(task -> {
            task.getInputs().properties(expansion);
            task.filesMatching(targetPattern, details -> details.expand(expansion));
        });
    }

    private static Map<String, String> resourceExpansion(Project root, Project project, File resource) {
        String content;
        try {
            content = Files.readString(resource.toPath());
        } catch (IOException exception) {
            throw new GradleException("Cannot read resource metadata " + resource + ".", exception);
        }
        Map<String, String> values = new LinkedHashMap<>();
        Matcher matcher = RESOURCE_PLACEHOLDER.matcher(content);
        while (matcher.find()) {
            String name = matcher.group(1);
            Object value = switch (name) {
                case "version", "mod_version" -> project.getVersion();
                case MinecraftVersionRange.PROPERTY -> MinecraftVersionRange.of(requiredProperty(root, "minecraft_version"));
                default -> root.findProperty(name);
            };
            if (value == null || value.toString().isBlank()) {
                throw new GradleException(resource + " requires project property '" + name + "'.");
            }
            values.put(name, value.toString());
        }
        return Map.copyOf(values);
    }

    private static void configureRootTasks(
            Project root,
            Project fabric,
            Project neoForge,
            Project forge,
            MultiLoaderModConventionsExtension fleetExtension
    ) {
        TaskProvider<Task> runAllGameTests = root.getTasks().register("runAllGameTests", task -> {
            task.setGroup("verification");
            task.setDescription("Runs every configured loader's development and production GameTests,"
                    + " including integration suites and the optional Fabric production client suite.");
        });
        root.getGradle().projectsEvaluated(_ -> {
            List<TaskProvider<? extends Task>> runs = gameTestRuns(fabric, neoForge, forge, fleetExtension);
            runAllGameTests.configure(task -> task.dependsOn(runs));
            for (int index = 1; index < runs.size(); index++) {
                List<TaskProvider<? extends Task>> earlier = runs.subList(0, index);
                runs.get(index).configure(task -> task.mustRunAfter(earlier));
            }
        });
        configureReleaseArtifacts(root, fabric, neoForge, forge);
    }

    private static List<TaskProvider<? extends Task>> gameTestRuns(
            Project fabric,
            Project neoForge,
            Project forge,
            MultiLoaderModConventionsExtension fleetExtension
    ) {
        boolean fabricServer = fleetExtension.getFabricServerGameTests().get()
                && fabric.getTasks().getNames().contains(DEVELOPMENT_GAMETEST_TASK);
        List<IntegrationGameTestSuite> fabricSuites = fabricServer ? List.copyOf(integrationGameTestSuites(fabric)) : List.of();
        List<IntegrationGameTestSuite> neoForgeSuites =
                neoForge == null ? List.of() : List.copyOf(integrationGameTestSuites(neoForge));
        List<IntegrationGameTestSuite> forgeSuites =
                forge == null ? List.of() : List.copyOf(integrationGameTestSuites(forge));
        List<String> fabricRuns = new ArrayList<>();
        List<TaskProvider<? extends Task>> runs = new ArrayList<>();
        if (fabricServer) {
            runs.add(fabric.getTasks().named(DEVELOPMENT_GAMETEST_TASK));
        }
        if (neoForge != null) {
            runs.add(neoForge.getTasks().named(DEVELOPMENT_GAMETEST_TASK));
        }
        if (forge != null) {
            runs.add(forge.getTasks().named(DEVELOPMENT_GAMETEST_TASK));
        }
        fabricSuites.forEach(suite -> runs.add(fabric.getTasks().named(suite.getRunTaskName())));
        neoForgeSuites.forEach(suite -> runs.add(neoForge.getTasks().named(suite.getRunTaskName())));
        forgeSuites.forEach(suite -> runs.add(forge.getTasks().named(suite.getRunTaskName())));
        if (fabric.getTasks().getNames().contains(PRODUCTION_SERVER_GAMETEST_TASK)) {
            runs.add(fabric.getTasks().named(PRODUCTION_SERVER_GAMETEST_TASK));
            fabricSuites.forEach(suite -> fabricRuns.add(suite.getProductionRunTaskName()));
        }
        fabric.getTasks().withType(ClientGameTestProductionRunTask.class).getNames().stream()
                .filter(name -> !name.equals(ProductionGameTestsPlugin.VANILLA_SERVER_CLIENT_GAMETEST_TASK))
                .forEach(name -> runs.add(fabric.getTasks().named(name)));
        if (neoForge != null) {
            if (fleetExtension.getNeoForgeClientGameTest().get()) {
                runs.add(neoForge.getTasks().named(NEOFORGE_CLIENT_GAMETEST_TASK));
            }
            runs.add(neoForge.getTasks().named(PRODUCTION_SERVER_GAMETEST_TASK));
        }
        fabricRuns.forEach(name -> runs.add(fabric.getTasks().named(name)));
        neoForgeSuites.forEach(suite -> runs.add(neoForge.getTasks().named(suite.getProductionRunTaskName())));
        return runs;
    }

    private static void configureReleaseArtifacts(Project root, Project fabric, Project neoForge, Project forge) {
        TaskProvider<Jar> fabricJar = fabric.getTasks().named("jar", Jar.class);
        TaskProvider<Jar> neoForgeJar = neoForge == null ? null : neoForge.getTasks().named("jar", Jar.class);
        TaskProvider<Jar> forgeJar = forge == null ? null : forge.getTasks().named("jar", Jar.class);
        TaskProvider<Sync> collect = root.getTasks().register("collectReleaseArtifacts", Sync.class, task -> {
            task.setGroup("build");
            task.dependsOn(fabricJar);
            task.from(fabricJar.flatMap(Jar::getArchiveFile));
            if (neoForgeJar != null) {
                task.from(neoForgeJar.flatMap(Jar::getArchiveFile));
            }
            if (forgeJar != null) {
                task.from(forgeJar.flatMap(Jar::getArchiveFile));
            }
            task.into(root.getLayout().getBuildDirectory().dir("libs"));
        });
        root.getTasks().named("build").configure(task -> {
            task.setDescription("Builds and tests each configured loader, then collects its production JAR.");
            root.getSubprojects().forEach(project -> task.dependsOn(project.getTasks().named("build")));
            task.dependsOn(collect);
        });
    }

    private static SourceSetContainer sourceSets(Project project) {
        return project.getExtensions().getByType(SourceSetContainer.class);
    }

    private static Configuration resolvableConfiguration(Project project, String name) {
        Configuration configuration = project.getConfigurations().maybeCreate(name);
        configuration.setCanBeResolved(true);
        configuration.setCanBeConsumed(false);
        return configuration;
    }

    private static void extendIfPresent(Project project, String name, Configuration parent) {
        Configuration configuration = project.getConfigurations().findByName(name);
        if (configuration != null) {
            configuration.extendsFrom(parent);
        }
    }

    private static ProjectDependency projectDependency(Project owner, Project target) {

        ProjectDependency dependency = (ProjectDependency) owner.getDependencies()
                .project(Map.of("path", target.getPath()));
        dependency.setTransitive(false);
        return dependency;
    }

    private static String minecraftDependency(Project root) {
        return "com.mojang:minecraft:" + requiredProperty(root, "minecraft_version");
    }

    private static Project requiredSubproject(Project root, String name) {
        Project project = root.findProject(":" + name);
        if (project == null) {
            throw new GradleException(PLUGIN_ID + " requires subproject ':" + name + "'.");
        }
        return project;
    }

    private static int requiredIntegerProperty(Project project, String name) {
        String value = requiredProperty(project, name);
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new GradleException("Project property '" + name + "' must be an integer, but was '" + value + "'.", exception);
        }
    }

    private static String requiredProperty(Project project, String name) {
        Object value = project.findProperty(name);
        if (value == null || value.toString().isBlank()) {
            throw new GradleException(PLUGIN_ID + " requires project property '" + name + "'.");
        }
        return value.toString().strip();
    }

    private static String property(Project project, String name, String fallback) {
        Object value = project.findProperty(name);
        return value == null || value.toString().isBlank() ? fallback : value.toString().strip();
    }
}
