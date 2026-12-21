package io.github.brainage04.minecraftmodconventions.gradle.fabric;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FabricModConventionsPluginTest {
    private static final String BASE_PLUGIN_ID = "io.github.brainage04.fabric-mod-conventions";

    @TempDir
    Path projectDir;

    @Test
    void appliesSharedDefaultsAndAdditionalResourceProperties() throws IOException {
        writeFixture("25", true, """
                plugins {
                    id '%s'
                }


                repositories {
                    maven {
                        name = 'FixtureLocal'
                        url = uri('fixture-repo')
                    }
                }


                fabricModConventions {
                    additionalFabricModJsonProperties.add('fixture_dependency_version')
                }

                tasks.register('verifyBaseConventions') {
                    dependsOn tasks.named('processResources')
                    dependsOn tasks.named('sourcesJar')
                    dependsOn tasks.named('jar')

                    doLast {
                        def repositoryUrls = repositories
                                .findAll { it.hasProperty('url') }
                                .collect { it.url.toString() }
                        assert repositoryUrls.contains('https://repo.maven.apache.org/maven2/')
                        assert repositoryUrls.contains('https://libraries.minecraft.net')
                        assert repositoryUrls.contains('https://maven.fabricmc.net/')
                        assert project.version == '1.2.3'
                        assert project.group == 'io.github.brainage04.fixturemod'
                        assert base.archivesName.get() == 'fixturemod'
                        assert loom.areEnvironmentSourceSetsSplit()
                        assert sourceSets.findByName('client') != null
                        assert loom.mods.findByName('fixturemod') != null
                        assert loom.accessWidenerPath.get().asFile.name == 'fixturemod.accesswidener'
                        assert configurations.minecraft.dependencies.any {
                            it.group == 'com.mojang' && it.name == 'minecraft' && it.version == '26.3'
                        }
                        assert configurations.implementation.dependencies.any {
                            it.group == 'net.fabricmc' && it.name == 'fabric-loader' && it.version == '0.19.5'
                        }
                        assert configurations.implementation.dependencies.any {
                            it.group == 'net.fabricmc.fabric-api' && it.name == 'fabric-api' && it.version == '0.165.0+26.3'
                        }
                        assert configurations.testImplementation.dependencies.any {
                            it.group == 'net.fabricmc' && it.name == 'fabric-loader-junit' && it.version == '0.19.5'
                        }
                        assert tasks.named('test').get().systemProperties['fabric.side'] == 'server'
                        assert java.sourceCompatibility == JavaVersion.VERSION_25
                        assert java.targetCompatibility == JavaVersion.VERSION_25
                        assert tasks.named('compileJava').get().options.release.get() == 25
                        assert tasks.named('compileJava').get().options.encoding == 'UTF-8'

                        def jarFile = tasks.named('jar').get().archiveFile.get().asFile
                        assert zipTree(jarFile).matching { include 'LICENSE_fixturemod' }.files.size() == 1
                    }
                }
                """.formatted(BASE_PLUGIN_ID));

        BuildResult result = runGradle("verifyBaseConventions");

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyBaseConventions").getOutcome());
        String expandedMetadata = Files.readString(projectDir.resolve("build/resources/main/fabric.mod.json"));
        assertTrue(expandedMetadata.contains("\"id\": \"fixturemod\""));
        assertTrue(expandedMetadata.contains("\"version\": \"1.2.3\""));
        assertTrue(expandedMetadata.contains("\"fixtureDependency\": \"9.8.7\""));
        assertFalse(expandedMetadata.contains("${"));
    }

    @Test
    void featureOptOutsPreserveConsumerConfiguration() throws IOException {
        writeFixture("24", false, """
                plugins {
                    id '%s'
                }

                version = '1.2.3'

                base {
                    archivesName = 'fixturemod'
                }

                repositories {
                    mavenCentral()
                    maven {
                        name = 'ManualMinecraft'
                        url = 'https://libraries.minecraft.net'
                    }
                    maven {
                        name = 'ManualFabric'
                        url = 'https://maven.fabricmc.net/'
                    }
                }

                dependencies {
                    minecraft 'com.mojang:minecraft:26.3'
                    implementation 'net.fabricmc:fabric-loader:0.19.5'
                }

                fabricModConventions {
                    repositoriesEnabled = false
                    javaEnabled = false
                    sourcesJarEnabled = false
                    resourceExpansionEnabled = false
                    licenseJarEnabled = false
                }

                java {
                    sourceCompatibility = JavaVersion.VERSION_25
                    targetCompatibility = JavaVersion.VERSION_25
                }

                tasks.withType(JavaCompile).configureEach {
                    options.release = 25
                }

                tasks.register('verifyOptOuts') {
                    dependsOn tasks.named('processResources')
                    dependsOn tasks.named('jar')

                    doLast {
                        assert repositories.findByName('MinecraftLibraries') == null
                        assert java.sourceCompatibility == JavaVersion.VERSION_25
                        assert java.targetCompatibility == JavaVersion.VERSION_25
                        assert tasks.named('compileJava').get().options.release.get() == 25
                        assert tasks.findByName('sourcesJar') == null

                        def jarFile = tasks.named('jar').get().archiveFile.get().asFile
                        assert zipTree(jarFile).matching { include 'LICENSE_fixturemod' }.files.isEmpty()
                    }
                }
                """.formatted(BASE_PLUGIN_ID));

        BuildResult result = runGradle("verifyOptOuts");

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyOptOuts").getOutcome());
        String metadata = Files.readString(projectDir.resolve("build/resources/main/fabric.mod.json"));
        assertTrue(metadata.contains("${mod_id}"));
        assertTrue(metadata.contains("${fixture_dependency_version}"));
    }

    @Test
    void rejectsUnknownModSide() throws IOException {
        writeFixture("25", false, """
                plugins {
                    id '%s'
                }
                """.formatted(BASE_PLUGIN_ID));
        Path properties = projectDir.resolve("gradle.properties");
        Files.writeString(properties, Files.readString(properties).replace("mod_side=both", "mod_side=desktop"));

        BuildResult result = GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withPluginClasspath()
                .withArguments("help")
                .buildAndFail();

        assertTrue(result.getOutput().contains(
                "Project property 'mod_side' must be one of both, client, or server, but was 'desktop'."
        ));
    }

    @Test
    void vanillaIdentityCheckWarnsAboutTheAutoSleepGateAndPassesDataDrivenOrOptedOutCode() throws IOException {
        writeFixture("25", false, """
                plugins {
                    id '%s'
                }

                tasks.register('verifyVanillaIdentityWiring') {
                    doLast {
                        assert tasks.check.taskDependencies.getDependencies(tasks.check)*.name.contains('checkVanillaIdentity')
                    }
                }
                """.formatted(BASE_PLUGIN_ID));
        Path gameTest = projectDir.resolve("src/gametest/java/example/NetherBedGameTest.java");
        Files.createDirectories(gameTest.getParent());
        Files.writeString(gameTest, """
                package example;
                final class NetherBedGameTest {
                    static boolean nether(net.minecraft.world.level.Level level) {
                        return level.dimension() == net.minecraft.world.level.Level.NETHER;
                    }
                }
                """);
        Path sleeper = projectDir.resolve("src/client/java/example/AutoSleeper.java");
        Files.createDirectories(sleeper.getParent());
        Path report = projectDir.resolve("build/reports/vanilla-identity.txt");
        String gate = """
                package example;
                import net.minecraft.world.level.Level;
                final class AutoSleeper {
                    static void tick(Level level) {
                %s
                    }
                }
                """;
        String hit = "src/client/java/example/AutoSleeper.java:6: if (level.dimension() != Level.OVERWORLD) return;";

        Files.writeString(sleeper, gate.formatted("""
                        // Beds explode in the Nether and the End.
                        if (level.dimension() != Level.OVERWORLD) return;"""));
        BuildResult warned = runGradle("checkVanillaIdentity", "verifyVanillaIdentityWiring");
        String output = warned.getOutput();
        assertEquals(TaskOutcome.SUCCESS, warned.task(":checkVanillaIdentity").getOutcome(), output);
        assertEquals(TaskOutcome.SUCCESS, warned.task(":verifyVanillaIdentityWiring").getOutcome(), output);
        assertTrue(output.contains(hit), output);
        assertTrue(output.contains("EnvironmentAttributes.BED_RULE"), output);
        assertTrue(output.contains("EnvironmentAttribute.isSyncable()"), output);
        assertTrue(output.contains("place"), output);
        assertFalse(output.contains("NetherBedGameTest"), output);
        assertTrue(Files.readString(report).contains(hit), Files.readString(report));

        Files.writeString(sleeper, gate.formatted("""
                        if (level.environmentAttributes().getValue(EnvironmentAttributes.BED_RULE, pos).explodes()) return;"""));
        BuildResult dataDriven = runGradle("checkVanillaIdentity");
        assertEquals(TaskOutcome.SUCCESS, dataDriven.task(":checkVanillaIdentity").getOutcome(), dataDriven.getOutput());
        assertFalse(dataDriven.getOutput().contains("AutoSleeper.java"), dataDriven.getOutput());
        assertEquals("", Files.readString(report));

        Files.writeString(sleeper, gate.formatted("""
                        // vanilla-identity: BED_RULE is not synced to the client, so a client-only mod falls back to vanilla
                        if (level.dimension() != Level.OVERWORLD) return;"""));
        BuildResult optedOut = runGradle("checkVanillaIdentity");
        assertEquals(TaskOutcome.SUCCESS, optedOut.task(":checkVanillaIdentity").getOutcome(), optedOut.getOutput());
        assertFalse(optedOut.getOutput().contains("AutoSleeper.java"), optedOut.getOutput());

        Files.writeString(sleeper, gate.formatted("""
                        // vanilla-identity:
                        if (level.dimension() != Level.OVERWORLD) return;"""));
        BuildResult reasonless = runGradle("checkVanillaIdentity");
        String reasonlessOutput = reasonless.getOutput();
        assertEquals(TaskOutcome.SUCCESS, reasonless.task(":checkVanillaIdentity").getOutcome(), reasonlessOutput);
        assertTrue(reasonlessOutput.contains("needs a reason"), reasonlessOutput);
        assertTrue(reasonlessOutput.contains(hit), reasonlessOutput);
    }

    @Test
    void vanillaTagAndWorldHeightChecksWarnAboutComparisonsAndPassPlacedBlocks() throws IOException {
        writeFixture("25", false, """
                plugins {
                    id '%s'
                }

                tasks.register('verifyQualityChecks') {
                    doLast {
                        ['checkVanillaIdentity', 'checkVanillaTagIdentities', 'checkWorldHeight'].each { name ->
                            assert tasks.check.taskDependencies.getDependencies(tasks.check)*.name.contains(name)
                        }
                    }
                }
                """.formatted(BASE_PLUGIN_ID));
        write("src/client/java/example/BedCheck.java", """
                package example;
                import net.minecraft.world.item.Item;
                import net.minecraft.world.item.Items;
                import net.minecraft.world.level.block.Blocks;
                final class BedCheck {
                    static boolean beds(Object block) {
                        return block == Blocks.RED_BED;
                    }

                    static boolean swords(Item item) {
                        return item == Items.DIAMOND_SWORD;
                    }
                }
                """);
        write("src/client/java/example/PlacedBed.java", """
                package example;
                import net.minecraft.core.BlockPos;
                import net.minecraft.world.level.Level;
                import net.minecraft.world.level.block.Blocks;
                final class PlacedBed {
                    static void place(Level level, BlockPos pos) {
                        level.setBlock(pos, Blocks.RED_BED.defaultBlockState(), 3);
                    }
                }
                """);
        write("src/main/java/example/TopOfWorld.java", """
                package example;
                import net.minecraft.core.BlockPos;
                final class TopOfWorld {
                    static boolean outside(int y, int x, int z) {
                        if (y < -64) return true;
                        return new BlockPos(x, 320, z).getY() > 0;
                    }

                    static int width() {
                        return 256;
                    }
                }
                """);

        BuildResult result = runGradle("checkVanillaTagIdentities", "checkWorldHeight", "verifyQualityChecks");

        String output = result.getOutput();
        assertEquals(TaskOutcome.SUCCESS, result.task(":checkVanillaTagIdentities").getOutcome(), output);
        assertEquals(TaskOutcome.SUCCESS, result.task(":checkWorldHeight").getOutcome(), output);
        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyQualityChecks").getOutcome(), output);
        assertTrue(output.contains("src/client/java/example/BedCheck.java:7: return block == Blocks.RED_BED;"), output);
        assertTrue(output.contains("src/client/java/example/BedCheck.java:11: return item == Items.DIAMOND_SWORD;"),
                output);
        assertTrue(output.contains("block tag #minecraft:beds"), output);
        assertFalse(output.contains("PlacedBed"), output);
        assertTrue(output.contains("if (y < -64) return true;"), output);
        assertTrue(output.contains("new BlockPos(x, 320, z)"), output);
        assertFalse(output.contains("return 256;"), output);
        String tagsReport = Files.readString(projectDir.resolve("build/reports/vanilla-tag-identities.txt"));
        assertTrue(tagsReport.contains("BedCheck.java:7"), tagsReport);
        assertTrue(tagsReport.contains("block tag #minecraft:beds"), tagsReport);
        assertTrue(tagsReport.contains("BedCheck.java:11"), tagsReport);
        assertTrue(tagsReport.contains("item tag #minecraft:swords"), tagsReport);
        assertFalse(tagsReport.contains("PlacedBed"), tagsReport);
        String heightReport = Files.readString(projectDir.resolve("build/reports/world-height.txt"));
        assertTrue(heightReport.contains("if (y < -64) return true;"), heightReport);
        assertTrue(heightReport.contains("new BlockPos(x, 320, z)"), heightReport);
        assertFalse(heightReport.contains("return 256;"), heightReport);
    }

    @Test
    void deprecatedGameTestApiCheckFailsOnAMockPlayerAndUnreasonedSuppressions() throws IOException {
        writeFixture("25", false, """
                plugins {
                    id '%s'
                }

                tasks.register('verifyDeprecatedGameTestApiWiring') {
                    doLast {
                        assert tasks.check.taskDependencies.getDependencies(tasks.check)*.name.contains('checkDeprecatedGameTestApis')
                    }
                }
                """.formatted(BASE_PLUGIN_ID));
        Path gameTest = projectDir.resolve("src/main/java/example/MockPlayerGameTest.java");
        Files.createDirectories(gameTest.getParent());
        Files.writeString(gameTest, """
                package example;
                import net.minecraft.gametest.framework.GameTestHelper;
                import net.minecraft.server.level.ServerPlayer;
                final class MockPlayerGameTest {
                    static ServerPlayer player(GameTestHelper helper) {
                        return helper.makeMockServerPlayerInLevel();
                    }
                }
                """);

        BuildResult failed = runGradleAndFail("checkDeprecatedGameTestApis");
        String output = failed.getOutput();
        assertEquals(TaskOutcome.FAILED, failed.task(":checkDeprecatedGameTestApis").getOutcome(), output);
        assertTrue(output.contains("src/main/java/example/MockPlayerGameTest.java:6"), output);
        assertTrue(output.contains("GameTestHelper#makeMockServerPlayer(GameType)"), output);

        Files.writeString(gameTest, """
                package example;
                import net.minecraft.gametest.framework.GameTestHelper;
                import net.minecraft.server.level.ServerPlayer;
                import net.minecraft.world.level.GameType;
                final class MockPlayerGameTest {
                    static ServerPlayer player(GameTestHelper helper) {
                        return helper.makeMockServerPlayer(GameType.CREATIVE);
                    }
                }
                """);
        BuildResult passed = runGradle("checkDeprecatedGameTestApis", "verifyDeprecatedGameTestApiWiring");
        assertEquals(
                TaskOutcome.SUCCESS, passed.task(":checkDeprecatedGameTestApis").getOutcome(), passed.getOutput());
        assertEquals(
                TaskOutcome.SUCCESS, passed.task(":verifyDeprecatedGameTestApiWiring").getOutcome(), passed.getOutput());

        // javac cannot see a call under @SuppressWarnings("removal"), so the check bans the suppression too.
        Files.writeString(gameTest, """
                package example;
                final class MockPlayerGameTest {
                    @SuppressWarnings("removal")
                    static void legacy() {
                    }
                }
                """);
        BuildResult suppressed = runGradleAndFail("checkDeprecatedGameTestApis");
        String suppressionOutput = suppressed.getOutput();
        assertTrue(suppressionOutput.contains("SuppressWarnings(\"removal\")"), suppressionOutput);
        assertTrue(suppressionOutput.contains("deprecated-api: <reason>"), suppressionOutput);

        Files.writeString(gameTest, """
                package example;
                final class MockPlayerGameTest {
                    // deprecated-api: the mock player must be in the player list for this test
                    @SuppressWarnings("removal")
                    static void legacy() {
                    }
                }
                """);
        BuildResult reasoned = runGradle("checkDeprecatedGameTestApis");
        assertEquals(
                TaskOutcome.SUCCESS, reasoned.task(":checkDeprecatedGameTestApis").getOutcome(), reasoned.getOutput());

        // The full opt-out skips the check too, so an upgrade can turn it off with the rest of the policy.
        Files.writeString(gameTest, """
                package example;
                import net.minecraft.gametest.framework.GameTestHelper;
                import net.minecraft.server.level.ServerPlayer;
                final class MockPlayerGameTest {
                    static ServerPlayer player(GameTestHelper helper) {
                        return helper.makeMockServerPlayerInLevel();
                    }
                }
                """);
        BuildResult optedOut = runGradle("checkDeprecatedGameTestApis", "-PstrictQuality=false");
        assertEquals(
                TaskOutcome.SKIPPED,
                optedOut.task(":checkDeprecatedGameTestApis").getOutcome(),
                optedOut.getOutput());
    }

    @Test
    void filmSettingsCheckRejectsAnUndeclaredRecordingWriteUnderStrictQuality() throws IOException {
        writeFixture("25", false, """
                plugins {
                    id '%s'
                }
                sourceSets.maybeCreate('recording')
                tasks.register('verifyFilmSettingsWiring') {
                    doLast {
                        assert tasks.check.taskDependencies.getDependencies(tasks.check)*.name.contains('checkFilmSettings')
                    }
                }
                """.formatted(BASE_PLUGIN_ID));
        String gallery = "src/recording/java/example/Gallery.java";
        write(gallery, """
                package example;
                final class Gallery {
                    void stage() {
                        command(server, "time pause");
                    }
                }
                """);
        BuildResult failed = runGradleAndFail("checkFilmSettings");
        assertEquals(TaskOutcome.FAILED, failed.task(":checkFilmSettings").getOutcome(), failed.getOutput());
        assertTrue(failed.getOutput().contains(gallery + ":4: timeOfDay:"), failed.getOutput());

        BuildResult optedOut = runGradle("checkFilmSettings", "verifyFilmSettingsWiring", "-PstrictQuality=false");
        assertEquals(TaskOutcome.SKIPPED, optedOut.task(":checkFilmSettings").getOutcome(), optedOut.getOutput());
        assertEquals(TaskOutcome.SUCCESS, optedOut.task(":verifyFilmSettingsWiring").getOutcome(), optedOut.getOutput());
    }

    @Test
    void sideImportsCheckFailsOnClientCodeInMainAndPassesTheClientSourceSet() throws IOException {
        writeFixture("25", false, """
                plugins {
                    id '%s'
                }

                tasks.register('verifySideImportsWiring') {
                    doLast {
                        assert tasks.check.taskDependencies.getDependencies(tasks.check)*.name.contains('checkSideImports')
                    }
                }
                """.formatted(BASE_PLUGIN_ID));
        // Held: the split client source set, a client package in main, and a mixin that main's config loads on the client.
        write("src/client/java/example/FixtureClient.java", """
                package example;
                import net.minecraft.client.Minecraft;
                final class FixtureClient {
                    Minecraft minecraft;
                }
                """);
        write("src/main/java/io/github/brainage04/fixturemod/client/ClientHelper.java", """
                package io.github.brainage04.fixturemod.client;
                import com.mojang.blaze3d.vertex.PoseStack;
                final class ClientHelper {
                    PoseStack stack;
                }
                """);
        write("src/main/java/example/mixin/ScreenMixin.java", """
                package example.mixin;
                import net.minecraft.client.gui.screens.Screen;
                abstract class ScreenMixin {
                    Screen screen;
                }
                """);
        write("src/main/resources/fixturemod.mixins.json", """
                {"package": "example.mixin", "mixins": [], "client": ["ScreenMixin"]}
                """);
        // Broken: server-loaded code that names client code.
        write("src/main/java/example/ServerEntrypoint.java", """
                package example;
                import io.github.brainage04.fixturemod.client.ClientHelper;
                final class ServerEntrypoint {
                    Object minecraft() {
                        return net.minecraft.client.Minecraft.getInstance();
                    }
                }
                """);

        BuildResult failed = runGradleAndFail("checkSideImports");

        String output = failed.getOutput();
        assertEquals(TaskOutcome.FAILED, failed.task(":checkSideImports").getOutcome(), output);
        assertTrue(output.contains("src/main/java/example/ServerEntrypoint.java:2: "
                + "import io.github.brainage04.fixturemod.client.ClientHelper;"), output);
        assertTrue(output.contains("src/main/java/example/ServerEntrypoint.java:5: "
                + "return net.minecraft.client.Minecraft.getInstance();"), output);
        assertTrue(output.contains("Move each reported class into client code"), output);
        assertFalse(output.contains("FixtureClient"), output);
        assertFalse(output.contains("ClientHelper.java"), output);
        assertFalse(output.contains("ScreenMixin.java"), output);

        write("src/main/java/example/ServerEntrypoint.java", """
                package example;
                final class ServerEntrypoint {
                }
                """);
        BuildResult held = runGradle("checkSideImports", "verifySideImportsWiring");
        assertEquals(TaskOutcome.SUCCESS, held.task(":checkSideImports").getOutcome(), held.getOutput());
        assertEquals(TaskOutcome.SUCCESS, held.task(":verifySideImportsWiring").getOutcome(), held.getOutput());

        // A mod that is client code from end to end, and the strict switch, skip the check.
        write("src/main/java/example/ServerEntrypoint.java", """
                package example;
                import net.minecraft.client.Minecraft;
                final class ServerEntrypoint {
                    Minecraft minecraft;
                }
                """);
        BuildResult clientMod = runGradle("checkSideImports", "-Pmod_side=client");
        assertEquals(TaskOutcome.SKIPPED, clientMod.task(":checkSideImports").getOutcome(), clientMod.getOutput());
        BuildResult optedOut = runGradle("checkSideImports", "-PstrictQuality=false");
        assertEquals(TaskOutcome.SKIPPED, optedOut.task(":checkSideImports").getOutcome(), optedOut.getOutput());
    }

    @Test
    void codeConventionsCheckFailsOnAMixinMemberAnExtensionMethodAndAnId() throws IOException {
        writeFixture("25", false, """
                plugins {
                    id '%s'
                }

                tasks.register('verifyCodeConventionsWiring') {
                    doLast {
                        assert tasks.check.taskDependencies.getDependencies(tasks.check)*.name.contains('checkCodeConventions')
                    }
                }
                """.formatted(BASE_PLUGIN_ID));
        // Held: a mixin member that is @Unique and prefixed with the mod id, a callback named target$purpose, a
        // shadowed member, an extension method with the prefix, and lowercase-underscore ids.
        write("src/main/java/example/mixin/PlayerMixin.java", """
                package example.mixin;
                @Mixin(Player.class)
                abstract class PlayerMixin {
                    @Unique private int fixturemod$ticks;
                    @Shadow public abstract int getTicks();
                    @Inject(method = "tick", at = @At("HEAD"))
                    private void tick$head(CallbackInfo ci) {
                        this.fixturemod$ticks++;
                    }
                }
                """);
        write("src/main/java/example/PlayerExtension.java", """
                package example;
                interface PlayerExtension {
                    int fixturemod$ticks();
                }
                """);
        write("src/main/java/example/Ids.java", """
                package example;
                final class Ids {
                    Object id() { return Identifier.fromNamespaceAndPath("fixture-mod", "advance_time"); }
                }
                """);

        BuildResult held = runGradle("checkCodeConventions", "verifyCodeConventionsWiring");
        assertEquals(TaskOutcome.SUCCESS, held.task(":checkCodeConventions").getOutcome(), held.getOutput());
        assertEquals(TaskOutcome.SUCCESS, held.task(":verifyCodeConventionsWiring").getOutcome(), held.getOutput());

        // Boxed numbers in a collection only ever warn.
        write("src/main/java/example/Boxed.java", """
                package example;
                final class Boxed {
                    java.util.List<Integer> values;
                }
                """);
        BuildResult hint = runGradle("checkCodeConventions");
        assertEquals(TaskOutcome.SUCCESS, hint.task(":checkCodeConventions").getOutcome(), hint.getOutput());
        assertTrue(hint.getOutput().contains("List of boxed Integer is a Fastutil candidate"), hint.getOutput());

        // A mixin member without the prefix fails.
        write("src/main/java/example/mixin/PlayerMixin.java", """
                package example.mixin;
                @Mixin(Player.class)
                abstract class PlayerMixin {
                    private int ticks;
                }
                """);
        BuildResult unprefixed = runGradleAndFail("checkCodeConventions");
        assertEquals(TaskOutcome.FAILED, unprefixed.task(":checkCodeConventions").getOutcome(), unprefixed.getOutput());
        assertTrue(unprefixed.getOutput().contains("PlayerMixin.java:4: [MIXIN_MEMBER]"), unprefixed.getOutput());
        assertTrue(unprefixed.getOutput().contains("needs `@Unique` and the `fixturemod$` prefix"),
                unprefixed.getOutput());

        // An extension method without the prefix, and an id with a capital, fail.
        write("src/main/java/example/mixin/PlayerMixin.java", "package example.mixin;\nfinal class PlayerMixin {}\n");
        write("src/main/java/example/PlayerExtension.java", """
                package example;
                interface PlayerExtension {
                    int ticks();
                }
                """);
        BuildResult extension = runGradleAndFail("checkCodeConventions");
        assertEquals(TaskOutcome.FAILED, extension.task(":checkCodeConventions").getOutcome(), extension.getOutput());
        assertTrue(extension.getOutput().contains("PlayerExtension.java:3: [EXTENSION_MEMBER]"), extension.getOutput());
        write("src/main/java/example/PlayerExtension.java", "package example;\ninterface PlayerExtension {}\n");
        write("src/main/java/example/Ids.java", """
                package example;
                final class Ids {
                    Object id() { return Identifier.fromNamespaceAndPath("fixture-mod", "AdvanceTime"); }
                }
                """);
        BuildResult id = runGradleAndFail("checkCodeConventions");
        assertTrue(id.getOutput().contains("Ids.java:3: [STRING_ID]"), id.getOutput());

        BuildResult optedOut = runGradle("checkCodeConventions", "-PstrictQuality=false");
        assertEquals(TaskOutcome.SKIPPED, optedOut.task(":checkCodeConventions").getOutcome(), optedOut.getOutput());
    }

    @Test
    void recipeAdvancementsCheckFailsOnMissingUnlockOrProgressionAndPassesWhenBothExist() throws IOException {
        writeFixture("25", false, """
                plugins {
                    id '%s'
                }

                tasks.register('verifyRecipeAdvancementsWiring') {
                    doLast {
                        assert tasks.check.taskDependencies.getDependencies(tasks.check)*.name.contains('checkRecipeAdvancements')
                    }
                }
                """.formatted(BASE_PLUGIN_ID));
        write("src/main/resources/data/fixturemod/worldgen/density_function/zero.json", "0.0");
        write("src/main/resources/data/fixturemod/recipe/skates.json", """
                {
                  "type": "minecraft:crafting_shaped",
                  "pattern": ["# ", "ii"],
                  "key": {
                    "#": "minecraft:leather_boots",
                    "i": "fixturemod:blades"
                  },
                  "result": {"id": "fixturemod:skates"}
                }
                """);

        BuildResult missingUnlock = runGradleAndFail("checkRecipeAdvancements");
        assertEquals(TaskOutcome.FAILED, missingUnlock.task(":checkRecipeAdvancements").getOutcome(),
                missingUnlock.getOutput());
        assertTrue(missingUnlock.getOutput().contains("no recipe-unlock advancement"), missingUnlock.getOutput());

        write("src/main/resources/data/fixturemod/advancement/recipes/skates.json", """
                {
                  "parent": "minecraft:recipes/root",
                  "criteria": {
                    "has_leather_boots": {
                      "trigger": "minecraft:inventory_changed",
                      "conditions": {"items": [{"items": "minecraft:leather_boots"}]}
                    },
                    "has_the_recipe": {
                      "trigger": "minecraft:recipe_unlocked",
                      "conditions": {"recipes": "fixturemod:skates"}
                    }
                  },
                  "requirements": [["has_the_recipe", "has_leather_boots"]],
                  "rewards": {"recipes": ["fixturemod:skates"]}
                }
                """);
        BuildResult incompleteIngredients = runGradleAndFail("checkRecipeAdvancements");
        assertTrue(incompleteIngredients.getOutput().contains("every ingredient"),
                incompleteIngredients.getOutput());

        write("src/main/resources/data/fixturemod/advancement/recipes/skates.json", """
                {
                  "parent": "minecraft:recipes/root",
                  "criteria": {
                    "has_blades": {
                      "trigger": "minecraft:inventory_changed",
                      "conditions": {"items": [{"items": "fixturemod:blades"}]}
                    },
                    "has_leather_boots": {
                      "trigger": "minecraft:inventory_changed",
                      "conditions": {"items": [{"items": "minecraft:leather_boots"}]}
                    },
                    "has_the_recipe": {
                      "trigger": "minecraft:recipe_unlocked",
                      "conditions": {"recipes": "fixturemod:skates"}
                    }
                  },
                  "requirements": [["has_the_recipe", "has_leather_boots"], ["has_the_recipe", "has_blades"]],
                  "rewards": {"recipes": ["fixturemod:skates"]}
                }
                """);
        BuildResult missingProgression = runGradleAndFail("checkRecipeAdvancements");
        assertTrue(missingProgression.getOutput().contains("no visible progression advancement"),
                missingProgression.getOutput());

        write("src/main/resources/data/fixturemod/advancement/root.json", """
                {
                  "display": {
                    "icon": {"id": "fixturemod:skates"},
                    "title": "Skates",
                    "description": "Craft skates",
                    "hidden": true
                  },
                  "criteria": {
                    "got_skates": {
                      "trigger": "minecraft:inventory_changed",
                      "conditions": {"items": [{"items": "fixturemod:skates"}]}
                    }
                  },
                  "requirements": [["got_skates"]]
                }
                """);
        BuildResult hiddenProgression = runGradleAndFail("checkRecipeAdvancements");
        assertTrue(hiddenProgression.getOutput().contains("no visible progression advancement"),
                hiddenProgression.getOutput());

        write("src/main/resources/data/fixturemod/advancement/root.json", """
                {
                  "display": {
                    "icon": {"id": "fixturemod:skates"},
                    "title": "Skates",
                    "description": "Craft skates"
                  },
                  "criteria": {
                    "got_skates": {
                      "trigger": "minecraft:inventory_changed",
                      "conditions": {"items": [{"items": "fixturemod:skates"}]}
                    }
                  },
                  "requirements": [["got_skates"]]
                }
                """);
        BuildResult passed = runGradle("checkRecipeAdvancements", "verifyRecipeAdvancementsWiring");
        assertEquals(TaskOutcome.SUCCESS, passed.task(":checkRecipeAdvancements").getOutcome(),
                passed.getOutput());
        assertEquals(TaskOutcome.SUCCESS, passed.task(":verifyRecipeAdvancementsWiring").getOutcome(),
                passed.getOutput());

        write("src/main/resources/data/fixturemod/advancement/recipes/skates.json", """
                {
                  "parent": "minecraft:recipes/root",
                  "criteria": {
                    "has_blades": {
                      "trigger": "minecraft:inventory_changed",
                      "conditions": {"items": [{"items": "fixturemod:blades"}]}
                    },
                    "has_leather_boots": {
                      "trigger": "minecraft:inventory_changed",
                      "conditions": {"items": [{"items": "minecraft:leather_boots"}]}
                    },
                    "has_the_recipe": {
                      "trigger": "minecraft:recipe_unlocked",
                      "conditions": {"recipes": "fixturemod:skates"}
                    }
                  },
                  "rewards": {"recipes": ["fixturemod:skates"]}
                }
                """);
        BuildResult omittedRequirements = runGradle("checkRecipeAdvancements");
        assertEquals(TaskOutcome.SUCCESS, omittedRequirements.task(":checkRecipeAdvancements").getOutcome(),
                omittedRequirements.getOutput());

        write("src/main/resources/data/fixturemod/advancement/recipes/skates.json", """
                {
                  "parent": "minecraft:recipes/root",
                  "criteria": {
                    "has_the_recipe": {
                      "trigger": "minecraft:recipe_unlocked",
                      "conditions": {"recipes": "fixturemod:skates"}
                    }
                  },
                  "requirements": [],
                  "rewards": {"recipes": ["fixturemod:skates"]}
                }
                """);
        BuildResult emptyRequirements = runGradleAndFail("checkRecipeAdvancements");
        assertTrue(emptyRequirements.getOutput().contains("invalid requirements array"),
                emptyRequirements.getOutput());

        Files.delete(projectDir.resolve("src/main/resources/data/fixturemod/advancement/root.json"));
        BuildResult optedOut = runGradle(
                "checkRecipeAdvancements", "-Pminecraftmodconventions.recipeAdvancements=false");
        assertEquals(TaskOutcome.SKIPPED, optedOut.task(":checkRecipeAdvancements").getOutcome(),
                optedOut.getOutput());
    }

    private BuildResult runGradleAndFail(String... arguments) {
        return GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withPluginClasspath()
                .withArguments(arguments)
                .buildAndFail();
    }

    private void write(String path, String content) throws IOException {
        Path file = projectDir.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private BuildResult runGradle(String... arguments) {
        return GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withPluginClasspath()
                .withArguments(arguments)
                .build();
    }

    private void writeFixture(String javaVersion, boolean canonical, String buildScript) throws IOException {
        Files.writeString(projectDir.resolve("settings.gradle"), "rootProject.name = 'fabric-mod-conventions-fixture'\n");
        Files.writeString(projectDir.resolve("gradle.properties"), """
                mod_side=both
                mod_id=fixturemod
                mod_name=Fixture Mod
                mod_version=1.2.3
                maven_group=io.github.brainage04.fixturemod
                archives_base_name=fixturemod
                loader_version=0.19.5
                minecraft_version=26.3
                fabric_api_version=0.165.0+26.3
                java_version=%s
                fixture_dependency_version=9.8.7
                """.formatted(javaVersion));
        Files.writeString(projectDir.resolve("build.gradle"), buildScript);
        Files.writeString(projectDir.resolve("LICENSE"), "Fixture license\n");
        if (canonical) {
            Path accessWidener = projectDir.resolve("src/main/resources/fixturemod.accesswidener");
            Files.createDirectories(accessWidener.getParent());
            Files.writeString(accessWidener, "accessWidener v2 official\n");
        }

        Path javaSource = projectDir.resolve("src/main/java/example/Fixture.java");
        Files.createDirectories(javaSource.getParent());
        Files.writeString(javaSource, "package example; public final class Fixture {}\n");

        Path fabricMetadata = projectDir.resolve("src/main/resources/fabric.mod.json");
        Files.createDirectories(fabricMetadata.getParent());
        Files.writeString(fabricMetadata, """
                {
                  "id": "${mod_id}",
                  "version": "${mod_version}",
                  "name": "${mod_name}",
                  "loader": "${loader_version}",
                  "minecraft": "${minecraft_version}",
                  "java": "${java_version}",
                  "fixtureDependency": "${fixture_dependency_version}"
                }
                """);
    }
}
