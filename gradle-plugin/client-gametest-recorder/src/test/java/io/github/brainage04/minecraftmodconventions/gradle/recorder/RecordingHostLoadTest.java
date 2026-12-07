package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordingHostLoadTest {
    @TempDir Path pressure;

    @Test
    void refusesCpuContention() throws IOException {
        healthy();
        Files.writeString(pressure.resolve("cpu"), "some avg10=20.00 avg60=0.00 avg300=0.00 total=1\n");
        assertTrue(assertThrows(GradleException.class,
                () -> RecordClientGameTestTask.requireHealthyHost(pressure)).getMessage().contains("cpu"));
    }

    private void healthy() throws IOException {
        for (String resource : new String[] {"cpu", "memory", "io"}) {
            Files.writeString(pressure.resolve(resource),
                    "some avg10=0.00 avg60=0.00 avg300=0.00 total=1\n"
                            + "full avg10=0.00 avg60=0.00 avg300=0.00 total=1\n");
        }
    }
}
