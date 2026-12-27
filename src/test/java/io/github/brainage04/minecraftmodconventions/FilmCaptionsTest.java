package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FilmCaptionsTest {
    @Test
    void onlyWrappedCaptionsWithOneWordLeftNeedAWarning() {
        for (final String text : List.of("Ore Limit", "Ore Limit On", "Ore Limit On now")) {
            final List<String> lines = ClientGameTestRecordingHud.wrap(text, "Ore Limit".length(),
                    ClientGameTestRecordingHud.MAX_BLOCK_LINES, String::length);
            assertEquals(text, String.join(" ", lines));
            assertEquals(text.equals("Ore Limit On"), ClientGameTestRecordingHud.loneLastWord(lines));
        }
    }

    @Test
    void betterOresIsNotTheSettingNameInChat(@TempDir final Path pack) throws IOException {
        final Path lang = Files.createDirectories(pack.resolve("assets/vein_miner/lang"));
        Files.writeString(lang.resolve("en_us.json"), """
                {"config.vein_miner.better_ores":"Cross-Variant Ore Mining", "config.vein_miner.limit_ore":"Ore Limit"}
                """);
        final Language previous = Language.getInstance();
        final Properties properties = System.getProperties();
        final PackLocationInfo location = new PackLocationInfo("film", Component.empty(), PackSource.DEFAULT, Optional.empty());
        try (final MultiPackResourceManager manager = new MultiPackResourceManager(PackType.CLIENT_RESOURCES,
                List.of(new PathPackResources(location, pack)))) {
            System.setProperties((Properties) properties.clone());
            System.setProperty("minecraftmodconventions.clientGameTestRecorder.modId", "vein_miner");
            Language.inject(ClientLanguage.loadFrom(manager, List.of("en_us"), false));
            assertEquals(Component.translatable("config.vein_miner.better_ores").getString(),
                    FilmCaptions.setting("vein_miner", "better_ores"));
            assertThrows(AssertionError.class, () -> FilmCaptions.setting("vein_miner", "missing"));
            assertNull(FilmCaptions.commandFailure("/veinminer config better_ores enable", "Cross-Variant Ore Mining On"));
            assertNull(FilmCaptions.commandFailure("veinminer config limit ore 4", "Ore Limit: 4"));
            assertTrue(FilmCaptions.commandFailure("veinminer config limit ore 4", "Limit").contains("Ore Limit"));
            assertNull(FilmCaptions.commandFailure("veinminer config reload", "Reload"));
            assertNull(FilmCaptions.commandFailure("veinminer status", "Status"));
            assertNull(FilmCaptions.commandFailure("other config enabled enable", "Other"));
            RuntimeChecks.beginFilm();
            RuntimeChecks.caption("ores", "Better ores");
            HiddenChanges.commandSent("veinminer config better_ores enable");
            for (int tick = 0; tick < StageChecks.STAGE_TAIL_TICKS; tick++) {
                RuntimeChecks.startClientTick();
            }
            final AssertionError failure = assertThrows(AssertionError.class, RuntimeChecks::endFilm);
            assertTrue(failure.getMessage().contains("Cross-Variant Ore Mining"), failure.getMessage());
            assertTrue(failure.getMessage().contains("R4 FAIL stage ores"), failure.getMessage());
        } finally {
            RuntimeChecks.reset();
            Language.inject(previous);
            System.setProperties(properties);
        }
    }
}
