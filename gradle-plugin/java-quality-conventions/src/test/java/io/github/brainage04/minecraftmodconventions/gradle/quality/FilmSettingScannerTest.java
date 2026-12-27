package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FilmSettingScannerTest {
    private final FilmSettingScanner scanner = FilmSettingScanner.load();

    private List<FilmSettingScanner.Finding> scan(String source) {
        return scanner.scan(source.lines().toList());
    }

    private List<String> hits(String source) {
        return scan(source).stream().map(finding -> finding.line() + ":" + finding.setting()).toList();
    }

    @Test
    void flagsEveryLockedClientOptionWrite() {
        assertEquals(List.of("1:fov", "2:renderDistance", "3:guiScale", "4:particles", "5:cloudStatus",
                "6:biomeBlendRadius", "7:ambientOcclusion", "8:mipmapLevels", "9:chatWidth", "10:cameraType",
                "11:smartCull", "12:hideGui"), hits("""
                client.options.fov().set(CLOSEUP_FOV);
                client.options.renderDistance().set(16);
                client.options.guiScale().set(3);
                client.options.particles().set(ParticleStatus.DECREASED);
                client.options.cloudStatus().set(CloudStatus.FANCY);
                client.options.biomeBlendRadius().set(2);
                client.options.ambientOcclusion().set(false);
                client.options.mipmapLevels().set(4);
                client.options.chatWidth().set(0.64D);
                client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                client.smartCull = false;
                client.gui.hud.toggle();
                """));
    }

    @Test
    void flagsTextThatAppearsAtOnce() {
        assertEquals(List.of("1:typeChars", "2:setValue", "3:setValue", "4:setValue", "5:setValue"), hits("""
                context.getInput().typeChars("smarttrades filter");
                searchBox.setValue("stone");
                screen.input.setValue(command);
                screen.input.setValue("/" + command.name(a, b));
                screen.input.setValue("filter %s, %s".formatted(first, second.name()));
                level.setBlockAndUpdate(pos, state.setValue(ChestBlock.FACING, Direction.NORTH));
                ClientGameTestTyping.type(context, "stone");
                ClientGameTestStages.allowInstantText(context, "/time set noon", "A click puts it there");
                """));
    }

    @Test
    void flagsTimeAndWeatherWritesWhateverTheirForm() {
        assertEquals(List.of("1:timeOfDay", "2:timeOfDay", "3:weather", "4:weather", "5:timeOfDay", "6:timeOfDay",
                "7:weather", "8:timeOfDay"), hits("""
                commands.performPrefixedCommand(source, "time set 4500");
                command(server, "gamerule advance_time false");
                command(server, "weather clear");
                server.setWeatherParameters(CLEAR_WEATHER_TICKS, 0, false, false);
                rules.set(GameRules.ADVANCE_TIME, false, server);
                setTimeOfDay(minecraftServer, TIME_BASIC_FLIGHT);
                rules.set(GameRules.ADVANCE_WEATHER, false, server);
                setWorldTime(server, TIME_SHOT2_CRISP);
                """));
    }

    @Test
    void joinsAChainSplitOverLinesAndReportsTheLineOfTheSet() {
        assertEquals(List.of("4:entityDistanceScaling"), hits("""
                context.runOnClient(client -> {
                    client.options
                            .entityDistanceScaling()
                            .set(GALLERY_ENTITY_DISTANCE_SCALING);
                });
                """));
    }

    @Test
    void ignoresReadsCommentsDeclarationsAndOtherNames() {
        assertEquals(List.of(), hits("""
                int fov = client.options.fov().get();
                // client.options.fov().set(30);
                /* client.options.renderDistance().set(4); */
                private static void setTimeOfDay(final MinecraftServer server, final long time) {
                String note = "see the film profile";
                client.options.keyUse.setDown(true);
                player.setCameraDistance(4.0D);
                """));
    }

    @Test
    void flagsSlashPrefixedCommandsAndKeepsTheWeatherRadiusIdentity() {
        assertEquals(List.of("1:timeOfDay", "2:weather", "3:weatherRadius", "4:timeOfDay"), hits("""
                commands.performPrefixedCommand(source, "/time set noon");
                command(server, "/weather clear");
                client.options.weatherRadius().set(4);
                command(server, "/gamerule advance_time false");
                """));
    }

    @Test
    void aWeatherRadiusDeclarationCoversItsWrite() {
        assertEquals(List.of(), hits("""
                allowSettingForTake(context, "weatherRadius", "the film shows the rain radius");
                client.options.weatherRadius().set(4);
                """));
    }

    @Test
    void ignoresReadsOfGameRulesResourcePacksAndShaders() {
        assertEquals(List.of("4:shaders", "5:resourcePacks", "6:timeOfDay"), hits("""
                boolean before = rules.get(GameRules.ADVANCE_TIME);
                List<String> packs = new ArrayList<>(client.options.resourcePacks);
                String active = iris.getShaderPackName();
                iris.setShaderPackName("complementary");
                client.options.resourcePacks.clear();
                rules.set(GameRules.ADVANCE_TIME, false, server);
                """));
    }

    @Test
    void flagsQualifiedClockWritesAndResourcePackUpdates() {
        assertEquals(List.of("1:timeOfDay", "4:timeOfDay", "5:updateResourcePacks", "6:hideGui"), hits("""
                server.clockManager().setTotalTicks(clock, 6000);
                private static void setHudHidden(final Minecraft client, final boolean hidden) {
                server.clockManager()
                        .moveToTimeMarker(clock, ClockTimeMarkers.NOON);
                client.options.updateResourcePacks(repository);
                setHudHidden(context, true);
                """));
    }

    @Test
    void gameruleQueriesAreReadsAndQualifiedWritesAreHits() {
        assertEquals(List.of("3:timeOfDay", "4:weather"), hits("""
                command(server, "gamerule advance_time");
                command(server, "/gamerule minecraft:advance_time");
                command(server, "gamerule minecraft:advance_time false");
                command(server, "/gamerule do_weather_cycle true");
                """));
    }

    @Test
    void clockCommandsAndMutatorsExcludeQueries() {
        assertEquals(List.of("1:timeOfDay", "2:timeOfDay", "3:timeOfDay", "4:timeOfDay", "5:timeOfDay",
                "6:timeOfDay", "7:timeOfDay", "8:timeOfDay"), hits("""
                command(server, "time pause");
                command(server, "/time resume");
                command(server, "time rate 0.5");
                command(server, "time of minecraft:overworld set noon");
                command(server, "time of overworld rate 2");
                server.clockManager().addTicks(clock, ticks);
                server.clockManager().setPaused(clock, true);
                server.clockManager().setRate(clock, rate);
                command(server, "time query gametime");
                command(server, "time of minecraft:overworld rate");
                command(server, "time rate");
                player.setPaused(true);
                """));
    }

    @Test
    void recognisesComputedClockRates() {
        assertEquals(List.of("1:timeOfDay", "2:timeOfDay"), hits("""
                command(server, "time rate " + GALLERY_TIME_RATE);
                command(server, "time of minecraft:overworld rate %s".formatted(rate));
                command(server, "time of minecraft:overworld query time");
                """));
    }

    @Test
    void packSelectionAndAssignmentExcludeReads() {
        assertEquals(List.of("1:resourcePacks", "2:resourcePacks", "3:resourcePacks", "4:resourcePacks",
                "5:incompatibleResourcePacks"), hits("""
                client.getResourcePackRepository().setSelected(packs);
                client.getResourcePackRepository().addPack(pack);
                client.getResourcePackRepository().removePack(pack);
                client.options.resourcePacks = packs;
                client.options.incompatibleResourcePacks = incompatible;
                client.getResourcePackRepository().getSelectedPacks();
                boolean same = client.options.resourcePacks == packs;
                widget.setSelected(entry);
                """));
    }

    @Test
    void wrappedRulesKeepTheReasonOnTheCallAndReportTheArgumentLine() {
        assertEquals(List.of("6:timeOfDay"), hits("""
                // film-setting: hold the weather
                rules.set(
                        GameRules.ADVANCE_WEATHER, false, server);
                rules
                        .set(
                                GameRules.ADVANCE_TIME, false, server);
                rules.get(
                        GameRules.ADVANCE_TIME);
                """));
    }

    @Test
    void ignoresCommandTextInReasonsAndCaptionsOnly() {
        assertEquals(List.of("5:timeOfDay", "6:weather"), hits("""
                ClientGameTestStages.allowSetting(context, "fov", "time set noon gives consistent light");
                allowSettingForTake(context, "gamma",
                        "weather clear keeps this shot bright");
                caption(context, "time pause stops daylight");
                command(server, "time pause");
                caption(context, "time set noon"); command(server, "weather clear");
                """));
    }

    @Test
    void chatAndHudWritesExcludeGettersAndDeclarations() {
        assertEquals(List.of("1:hideGui", "2:hideGui", "3:chatVisibility", "4:chatDelay", "5:chatColors"), hits("""
                GalleryCamera.setHudHidden(context, true);
                setHudHidden(context, true);
                options.chatVisibility().set(visibility);
                options.chatDelay().set(delay);
                options.chatColors().set(false);
                options.chatVisibility().get();
                options.chatDelay().get();
                options.chatColors().get();
                private static void setHudHidden(Client client, boolean hidden) {
                """));
    }

    @Test
    void aReasonOnAWriteDoesNotExcuseTheNextLine() {
        assertEquals(List.of("2:guiScale"), hits("""
                client.options.fov().set(42); // film-setting: close-up
                client.options.guiScale().set(4);
                """));
    }

    @Test
    void aRuntimeDeclarationOnlyCoversFilmProfileIds() {
        assertEquals(List.of("2:timeOfDay"), hits("""
                allowSetting(context, "timeOfDay", "sunset");
                command(server, "time set 12800");
                """));
    }

    @Test
    void keepsACommandWhoseStringHoldsSlashes() {
        assertEquals(List.of("1:weather"), hits("""
                command(server, "weather clear"); String url = "http://example.test";
                """));
    }

    @Test
    void aReasonOnTheLineOrTheLineAboveAllowsTheWrite() {
        assertEquals(List.of(), hits("""
                client.options.fov().set(CLOSEUP_FOV); // film-setting: close-up of the carpet corner
                // film-setting: every shot of this gallery is taken at noon
                command(server, "time set noon");
                """));
    }

    @Test
    void aReasonAboveTheFirstLineOfASplitChainAllowsIt() {
        assertEquals(List.of(), hits("""
                // film-setting: entity distance matches the server's simulation distance
                client.options
                        .entityDistanceScaling()
                        .set(3.0D);
                """));
    }

    @Test
    void aBlankReasonDoesNotAllowTheWriteAndIsReportedAsBlank() {
        List<FilmSettingScanner.Finding> findings = scan("""
                client.options.fov().set(CLOSEUP_FOV); // film-setting:
                """);
        assertEquals(1, findings.size());
        assertTrue(findings.getFirst().missingReason());
    }

    @Test
    void aReasonOnlyCoversTheNextLine() {
        assertEquals(List.of("3:guiScale"), hits("""
                // film-setting: the gallery frames at GUI scale 3
                client.options.guiScale().set(3);
                client.options.guiScale().set(4);
                """));
    }

    @Test
    void aRuntimeOptOutWithALiteralReasonDeclaresItsSettingInTheFile() {
        assertEquals(List.of("3:particles"), hits("""
                ClientGameTestStages.allowSetting(context, "cameraType", "third-person clip");
                client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                client.options.particles().set(ParticleStatus.DECREASED);
                """));
    }

    @Test
    void aRuntimeOptOutWithABlankReasonDeclaresNothing() {
        assertEquals(List.of("2:fov"), hits("""
                ClientGameTestStages.allowSettingForTake(context, "fov", "");
                client.options.fov().set(BLAST_FOV);
                """));
    }

    @Test
    void aCommentedOutRuntimeOptOutDeclaresNothing() {
        assertEquals(List.of("2:fov"), hits("""
                // ClientGameTestStages.allowSetting(context, "fov", "blast framing");
                client.options.fov().set(BLAST_FOV);
                """));
    }

    @Test
    void recognisesFilmSourcesByDirectoryAndByClientGameTestContext() {
        assertTrue(FilmSettingScanner.isFilmSource("fabric/src/recording/java/x/Gallery.java", List.of("class Gallery {}")));
        assertTrue(FilmSettingScanner.isFilmSource("src/gallery/java/x/Gallery.java", List.of("class Gallery {}")));
        assertTrue(FilmSettingScanner.isFilmSource("fabric/src/gametest/java/x/T.java",
                List.of("void run(ClientGameTestContext context) {")));
        assertFalse(FilmSettingScanner.isFilmSource("common/src/gametest/java/x/ServerTests.java",
                List.of("void run(GameTestHelper helper) {", "helper.runCommand(\"time set day\");")));
    }
}
