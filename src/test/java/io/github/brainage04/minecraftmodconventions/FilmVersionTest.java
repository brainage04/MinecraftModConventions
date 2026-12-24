package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class FilmVersionTest {
    @Test
    void aValueTooLongForItsRowWrapsInsideItsOwnColumn() {
        int width = "Mod".length() + RecordingPerformanceStats.NAME_GAP + "AcceleratedDamage".length();
        List<List<String>> shown = new FilmVersion("AcceleratedDamage", "1.0.0",
                List.of("Fabric Loader 1", "Fabric API 2"), "26.3", "3.12.0").lines(String::length, width)
                .stream().map(line -> List.of(line.name(), line.value())).toList();
        assertEquals(List.of(List.of("Mod", "AcceleratedDamage"), List.of("", "1.0.0"),
                List.of("Modloader", "Fabric"), List.of("", "Loader 1"), List.of("", "Fabric API"), List.of("", "2"),
                List.of("Minecraft Version", "Min"), List.of("", "ecr"), List.of("", "aft"), List.of("", "26…")),
                shown);
    }

    @Test
    void theVideoFileCarriesTheLoaderVersionsThatThePanelShows() {
        assertEquals("Fabric Loader 1, Fabric API 2", new FilmVersion("AcceleratedDamage", "1.0.0",
                List.of("Fabric Loader 1", "Fabric API 2"), "26.3", "3.12.0").evidence().getProperty("filmLoader"));
    }
}
