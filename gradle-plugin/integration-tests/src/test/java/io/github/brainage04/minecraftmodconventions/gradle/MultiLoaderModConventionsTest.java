package io.github.brainage04.minecraftmodconventions.gradle;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.BuildTask;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MultiLoaderModConventionsTest {
    private static final String STRUCTURE = "data/minecraftmodconventions/structure/empty.nbt";
    private static final String VERSION = System.getProperty("pluginTestVersion");
    private static final String EXTRA_MOD_COMMIT = "0c9e3de15d13f7a084b40a21e01f924eef16c507";

    @TempDir
    Path projectDir;

    @Test
    void forgeModuleBuildsCollectsJarGeneratesSharedGameTestsAndWiresPublishing() throws IOException {
        writeFixture("server", """
                multiLoaderModConventions {
                    fabricClientGameTests = false
                }
                tasks.register('verifyForge') {
                    doLast {
                        def forge = project(':forge')
                        assert forge != null
                        assert forge.base.archivesName.get() == 'fixturemod-forge'
                        assert forge.tasks.findByName('runGameTest') != null
                        assert forge.tasks.findByName('checkMessagesOfGameTest') != null
                        assert forge.tasks.findByName('generateForgePackMcmeta') != null
                        assert forge.modPublishing.modLoaders.get() == ['forge']
                        assert forge.modPublishing.version.get() == '1.2.3-forge'
                        assert forge.modPublishing.displayName.get() == 'Fixture Mod 1.2.3 (Forge)'
                        assert tasks.collectReleaseArtifacts.taskDependencies.getDependencies(null)*.path.toSet() ==
                                [':fabric:jar', ':neoforge:jar', ':forge:jar'].toSet()
                        assert tasks.findByName('runAllGameTests').taskDependencies.getDependencies(null)*.path.toSet()
                                .contains(':forge:runGameTest')
                    }
                }
                """);
        Path settings = projectDir.resolve("settings.gradle");
        Files.writeString(settings, Files.readString(settings)
                .replace("include 'common', 'fabric', 'neoforge'", "include 'common', 'fabric', 'neoforge', 'forge'"));
        Path properties = projectDir.resolve("gradle.properties");
        Files.writeString(properties, Files.readString(properties) + "forge_version=26.4.1-68.0.4\n");
        write("forge/gradle.properties", "loom.platform=forge\n");
        write("forge/src/main/resources/META-INF/mods.toml", """
                modLoader="javafml"
                loaderVersion="[68,)"
                license="MIT"
                [[mods]]
                modId="${mod_id}"
                version="${version}"
                displayName="${mod_name}"
                description="Fixture"
                """);
        write("common/src/gametest/java/io/github/brainage04/fixture/SmokeGameTests.java", """
                package io.github.brainage04.fixture;
                import io.github.brainage04.fixture.gametest.ServerGameTest;
                import net.minecraft.gametest.framework.GameTestHelper;
                public final class SmokeGameTests {
                    @ServerGameTest
                    public static void passes(final GameTestHelper helper) {
                        helper.succeed();
                    }
                }
                """);

        // This nested build downloads Forge's patching tools on a cold TestKit cache.
        BuildResult result = runGradle("verifyForge", ":forge:generateSharedGameTests", ":forge:processResources",
                "-Dorg.gradle.internal.http.socketTimeout=90000");

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyForge").getOutcome());
        Path generatedJava = projectDir.resolve(
                "forge/build/generated/minecraftmodconventions/shared-gametests/java/"
                        + "io/github/brainage04/fixture/gametest/ForgeServerGameTests.java");
        assertTrue(Files.isRegularFile(generatedJava), generatedJava + " is missing");
        String source = Files.readString(generatedJava);
        assertTrue(source.contains("@Mod.EventBusSubscriber(modid = \"fixturemod\", bus = Mod.EventBusSubscriber.Bus.MOD)"), source);
        assertTrue(source.contains("SmokeGameTests::passes"), source);
        Path generatedInstance = projectDir.resolve(
                "forge/build/generated/minecraftmodconventions/shared-gametests/resources/"
                        + "data/fixturemod/test_instance/passes.json");
        assertTrue(Files.isRegularFile(generatedInstance), generatedInstance + " is missing");
        String expandedModsToml = Files.readString(
                projectDir.resolve("forge/build/resources/main/META-INF/mods.toml"));
        assertTrue(expandedModsToml.contains("modId=\"fixturemod\""), expandedModsToml);
        assertTrue(expandedModsToml.contains("version=\"1.2.3\""), expandedModsToml);
        Path generatedPackMcmeta = projectDir.resolve("forge/build/resources/main/pack.mcmeta");
        assertTrue(Files.isRegularFile(generatedPackMcmeta), generatedPackMcmeta + " is missing");
    }

    @Test
    void commonAndFabricBuildNeedsNoNeoForgeModuleOrVersionAndRetainsProductionIntegration() throws IOException {
        writeFixture("server", """
                multiLoaderModConventions {
                    fabricClientGameTests = false
                    integrationGameTests { compat { filter = 'fixturemod:compat_*' } }
                }
                tasks.register('verifyFabricOnly') {
                    doLast {
                        assert findProject(':neoforge') == null
                        assert !hasProperty('neoforge_version')
                        assert project(':fabric').tasks.findByName('runProductionCompatGameTest') != null
                        assert tasks.collectReleaseArtifacts.taskDependencies.getDependencies(null)*.path.toSet() ==
                                [':fabric:jar'].toSet()
                        assert tasks.build.taskDependencies.getDependencies(null)*.path.toSet() ==
                                [':assemble', ':check', ':common:build', ':fabric:build', ':collectReleaseArtifacts'].toSet()
                    }
                }
                """);
        Path settings = projectDir.resolve("settings.gradle");
        Files.writeString(settings, Files.readString(settings)
                .replace("include 'common', 'fabric', 'neoforge'", "include 'common', 'fabric'"));
        Path properties = projectDir.resolve("gradle.properties");
        Files.writeString(properties, Files.readString(properties).replace("neoforge_version=26.4.1.11-beta\n", ""));
        assertEquals(TaskOutcome.SUCCESS, runGradle("verifyFabricOnly").task(":verifyFabricOnly").getOutcome());
        assertEquals(
                List.of(":fabric:runGameTest", ":fabric:runCompatGameTest",
                        ":fabric:runProductionServerGameTest", ":fabric:runProductionCompatGameTest"),
                plannedGameTestRuns()
        );
    }

    @Test
    void clientModGetsDevAuthOnlyInTheDevRuntimeAndTheSharedStructureInBothGameTestOutputs() throws IOException {
        writeFixture("both", """
                subprojects {
                    if (path != ':common') {
                        apply plugin: 'maven-publish'
                        publishing { publications { create('mavenJava', MavenPublication) { from components.java } } }
                    }
                }

                tasks.register('verifyDevRuntime') {
                    doLast {
                        ['fabric': 'DevAuth-fabric', 'neoforge': 'DevAuth-neoforge'].each { path, artifact ->
                            def loader = project(":$path")
                            def isDevAuth = { it.group == 'me.djtheredstoner' && it.name == artifact && it.version == '1.2.2' }
                            assert loader.configurations.runtimeClasspath.allDependencies.any(isDevAuth)
                            assert !loader.configurations.runtimeElements.allDependencies.any(isDevAuth)
                            assert !loader.configurations.apiElements.allDependencies.any(isDevAuth)
                        }
                        ['fabric', 'neoforge'].each { path ->
                            assert !project(":$path").configurations.productionRuntimeMods.allDependencies
                                    .any { it.group == 'me.djtheredstoner' }
                        }
                        assert project(':fabric').tasks.findByName('runClientGameTest') == null
                        assert project(':fabric').tasks.findByName('runAllProductionGameTests') == null
                        assert project(':neoforge').tasks.findByName('runGameTest') != null
                        assert project(':neoforge').tasks.findByName('runGameTestServer') == null
                        assert tasks.findByName('runAllGameTests').taskDependencies.getDependencies(null)*.path.toSet() ==
                                [':fabric:runGameTest', ':neoforge:runGameTest', ':fabric:runProductionServerGameTest',
                                 ':fabric:runProductionClientGameTest', ':neoforge:runProductionServerGameTest'].toSet()
                        ['runFabricClient', 'runNeoForgeClient', 'runClientGameTest', 'recordClientGameTest',
                         'runNeoForgeGameTests', 'runAllProductionGameTests'].each { assert tasks.findByName(it) == null }
                        // The vanilla-server run: the production client against a vanilla server, outside runAllGameTests.
                        def fabric = project(':fabric')
                        def vanilla = fabric.tasks.named('runVanillaServerClientGameTest').get()
                        def client = fabric.tasks.named('runProductionClientGameTest').get()
                        assert vanilla.class.name.startsWith(
                                'io.github.brainage04.minecraftmodconventions.gradle.production.VanillaServerClientGameTestRunTask')
                        assert client.useXVFB.get() : 'the production client runs on its own X server'
                        assert vanilla.minecraftVersion.get() == '26.4.1'
                        assert vanilla.versionManifestUrl.get() == 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json'
                        assert vanilla.serverDir.get().asFile == fabric.layout.buildDirectory.dir('run/vanillaServer').get().asFile
                        assert vanilla.serverJarCache.get().asFile ==
                                new File(gradle.gradleUserHomeDir, 'caches/minecraftmodconventions/vanilla-server')
                        assert vanilla.runDir.get().asFile == client.runDir.get().asFile
                        assert vanilla.jvmArgs.get().containsAll(['-Dfabric.client.gametest',
                                '-Dminecraftmodconventions.clientGameTest=true'])
                        assert vanilla.jvmArgs.get().any { it.startsWith('-Dminecraftmodconventions.clientReadyFile=') }
                        assert vanilla.mustRunAfter.getDependencies(vanilla)*.path == [':fabric:runProductionClientGameTest']
                        assert vanilla.taskDependencies.getDependencies(vanilla)*.path.toSet().containsAll(
                                [':fabric:productionGameTestJar', ':fabric:prepareProductionGameTestRuns'])
                    }
                }
                """);

        BuildResult result = runGradle(
                "verifyDevRuntime",
                ":fabric:generatePomFileForMavenJavaPublication",
                ":fabric:generateMetadataFileForMavenJavaPublication",
                ":neoforge:generatePomFileForMavenJavaPublication",
                ":neoforge:generateMetadataFileForMavenJavaPublication",
                ":fabric:processGametestResources",
                ":neoforge:processGametestResources"
        );

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyDevRuntime").getOutcome());
        for (String loader : new String[] {"fabric", "neoforge"}) {
            Path publication = projectDir.resolve(loader + "/build/publications/mavenJava");
            String pom = Files.readString(publication.resolve("pom-default.xml"));
            String module = Files.readString(publication.resolve("module.json"));
            assertFalse(pom.toLowerCase().contains("devauth"), pom);
            assertFalse(module.toLowerCase().contains("devauth"), module);

            Path structure = projectDir.resolve(loader + "/build/resources/gametest/" + STRUCTURE);
            assertTrue(Files.isRegularFile(structure), structure + " is missing");
            assertArrayEquals(EMPTY_8X8X8_SIZE_TAG, sizeTag(structure));
            assertFalse(Files.exists(projectDir.resolve(loader + "/build/resources/main/" + STRUCTURE)));
        }

        assertEquals(
                List.of(":fabric:runGameTest", ":neoforge:runGameTest", ":fabric:runProductionServerGameTest",
                        ":fabric:runProductionClientGameTest", ":neoforge:runProductionServerGameTest"),
                plannedGameTestRuns()
        );
    }

    @Test
    void serverModWithoutClientGameTestsHasNoDevAuthAndANoOpProductionClientGameTestTask() throws IOException {
        writeFixture("server", """
                multiLoaderModConventions {
                    fabricClientGameTests = false
                }

                tasks.register('verifyNoDevAuth') {
                    doLast {
                        ['fabric', 'neoforge'].each { path ->
                            def loader = project(":$path")
                            assert !loader.configurations.collectMany { it.dependencies }.any { it.group == 'me.djtheredstoner' }
                            assert loader.repositories.findByName('DevAuth') == null
                        }
                    }
                }
                """);

        BuildResult result = runGradle(
                ":fabric:runProductionClientGameTest",
                ":fabric:recordClientGameTest",
                "verifyNoDevAuth"
        );

        assertEquals(
                Set.of(":fabric:runProductionClientGameTest", ":fabric:recordClientGameTest"),
                result.getTasks().stream()
                        .map(BuildTask::getPath)
                        .filter(path -> path.contains("GameTest"))
                        .collect(Collectors.toSet())
        );
        assertEquals(TaskOutcome.SKIPPED, result.task(":fabric:recordClientGameTest").getOutcome());
        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyNoDevAuth").getOutcome());
        assertEquals(
                List.of(":fabric:runGameTest", ":neoforge:runGameTest", ":fabric:runProductionServerGameTest",
                        ":neoforge:runProductionServerGameTest"),
                plannedGameTestRuns()
        );
    }

    @Test
    void fabricServerGameTestsDeleteOnlyTheirConfiguredWorldBeforeLaunch() throws IOException {
        writeFixture("server", """
                gradle.projectsEvaluated {
                    def fabric = project(':fabric')
                    fabric.loom.runs.gameTest.runDir = 'custom/development'
                    fabric.tasks.named('runProductionServerGameTest').get().runDir
                            .set(fabric.layout.projectDirectory.dir('custom/production'))
                    tasks.register('verifyFreshFabricGameTestWorlds') {
                        doLast {
                            ['runGameTest': 'development', 'runProductionServerGameTest': 'production'].each { name, dir ->
                                def runTask = fabric.tasks.named(name).get()
                                def world = fabric.file("custom/$dir/world")
                                assert new File(world, 'entities/stale.marker').isFile()
                                2.times {
                                    // Exercise the named reset only; inherited task actions can launch Minecraft.
                                    runTask.actions.findAll { it.displayName.endsWith('resetGameTestWorld') }.each { action ->
                                        assert action == runTask.actions.first() : 'World reset must precede server launch'
                                        action.execute(runTask)
                                    }
                                    assert !world.exists() : "Saved world survived ${runTask.path}"
                                    if (it == 0) {
                                        new File(world, 'entities').mkdirs()
                                        new File(world, 'entities/stale.marker').text = 'interrupted rerun'
                                    }
                                }
                            }
                        }
                    }
                }
                """);
        for (String dir : new String[] {"development", "production"}) {
            write("fabric/custom/" + dir + "/world/entities/stale.marker", "interrupted run");
            for (String path : new String[] {"logs/keep.log", "options.txt", "eula.txt", "server.properties"}) {
                write("fabric/custom/" + dir + "/" + path, "keep " + path);
            }
        }
        write("fabric/run/world/keep.marker", "ordinary server world");

        BuildResult result = runGradle("verifyFreshFabricGameTestWorlds");

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyFreshFabricGameTestWorlds").getOutcome());
        for (String dir : new String[] {"development", "production"}) {
            Path runDir = projectDir.resolve("fabric/custom/" + dir);
            assertFalse(Files.exists(runDir.resolve("world")));
            for (String path : new String[] {"logs/keep.log", "options.txt", "eula.txt", "server.properties"}) {
                assertEquals("keep " + path, Files.readString(runDir.resolve(path)));
            }
        }
        assertEquals("ordinary server world", Files.readString(projectDir.resolve("fabric/run/world/keep.marker")));
    }

    @Test
    void neoForgeProductionServerRunsTheGameTestsAgainstTheReleaseJarAndFailsOnAFailedTest() throws IOException {
        writeFixture("server", "");
        writeNeoForgeMod();

        BuildResult result = runner(":neoforge:runProductionServerGameTest").buildAndFail();

        assertEquals(TaskOutcome.SUCCESS, result.task(":neoforge:installProductionServer").getOutcome());
        assertEquals(TaskOutcome.SUCCESS, result.task(":neoforge:writeTestServerAgent").getOutcome());
        assertEquals(TaskOutcome.FAILED, result.task(":neoforge:runProductionServerGameTest").getOutcome());
        String output = result.getOutput();
        assertTrue(output.contains("1 required tests failed"), output);
        assertTrue(output.contains("fixturemod:fails: deliberately broken"), output);
        assertTrue(output.contains("NeoForge production server GameTests failed with exit code 1"), output);

        String report = Files.readString(projectDir.resolve(
                "neoforge/build/test-results/runProductionServerGameTest/TEST-gametest.xml"));
        assertTrue(report.matches("(?s).*name=\"fixturemod:passes\" time=\"[0-9.]+\"/>.*"), report);
        assertTrue(report.matches("(?s).*name=\"fixturemod:fails\" time=\"[0-9.]+\"><failure message=\"[^\"]*deliberately broken.*"),
                report);
        assertTrue(Files.isRegularFile(projectDir.resolve(
                "neoforge/build/run/productionServerGameTest/mod-under-test/fixturemod-neoforge-1.2.3.jar")));
        assertTrue(Files.isRegularFile(projectDir.resolve(
                "neoforge/build/run/productionServerGameTest/logs/latest.log")));
    }

    @Test
    void theAgentIsOnlyInGameTestRunsAndNeverInAReleasedJar() throws IOException {
        Path stubRepository = projectDir.resolve("stub-repo");
        writeRuntimeHelperStub(stubRepository);
        writeFixture("both", """
                allprojects {
                    repositories {
                        maven { url = uri('%s') }
                    }
                }
                gradle.projectsEvaluated {
                    tasks.register('verifyTestServerAgent') {
                        dependsOn 'collectReleaseArtifacts'
                        doLast {
                            def agent = { task -> task.jvmArgs instanceof Provider ? task.jvmArgs.get() : task.jvmArgs }
                            def loaded = [project(':fabric'), project(':neoforge')].collectMany { loader ->
                                loader.tasks.matching { it.name.startsWith('run') && it.hasProperty('jvmArgs') }
                                        .findAll { task -> agent(task).any { it.contains('test-server-agent') } }*.path
                            }.toSet()
                            assert loaded == [
                                    ':fabric:runGameTest', ':fabric:runProductionClientGameTest',
                                    ':fabric:runProductionServerGameTest', ':fabric:runVanillaServerClientGameTest',
                                    ':neoforge:runGameTest', ':neoforge:runProductionServerGameTest'].toSet()
                            assert project(':fabric').tasks.findByName('runServer') != null
                            assert project(':neoforge').tasks.findByName('runServer') != null
                            def jars = fileTree('build/libs').matching { include '*.jar' }.files
                            assert jars.size() == 2
                            jars.each { jar -> zipTree(jar).visit { assert !it.name.contains('TestServerAgent') } }
                        }
                    }
                }
                """.formatted(stubRepository.toUri()));
        writeNeoForgeMod();

        assertEquals(TaskOutcome.SUCCESS, runGradle("verifyTestServerAgent").task(":verifyTestServerAgent").getOutcome());
    }

    @Test
    void vanillaIdentityCheckWarnsInEveryLoadersMainAndClientSourcesButNotGameTests() throws IOException {
        writeFixture("both", """
                tasks.register('verifyVanillaIdentityWiring') {
                    doLast {
                        ['common', 'fabric', 'neoforge'].each { path ->
                            def check = project(":$path").tasks.check
                            ['checkVanillaIdentity', 'checkVanillaTagIdentities', 'checkWorldHeight'].each { name ->
                                assert check.taskDependencies.getDependencies(check)*.name.contains(name)
                            }
                        }
                    }
                }
                """);
        String gate = "if (level.dimension() != net.minecraft.world.level.Level.OVERWORLD) return;";
        write("common/src/main/java/fixture/CommonGate.java", "class CommonGate {\n" + gate + "\n}\n");
        write("fabric/src/client/java/fixture/ClientGate.java", "class ClientGate {\n" + gate + "\n}\n");
        write("neoforge/src/main/java/fixture/OptedOutGate.java",
                "class OptedOutGate {\n// vanilla-identity: the mod only changes the vanilla Overworld\n" + gate + "\n}\n");
        write("common/src/gametest/java/fixture/GameTestGate.java", "class GameTestGate {\n" + gate + "\n}\n");
        write("common/src/main/java/fixture/CommonBed.java", """
                class CommonBed {
                    static boolean bed(net.minecraft.world.level.block.Block block) {
                        return block == net.minecraft.world.level.block.Blocks.RED_BED;
                    }
                }
                """);
        write("common/src/main/java/fixture/CommonHeight.java", """
                class CommonHeight {
                    static boolean below(int y) {
                        return y < -64;
                    }
                }
                """);

        BuildResult result = runGradle(":common:checkVanillaIdentity", ":fabric:checkVanillaIdentity",
                ":neoforge:checkVanillaIdentity", ":common:checkVanillaTagIdentities", ":fabric:checkVanillaTagIdentities",
                ":neoforge:checkVanillaTagIdentities", ":common:checkWorldHeight", ":fabric:checkWorldHeight",
                ":neoforge:checkWorldHeight", "verifyVanillaIdentityWiring");

        String output = result.getOutput();
        assertEquals(TaskOutcome.SUCCESS, result.task(":common:checkVanillaIdentity").getOutcome(), output);
        assertEquals(TaskOutcome.SUCCESS, result.task(":fabric:checkVanillaIdentity").getOutcome(), output);
        assertEquals(TaskOutcome.SUCCESS, result.task(":neoforge:checkVanillaIdentity").getOutcome(), output);
        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyVanillaIdentityWiring").getOutcome(), output);
        assertTrue(output.contains("common/src/main/java/fixture/CommonGate.java:2: " + gate), output);
        assertTrue(output.contains("fabric/src/client/java/fixture/ClientGate.java:2: " + gate), output);
        assertTrue(output.contains("EnvironmentAttributes.BED_RULE"), output);
        assertFalse(output.contains("GameTestGate"), output);
        assertFalse(output.contains("OptedOutGate"), output);
        assertFalse(output.contains("No vanilla tag data"), output);
        assertTrue(Files.readString(projectDir.resolve("common/build/reports/vanilla-identity.txt"))
                .contains("CommonGate.java:2"), output);
        assertTrue(Files.readString(projectDir.resolve("fabric/build/reports/vanilla-identity.txt"))
                .contains("ClientGate.java:2"), output);
        assertEquals("", Files.readString(projectDir.resolve("neoforge/build/reports/vanilla-identity.txt")));

        for (String module : new String[] {"common", "fabric", "neoforge"}) {
            assertEquals(TaskOutcome.SUCCESS, result.task(":" + module + ":checkVanillaTagIdentities").getOutcome(),
                    output);
            assertEquals(TaskOutcome.SUCCESS, result.task(":" + module + ":checkWorldHeight").getOutcome(), output);
        }
        assertTrue(output.contains("common/src/main/java/fixture/CommonBed.java:3: return block == "
                + "net.minecraft.world.level.block.Blocks.RED_BED;"), output);
        assertTrue(output.contains("block tag #minecraft:beds"), output);
        assertTrue(output.contains("common/src/main/java/fixture/CommonHeight.java:3: return y < -64;"), output);
        assertTrue(Files.readString(projectDir.resolve("common/build/reports/vanilla-tag-identities.txt"))
                .contains("block tag #minecraft:beds"), output);
        assertTrue(Files.readString(projectDir.resolve("common/build/reports/world-height.txt"))
                .contains("CommonHeight.java:3"), output);
        assertFalse(output.contains("GameTestGate"), output);
    }

    @Test
    void sideImportsCheckFailsOnClientCodeInSharedSourcesAndPassesClientCode() throws IOException {
        writeFixture("both", """
                tasks.register('verifySideImportsWiring') {
                    doLast {
                        ['common', 'fabric', 'neoforge'].each { path ->
                            def check = project(":$path").tasks.check
                            assert check.taskDependencies.getDependencies(check)*.name.contains('checkSideImports')
                        }
                    }
                }
                """);
        // Held: a client package, a mixin that a loader's config lists under "client", and Fabric's client sources.
        write("common/src/main/java/io/github/brainage04/fixture/client/ClientOnly.java", """
                package io.github.brainage04.fixture.client;
                import net.minecraft.client.Minecraft;
                public final class ClientOnly {
                    public static Object minecraft() {
                        return Minecraft.getInstance();
                    }
                }
                """);
        write("common/src/main/java/io/github/brainage04/fixture/mixin/ScreenMixin.java", """
                package io.github.brainage04.fixture.mixin;
                import net.minecraft.client.gui.screens.Screen;
                public abstract class ScreenMixin {
                    Screen screen;
                }
                """);
        write("fabric/src/main/resources/fixturemod.mixins.json", """
                {"package": "io.github.brainage04.fixture.mixin", "mixins": [], "client": ["ScreenMixin"]}
                """);
        write("fabric/src/client/java/io/github/brainage04/fixture/fabric/FixtureFabricClient.java", """
                package io.github.brainage04.fixture.fabric;
                import net.minecraft.client.Minecraft;
                public final class FixtureFabricClient {
                    Minecraft minecraft;
                }
                """);
        // Broken: shared and server classes that name client code.
        write("common/src/main/java/io/github/brainage04/fixture/ServerSupportUser.java", """
                package io.github.brainage04.fixture;
                import io.github.brainage04.fixture.client.ClientOnly;
                public final class ServerSupportUser {
                    static Object value() {
                        return ClientOnly.minecraft();
                    }
                }
                """);
        write("neoforge/src/main/java/io/github/brainage04/fixture/neoforge/NeoForgePlatform.java", """
                package io.github.brainage04.fixture.neoforge;
                public final class NeoForgePlatform {
                    static Object minecraft() {
                        return net.minecraft.client.Minecraft.getInstance();
                    }
                }
                """);

        BuildResult failed = runner(":common:checkSideImports", ":fabric:checkSideImports",
                ":neoforge:checkSideImports", "--continue").buildAndFail();

        String output = failed.getOutput();
        assertEquals(TaskOutcome.FAILED, failed.task(":common:checkSideImports").getOutcome(), output);
        assertEquals(TaskOutcome.SUCCESS, failed.task(":fabric:checkSideImports").getOutcome(), output);
        assertEquals(TaskOutcome.FAILED, failed.task(":neoforge:checkSideImports").getOutcome(), output);
        assertTrue(output.contains(
                "common/src/main/java/io/github/brainage04/fixture/ServerSupportUser.java:2: "
                        + "import io.github.brainage04.fixture.client.ClientOnly;"), output);
        assertTrue(output.contains(
                "neoforge/src/main/java/io/github/brainage04/fixture/neoforge/NeoForgePlatform.java:4: "
                        + "return net.minecraft.client.Minecraft.getInstance();"), output);
        assertTrue(output.contains("Move each reported class into client code"), output);
        assertFalse(output.contains("ClientOnly.java"), output);
        assertFalse(output.contains("ScreenMixin.java"), output);
        assertFalse(output.contains("FixtureFabricClient"), output);

        write("common/src/main/java/io/github/brainage04/fixture/ServerSupportUser.java", """
                package io.github.brainage04.fixture;
                public final class ServerSupportUser {
                }
                """);
        write("neoforge/src/main/java/io/github/brainage04/fixture/neoforge/NeoForgePlatform.java", """
                package io.github.brainage04.fixture.neoforge;
                public final class NeoForgePlatform {
                }
                """);
        BuildResult held = runGradle(":common:checkSideImports", ":fabric:checkSideImports",
                ":neoforge:checkSideImports", "verifySideImportsWiring");
        for (String module : new String[] {"common", "fabric", "neoforge"}) {
            assertEquals(TaskOutcome.SUCCESS, held.task(":" + module + ":checkSideImports").getOutcome(),
                    held.getOutput());
        }
        assertEquals(TaskOutcome.SUCCESS, held.task(":verifySideImportsWiring").getOutcome(), held.getOutput());

        // A loader whose config applies the same mixin on both sides takes it out of client code.
        write("neoforge/src/main/resources/fixturemod.neoforge.mixins.json", """
                {"package": "io.github.brainage04.fixture.mixin", "mixins": ["ScreenMixin"]}
                """);
        BuildResult shared = runner(":common:checkSideImports").buildAndFail();
        assertEquals(TaskOutcome.FAILED, shared.task(":common:checkSideImports").getOutcome(), shared.getOutput());
        assertTrue(shared.getOutput().contains(
                "common/src/main/java/io/github/brainage04/fixture/mixin/ScreenMixin.java:2: "
                        + "import net.minecraft.client.gui.screens.Screen;"), shared.getOutput());
        Files.delete(projectDir.resolve("neoforge/src/main/resources/fixturemod.neoforge.mixins.json"));

        // The opt-outs: the strict switch, and a mod that is client code from end to end.
        write("common/src/main/java/io/github/brainage04/fixture/ServerSupportUser.java", """
                package io.github.brainage04.fixture;
                import net.minecraft.client.Minecraft;
                public final class ServerSupportUser {
                    Minecraft minecraft;
                }
                """);
        BuildResult optedOut = runGradle(":common:checkSideImports", "-PstrictQuality=false");
        assertEquals(TaskOutcome.SKIPPED, optedOut.task(":common:checkSideImports").getOutcome(), optedOut.getOutput());
        BuildResult clientMod = runGradle(":common:checkSideImports", "-Pmod_side=client");
        assertEquals(TaskOutcome.SKIPPED, clientMod.task(":common:checkSideImports").getOutcome(), clientMod.getOutput());
        BuildResult serverMod = runner(":common:checkSideImports", "-Pmod_side=server").buildAndFail();
        assertEquals(TaskOutcome.FAILED, serverMod.task(":common:checkSideImports").getOutcome(), serverMod.getOutput());
    }

    @Test
    void filmSettingsCheckFailsOnAnUndeclaredWriteInRecordingCodeAndPassesADeclaredOne() throws IOException {
        writeFixture("both", """
                tasks.register('verifyFilmSettingsWiring') {
                    doLast {
                        def check = project(":fabric").tasks.check
                        assert check.taskDependencies.getDependencies(check)*.name.contains('checkFilmSettings')
                    }
                }
                """);
        String gallery = "fabric/src/recording/java/io/github/brainage04/fixture/Gallery.java";
        write(gallery, """
                package io.github.brainage04.fixture;
                public final class Gallery {
                    void closeUp(Object client) {
                        client.options.fov().set(42);
                        command(server, "time set 6400");
                    }
                }
                """);

        BuildResult failed = runner(":fabric:checkFilmSettings").buildAndFail();

        assertEquals(TaskOutcome.FAILED, failed.task(":fabric:checkFilmSettings").getOutcome(), failed.getOutput());
        assertTrue(failed.getOutput().contains(gallery + ":4: fov: client.options.fov().set(42);"), failed.getOutput());
        assertTrue(failed.getOutput().contains(gallery + ":5: timeOfDay: command(server, \"time set 6400\");"),
                failed.getOutput());

        BuildResult optedOut = runGradle(":fabric:checkFilmSettings", "-PstrictQuality=false");
        assertEquals(TaskOutcome.SKIPPED, optedOut.task(":fabric:checkFilmSettings").getOutcome(), optedOut.getOutput());

        write(gallery, """
                package io.github.brainage04.fixture;
                public final class Gallery {
                    void closeUp(Object client) {
                        // film-setting: close-up of the carpet corner
                        client.options.fov().set(42);
                        command(server, "time set 6400"); // film-setting: the close-up is taken at midday
                    }
                }
                """);
        BuildResult held = runGradle(":fabric:checkFilmSettings", "verifyFilmSettingsWiring");
        assertEquals(TaskOutcome.SUCCESS, held.task(":fabric:checkFilmSettings").getOutcome(), held.getOutput());
        assertEquals(TaskOutcome.SUCCESS, held.task(":verifyFilmSettingsWiring").getOutcome(), held.getOutput());
    }

    @Test
    void recordingSourcesCompileAgainstTheModsOwnMainAndClientClasses() throws IOException {
        // The film compiles against the GameTest classpath, which the recorder's runtime helper is part
        // of; a consumer resolves the published jar, so the fixture serves a stub of it.
        Path stubRepository = projectDir.resolve("stub-maven");
        writeRuntimeHelperStub(stubRepository);
        writeFixture("both", """
                allprojects {
                    repositories {
                        maven { url = uri('%s') }
                    }
                }
                """.formatted(stubRepository.toUri()));
        write("fabric/src/main/java/fixture/StageNames.java", """
                package fixture;

                public final class StageNames {
                    public static final String OPENING = "opening";
                }
                """);
        write("fabric/src/client/java/fixture/FilmCamera.java", """
                package fixture;

                public final class FilmCamera {
                    public static final int FIELD_OF_VIEW = 70;
                }
                """);
        write("fabric/src/recording/java/fixture/OpeningScene.java", """
                package fixture;

                // A film names the mod's classes, so the film's classpath must carry the mod's own output.
                final class OpeningScene {
                    static final String NAME = StageNames.OPENING;
                    static final int FIELD_OF_VIEW = FilmCamera.FIELD_OF_VIEW;
                }
                """);
        BuildResult result = runGradle(":fabric:compileRecordingJava");
        assertEquals(TaskOutcome.SUCCESS, result.task(":fabric:compileRecordingJava").getOutcome(),
                result.getOutput());
    }

    @Test
    void theNeoForgeClientGameTestRunsAfterTheFabricOneWhenTheModHasOne() throws IOException {
        writeFixture("client", """
                multiLoaderModConventions {
                    neoForgeClientGameTest = true
                }
                """);

        assertEquals(
                List.of(":neoforge:runGameTest", ":fabric:runProductionClientGameTest",
                        ":neoforge:runClientGameTest", ":neoforge:runProductionServerGameTest"),
                plannedGameTestRuns()
        );
    }

    @Test
    void clientModWithoutNeoForgeGameTestsSkipsTheProductionServerRunWithoutInstallingAServer() throws IOException {
        writeFixture("client", """
                multiLoaderModConventions {
                    neoForgeGameTests = false
                }
                """);

        BuildResult result = runGradle(":neoforge:runProductionServerGameTest");

        assertEquals(TaskOutcome.SKIPPED, result.task(":neoforge:installProductionServer").getOutcome());
        assertEquals(TaskOutcome.SKIPPED, result.task(":neoforge:runProductionServerGameTest").getOutcome());
        assertFalse(Files.exists(projectDir.resolve("neoforge/build/minecraftmodconventions/neoforge-server")));
        assertEquals(
                List.of(":neoforge:runGameTest", ":fabric:runProductionClientGameTest",
                        ":neoforge:runProductionServerGameTest"),
                plannedGameTestRuns()
        );
    }

    @Test
    void aMarkedMethodInCommonRunsAsAServerGameTestOnBothLoaders() throws IOException {
        writeFixture("server", """
                subprojects {
                    repositories { maven { url = uri('%s') } }
                }
                """.formatted(Path.of(System.getProperty("pluginTestRepository")).toUri()));
        writeNeoForgeModFiles();
        write("fabric/src/main/resources/fabric.mod.json", """
                { "schemaVersion": 1, "id": "fixturemod", "version": "1.2.3" }
                """);
        write("fabric/src/gametest/resources/fabric.mod.json", """
                { "schemaVersion": 1, "id": "fixturemod-gametest", "version": "1.2.3",
                  "entrypoints": {
                    "fabric-gametest": ["io.github.brainage04.fixture.gametest.FabricServerGameTests"] } }
                """);
        write("common/src/gametest/java/fixture/SharedGameTests.java", """
                package fixture;

                import io.github.brainage04.fixture.gametest.ServerGameTest;
                import net.minecraft.gametest.framework.GameTestHelper;

                public final class SharedGameTests {
                    private SharedGameTests() {
                    }

                    @ServerGameTest(maxTicks = 100)
                    public static void runsEverywhere(GameTestHelper helper) {
                        System.out.println("SHARED TEST ON " + helper.getLevel().getServer().getServerModName()
                                + " WAITS FOR THE DISK " + helper.getLevel().getServer().forceSynchronousWrites());
                        helper.succeed();
                    }
                }
                """);

        String output = runGradle(":fabric:runGameTest", ":fabric:runProductionServerGameTest",
                ":neoforge:runGameTest", ":neoforge:runProductionServerGameTest").getOutput();

        assertEquals(3, output.split("SHARED TEST ON fabric WAITS FOR THE DISK false", -1).length, output);
        assertEquals(3, output.split("SHARED TEST ON neoforge WAITS FOR THE DISK false", -1).length, output);
        assertTrue(Files.readString(projectDir.resolve(
                "neoforge/build/test-results/runProductionServerGameTest/TEST-gametest.xml"))
                .contains("name=\"fixturemod:runs_everywhere\""));
    }

    @Test
    void eachModuleRunsParametrizedTestsOnItsOwnJUnitAndPitMutatesCommonCode() throws IOException {
        writeFixture("server", """
                tasks.register('printJUnit') {
                    doLast {
                        [':common', ':fabric'].each { path ->
                            project(path).configurations.testRuntimeClasspath.incoming.resolutionResult.allComponents
                                    .findAll { it.moduleVersion.group == 'org.junit.jupiter' }
                                    .each { println "$path ${it.moduleVersion.name} ${it.moduleVersion.version}" }
                        }
                    }
                }
                tasks.register('verifySourceInPitReport') {
                    dependsOn ':fabric:pitest'
                    doLast {
                        assert file('fabric/build/reports/pitest/fixture/Doubler.java.html').text.contains('value * 2')
                    }
                }
                """);
        write("common/gradle.properties", "junit_version=5.14.4\n");
        write("fabric/gradle.properties", "junit_version=6.0.3\n");
        write("fabric/build.gradle", """
                plugins {
                    id 'info.solidsoft.pitest'
                }

                pitest {
                    targetClasses = ['fixture.Doubler']
                    targetTests = ['fixture.DoublerTest']
                }
                """);
        write("common/src/main/java/fixture/Doubler.java", """
                package fixture;

                public final class Doubler {
                    private Doubler() {
                    }

                    public static int twice(final int value) {
                        return value * 2;
                    }
                }
                """);
        for (String module : new String[] {"common", "fabric"}) {
            write(module + "/src/test/java/fixture/DoublerTest.java", """
                    package fixture;

                    import static org.junit.jupiter.api.Assertions.assertEquals;

                    import org.junit.jupiter.params.ParameterizedTest;
                    import org.junit.jupiter.params.provider.CsvSource;

                    class DoublerTest {
                        @ParameterizedTest
                        @CsvSource({"1, 2", "3, 6"})
                        void doubles(final int value, final int expected) {
                            assertEquals(expected, Doubler.twice(value));
                        }
                    }
                    """);
        }

        BuildResult result = runGradle(":common:test", ":fabric:test", "verifySourceInPitReport", "printJUnit");
        String output = result.getOutput();

        assertEquals(TaskOutcome.SUCCESS, result.task(":common:test").getOutcome());
        assertEquals(TaskOutcome.SUCCESS, result.task(":fabric:test").getOutcome());
        assertTrue(output.contains("Generated 2 mutations Killed 2 (100%)"), output);
        assertTrue(output.contains(":common junit-jupiter-params 5.14.4"), output);
        assertTrue(output.contains(":fabric junit-jupiter-params 6.0.3"), output);

        Files.delete(projectDir.resolve("common/gradle.properties"));
        Files.delete(projectDir.resolve("fabric/gradle.properties"));
        String unset = runGradle("printJUnit").getOutput();
        assertFalse(unset.contains(":common junit-jupiter"), unset);
        assertTrue(unset.contains(":fabric junit-jupiter-engine 5.10.0"), unset);
        assertFalse(unset.contains(":fabric junit-jupiter-params"), unset);
    }

    @Test
    void eachLoaderPublishesItsOwnDependencies() throws IOException {
        writeFixture("both", """
                tasks.register('verifyPublishedDependencies') {
                    doLast {
                        ['modrinth', 'curseforge'].each { store ->
                            def slugs = { loader ->
                                project(loader).publishMods.platforms.getByName(store).dependencies.get()
                                        .collect { it.slug.get() }
                            }
                            assert slugs(':fabric') == ['fabric-api', 'some-library']
                            assert slugs(':neoforge') == ['some-library']
                        }
                    }
                }
                """);
        write("fabric/src/main/resources/fabric.mod.json", """
                { "schemaVersion": 1, "id": "example", "version": "1.0.0",
                  "depends": { "fabric-api": "*", "some-library": "*" } }
                """);
        write(".modrinth/neoforge-dependencies.json", """
                { "depends": { "some-library": "*" } }
                """);

        runGradle("verifyPublishedDependencies", "-PpublishModrinth=true", "-PpublishCurseforge=true");
    }

    @Test
    void neoForgePublishesTheSharedDependenciesWithoutItsOwnFile() throws IOException {
        writeFixture("both", """
                tasks.register('verifySharedDependencies') {
                    doLast {
                        ['modrinth', 'curseforge'].each { store ->
                            assert project(':neoforge').publishMods.platforms.getByName(store).dependencies.get()
                                    .collect { it.slug.get() } == ['shared-library']
                        }
                    }
                }
                """);
        write(".modrinth/project.json", """
                { "version": { "dependencies": [{ "project_slug": "shared-library", "dependency_type": "required" }] } }
                """);

        runGradle("verifySharedDependencies", "-PpublishModrinth=true", "-PpublishCurseforge=true");
    }

    @Test
    void runAllGameTestsLeavesOutTheFabricDevelopmentRunWithFabricServerGameTestsOff() throws IOException {
        writeFixture("both", """
                multiLoaderModConventions {
                    fabricServerGameTests = false
                }
                """);

        assertEquals(
                List.of(":neoforge:runGameTest", ":fabric:runProductionClientGameTest",
                        ":neoforge:runProductionServerGameTest"),
                plannedGameTestRuns()
        );
    }

    @Test
    void integrationGameTestSuitesLoadTheirExtraModsOnlyInTheirOwnRunsAndStayOutOfTheOrdinaryBuild() throws Exception {
        String extraModRepository = cloneExtraModFixture();
        Path maven = projectDir.resolve("maven");
        for (String artifact : new String[] {"fabric-only", "neoforge-only"}) {
            writeMavenJar(maven, artifact);
        }
        writeFixture("server", """
                multiLoaderModConventions {
                    fabricClientGameTests = false
                    integrationGameTests {
                        compat {
                            filter = 'fixturemod:compat_*'
                            fabricMods.add('example:fabric-only:1.0')
                            neoForgeMods.add('example:neoforge-only:1.0')
                            gitMod('%s', '%s')
                        }
                    }
                }

                tasks.register('verifyIntegrationGameTests') {
                    dependsOn ':fabric:compatGameTestJar', ':neoforge:compatGameTestJar'
                    doLast {
                        def names = { files -> files.collect { it.name } }
                        def loaders = [
                                fabric  : [extra: 'fabric-only-1.0.jar', other: 'neoforge-only-1.0.jar', git: 'extramod-1.0.0.jar',
                                           suite: 'fixturemod-1.2.3-compat-gametest.jar', productionMods: 'mods'],
                                neoforge: [extra: 'neoforge-only-1.0.jar', other: 'fabric-only-1.0.jar', git: 'extramod-neoforge-1.0.0.jar',
                                           suite: 'fixturemod-neoforge-1.2.3-compat-gametest.jar', productionMods: 'runtimeMods'],
                        ]
                        def isExtra = { String name -> name.contains('-only-') || name.startsWith('extramod') || name.contains('-compat-') }
                        loaders.each { path, expected ->
                            def loader = project(':' + path)
                            def compat = loader.sourceSets.compat
                            assert compat.java.srcDirs.contains(file('common/src/compat/java'))
                            assert compat.java.srcDirs.contains(loader.file('src/compat/java'))
                            def suiteRuntime = names(compat.runtimeClasspath.files)
                            assert suiteRuntime.containsAll([expected.extra, expected.git, expected.suite])
                            assert !suiteRuntime.contains(expected.other)
                            assert !names(loader.sourceSets.gametest.runtimeClasspath.files).any(isExtra)
                            assert !names(loader.sourceSets.gametest.compileClasspath.files).any(isExtra)
                            assert !loader.sourceSets.gametest.runtimeClasspath.files.any { compat.output.classesDirs.contains(it) }
                            assert loader.tasks.checkstyleCompat.classpath.isEmpty()
                            def productionMods = names(loader.tasks.runProductionCompatGameTest."${expected.productionMods}".files)
                            assert productionMods.containsAll([expected.extra, expected.git, expected.suite])
                            assert !names(loader.tasks.runProductionServerGameTest."${expected.productionMods}".files).any(isExtra)
                        }
                        def fabricRun = project(':fabric').loom.runs.compatGameTest
                        assert fabricRun.systemProperties.get()['fabric-api.gametest.filter'] == 'fixturemod:compat_*'
                        assert fabricRun.runDir == 'build/run/compatGameTest'
                        def neoForgeRun = project(':neoforge').loom.runs.compatGameTest
                        assert neoForgeRun.programArgs.containsAll(['--tests', 'fixturemod:compat_*'])
                        assert project(':fabric').tasks.runProductionCompatGameTest.jvmArgs.get()
                                .contains('-Dfabric-api.gametest.filter=fixturemod:compat_*')
                        assert project(':neoforge').tasks.runProductionCompatGameTest.programArgs.get() == ['--tests', 'fixturemod:compat_*']
                    }
                }
                """.formatted(extraModRepository, EXTRA_MOD_COMMIT));
        for (String loader : new String[] {"fabric", "neoforge"}) {
            write(loader + "/build.gradle", """
                    repositories {
                        exclusiveContent {
                            forRepository { maven { url = uri('%s') } }
                            filter { includeGroup('example') }
                        }
                        // The GameTest runtime of the version under test, which Maven Central may not have yet.
                        exclusiveContent {
                            forRepository { maven { url = uri('%s') } }
                            filter { includeModule('io.github.brainage04', 'minecraftmodconventions') }
                        }
                    }
                    """.formatted(maven.toUri(), Path.of(System.getProperty("pluginTestRepository")).toUri()));
            write(loader + "/src/compat/java/fixture/" + loader + "/LoaderCompat.java", """
                    package fixture.%s;

                    final class LoaderCompat {
                        // Compiles only against this loader's JAR of the Git mod.
                        static final Class<?> EXTRA = extramod.%s.Extra.class;
                    }
                    """.formatted(loader, loader));
        }
        write("common/src/gametest/java/fixture/SharedGameTests.java", """
                package fixture;

                public final class SharedGameTests {
                }
                """);
        write("common/src/compat/java/fixture/CompatGameTests.java", """
                package fixture;

                final class CompatGameTests {
                    // Suites compile against the ordinary GameTest sources.
                    static final Class<?> SHARED = SharedGameTests.class;
                }
                """);

        List<String> ordinaryBuild = runGradle("build", "--dry-run").getOutput().lines().map(line -> line.split(" ")[0]).toList();
        assertTrue(ordinaryBuild.contains(":fabric:checkstyleCompat"), String.join("\n", ordinaryBuild));
        assertFalse(ordinaryBuild.stream().anyMatch(task -> task.contains("GitMod") || task.contains("compileCompat")
                || task.contains("CompatGameTest")), String.join("\n", ordinaryBuild));
        assertEquals(
                List.of(":fabric:runGameTest", ":neoforge:runGameTest", ":fabric:runCompatGameTest",
                        ":neoforge:runCompatGameTest", ":fabric:runProductionServerGameTest",
                        ":neoforge:runProductionServerGameTest", ":fabric:runProductionCompatGameTest",
                        ":neoforge:runProductionCompatGameTest"),
                plannedGameTestRuns()
        );

        BuildResult result = runGradle(":fabric:compatGameTestJar", ":neoforge:compatGameTestJar",
                "verifyIntegrationGameTests");

        String buildGitMod = ":buildGitModExtramod" + EXTRA_MOD_COMMIT.substring(0, 7);
        assertEquals(TaskOutcome.SUCCESS, result.task(buildGitMod).getOutcome());
        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyIntegrationGameTests").getOutcome());
        assertFalse(Files.exists(projectDir.resolve(".gradle/minecraftmodconventions/git-mods")));
        for (String loader : new String[] {"fabric", "neoforge"}) {
            String suffix = loader.equals("fabric") ? "" : "-neoforge";
            assertTrue(Files.isRegularFile(projectDir.resolve(
                    loader + "/build/libs/fixturemod" + suffix + "-1.2.3-compat-gametest.jar")));
        }
        BuildResult again = runGradle(":fabric:compileCompatJava");
        assertEquals(TaskOutcome.SUCCESS, again.task(buildGitMod).getOutcome());
        assertEquals(TaskOutcome.UP_TO_DATE, again.task(":fabric:compileCompatJava").getOutcome());
    }

    /**
     * A bare clone of {@code extramod.bundle}: one commit of a stand-in multi-loader mod whose {@code gradlew} records
     * its arguments and compiles {@code extramod.fabric.Extra} into {@code build/libs/extramod-1.0.0.jar} and
     * {@code extramod.neoforge.Extra} into {@code build/libs/extramod-neoforge-1.0.0.jar}.
     */
    private String cloneExtraModFixture() throws Exception {
        Path bundle = projectDir.resolve("extramod.bundle");
        try (InputStream input = getClass().getResourceAsStream("/extramod.bundle")) {
            Files.copy(input, bundle);
        }
        Path repository = projectDir.resolve("extramod.git");
        Process clone = new ProcessBuilder("git", "clone", "--quiet", "--bare", bundle.toString(), repository.toString())
                .inheritIO()
                .start();
        assertEquals(0, clone.waitFor());
        return repository.toUri().toString();
    }

    /**
     * A stub of the published runtime helper jar. The recorder plugin adds it to the GameTest source
     * set, so resolving a classpath that carries the GameTest one needs the artifact to exist; the
     * fixture's repositories have the plugins under test, not the helper.
     */
    private void writeRuntimeHelperStub(Path repository) throws IOException {
        Path directory = repository.resolve("io/github/brainage04/minecraftmodconventions/" + VERSION);
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("minecraftmodconventions-" + VERSION + ".pom"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>io.github.brainage04</groupId>
                  <artifactId>minecraftmodconventions</artifactId>
                  <version>%s</version>
                </project>
                """.formatted(VERSION));
        try (JarOutputStream jar = new JarOutputStream(
                Files.newOutputStream(directory.resolve("minecraftmodconventions-" + VERSION + ".jar")))) {
            jar.putNextEntry(new JarEntry("META-INF/minecraftmodconventions.txt"));
            jar.closeEntry();
        }
    }

    private static void writeMavenJar(Path repository, String artifact) throws IOException {
        Path directory = repository.resolve("example/" + artifact + "/1.0");
        Files.createDirectories(directory);
        Files.writeString(directory.resolve(artifact + "-1.0.pom"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>example</groupId>
                  <artifactId>%s</artifactId>
                  <version>1.0</version>
                </project>
                """.formatted(artifact));
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(directory.resolve(artifact + "-1.0.jar")))) {
            jar.putNextEntry(new JarEntry("META-INF/" + artifact + ".txt"));
            jar.closeEntry();
        }
    }

    private void writeNeoForgeMod() throws IOException {
        writeNeoForgeModFiles();
        writeNeoForgeGameTests();
    }

    private void writeNeoForgeModFiles() throws IOException {
        write("neoforge/src/main/resources/META-INF/neoforge.mods.toml", """
                modLoader = "javafml"
                loaderVersion = "[1,)"
                license = "MIT"

                [[mods]]
                modId = "fixturemod"
                version = "${version}"
                displayName = "Fixture Mod"
                """);
        write("neoforge/src/main/java/fixture/FixtureMod.java", """
                package fixture;

                import net.neoforged.fml.common.Mod;

                @Mod("fixturemod")
                public final class FixtureMod {
                }
                """);
    }

    private void writeNeoForgeGameTests() throws IOException {
        write("neoforge/src/gametest/java/fixture/FixtureGameTests.java", """
                package fixture;

                import java.util.function.Consumer;
                import net.minecraft.core.registries.BuiltInRegistries;
                import net.minecraft.gametest.framework.GameTestHelper;
                import net.minecraft.resources.Identifier;
                import net.neoforged.bus.api.SubscribeEvent;
                import net.neoforged.fml.common.EventBusSubscriber;
                import net.neoforged.neoforge.registries.RegisterEvent;

                @EventBusSubscriber(modid = "fixturemod")
                public final class FixtureGameTests {
                    @SubscribeEvent
                    public static void register(RegisterEvent event) {
                        register(event, "passes", GameTestHelper::succeed);
                        register(event, "fails", helper -> helper.fail("deliberately broken"));
                    }

                    private static void register(RegisterEvent event, String name, Consumer<GameTestHelper> test) {
                        event.register(BuiltInRegistries.TEST_FUNCTION.key(),
                                Identifier.fromNamespaceAndPath("fixturemod", name), () -> test);
                    }
                }
                """);
        for (String name : new String[] {"passes", "fails"}) {
            write("neoforge/src/gametest/resources/data/fixturemod/test_instance/" + name + ".json", """
                    {
                      "type": "minecraft:function",
                      "environment": "minecraft:default",
                      "structure": "minecraftmodconventions:empty",
                      "max_ticks": 20,
                      "function": "fixturemod:%s"
                    }
                    """.formatted(name));
        }
    }

    private void write(String path, String content) throws IOException {
        Path file = projectDir.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    /** NBT bytes of the structure's {@code size} int list: [8, 8, 8]. */
    private static final byte[] EMPTY_8X8X8_SIZE_TAG = {
            9, 0, 4, 's', 'i', 'z', 'e', 3, 0, 0, 0, 3, 0, 0, 0, 8, 0, 0, 0, 8, 0, 0, 0, 8
    };

    private static byte[] sizeTag(Path structure) throws IOException {
        byte[] nbt;
        try (InputStream input = new GZIPInputStream(Files.newInputStream(structure))) {
            nbt = input.readAllBytes();
        }
        for (int index = 0; index + EMPTY_8X8X8_SIZE_TAG.length <= nbt.length; index++) {
            if (nbt[index] == 9 && nbt[index + 1] == 0 && nbt[index + 2] == 4 && nbt[index + 3] == 's'
                    && nbt[index + 4] == 'i' && nbt[index + 5] == 'z' && nbt[index + 6] == 'e') {
                byte[] tag = new byte[EMPTY_8X8X8_SIZE_TAG.length];
                System.arraycopy(nbt, index, tag, 0, tag.length);
                return tag;
            }
        }
        return new byte[0];
    }

    /**
     * The GameTest runs {@code runAllGameTests} plans, in execution order. With {@code --parallel} the runs of
     * both loaders could start together; the plan has to keep them one at a time, development runs first.
     */
    private List<String> plannedGameTestRuns() {
        return runGradle("runAllGameTests", "--dry-run", "--parallel").getOutput().lines()
                .map(line -> line.split(" ")[0])
                .filter(path -> path.matches(":(fabric|neoforge|forge):run\\w*GameTest"))
                .toList();
    }

    private BuildResult runGradle(String... arguments) {
        return runner(arguments).build();
    }

    private GradleRunner runner(String... arguments) {
        // The published plugin is used rather than withPluginClasspath(): the test classpath also carries
        // fabric-mod-conventions' Fabric Loom, which shadows the Architectury Loom this plugin needs.
        String[] options = Arrays.copyOf(arguments, arguments.length + 1);
        options[arguments.length] = "-Dorg.gradle.jvmargs=-Xmx1g";
        return GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withArguments(options);
    }

    private void writeFixture(String modSide, String configuration) throws IOException {
        Files.writeString(projectDir.resolve("settings.gradle"), """
                pluginManagement {
                    repositories {
                        exclusiveContent {
                            forRepository { maven { url = uri('%s') } }
                            filter {
                                includeGroup('io.github.brainage04')
                                includeGroup('io.github.brainage04.multiloader-mod-conventions')
                            }
                        }
                        maven { url = 'https://maven.fabricmc.net/' }
                        maven { url = 'https://maven.architectury.dev/' }
                        maven { url = 'https://maven.neoforged.net/releases/' }
                        maven {
                            url = 'https://maven.minecraftforge.net/releases/'
                            content {
                                includeGroupAndSubgroups 'net.minecraftforge'
                                includeGroupAndSubgroups 'de.oceanlabs.mcp'
                                includeGroupAndSubgroups 'cpw.mods'
                            }
                        }
                        mavenCentral()
                        gradlePluginPortal()
                    }
                }
                rootProject.name = 'multiloader-fixture'
                include 'common', 'fabric', 'neoforge'
                """.formatted(Path.of(System.getProperty("pluginTestRepository")).toUri()));
        Files.writeString(projectDir.resolve("gradle.properties"), """
                mod_side=%s
                mod_id=fixturemod
                mod_name=Fixture Mod
                mod_version=1.2.3
                maven_group=io.github.brainage04.fixture
                archives_base_name=fixturemod
                minecraft_version=26.4.1
                loader_version=0.20.1
                fabric_api_version=0.170.1+26.4.1
                neoforge_version=26.4.1.11-beta
                minecraftmodconventions_version=%s
                java_version=25
                """.formatted(modSide, VERSION));
        Files.writeString(projectDir.resolve("build.gradle"), """
                plugins {
                    id 'io.github.brainage04.multiloader-mod-conventions' version '%s'
                }

                %s
                """.formatted(VERSION, configuration));
        for (String module : new String[] {"common", "fabric", "neoforge"}) {
            Files.createDirectories(projectDir.resolve(module));
        }
        Files.writeString(projectDir.resolve("neoforge/gradle.properties"), "loom.platform=neoforge\n");
    }
}
