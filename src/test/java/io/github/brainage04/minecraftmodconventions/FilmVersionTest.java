package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.RecordingPerformanceStats.OverlayLine;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class FilmVersionTest {
    private static List<String> lines(String mod, int mostWidth) {
        return new FilmVersion(mod, "1.2.0", "Fabric", "26.3", "3.12.0").lines(String::length, mostWidth)
                .stream().map(OverlayLine::text).toList();
    }

    @Test
    void aNameTooLongForOneLinePutsTheLoaderOnTheNext() {
        int width = "Version".length() + RecordingPerformanceStats.NAME_GAP + "SimpleTPA 1.2.0, Fabric 26.3".length();
        assertEquals(List.of("Version SimpleTPA 1.2.0, Fabric 26.3"), lines("SimpleTPA", width));
        assertEquals(List.of("Version SimpleTPA2 1.2.0", " Fabric 26.3"), lines("SimpleTPA2", width));
    }
}
