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

    @Test
    void acceptsIdleHostThenRejectsNewMemoryPressure() throws IOException {
        healthy();
        RecordClientGameTestTask.requireHealthyHost(pressure);
        Files.writeString(pressure.resolve("memory"), "full avg10=1.00 avg60=0.00 avg300=0.00 total=1\n");
        assertTrue(assertThrows(GradleException.class,
                () -> RecordClientGameTestTask.requireHealthyHost(pressure)).getMessage().contains("memory"));
    }

    @Test
    void refusesIoPressure() throws IOException {
        healthy();
        Files.writeString(pressure.resolve("io"), "full avg10=5.00 avg60=0.00 avg300=0.00 total=1\n");
        assertTrue(assertThrows(GradleException.class,
                () -> RecordClientGameTestTask.requireHealthyHost(pressure)).getMessage().contains("io"));
    }

    @Test
    void doesNotTreatBusyButUnstalledMemoryAsPressure() throws IOException {
        healthy();
        Files.writeString(pressure.resolve("memory"),
                "some avg10=90.00 avg60=0.00 avg300=0.00 total=1\n"
                        + "full avg10=0.99 avg60=0.00 avg300=0.00 total=1\n");
        RecordClientGameTestTask.requireHealthyHost(pressure);
    }

    @Test
    void refusesMissingPressureEvidence() throws IOException {
        healthy();
        Files.delete(pressure.resolve("io"));
        assertTrue(assertThrows(GradleException.class,
                () -> RecordClientGameTestTask.requireHealthyHost(pressure)).getMessage().contains("io"));
    }

    @Test
    void refusesMalformedOrNonFinitePressureEvidence() throws IOException {
        for (String reading : new String[] {"", "some avg60=0.00", "some avg10=NaN",
                "some avg10=Infinity", "some avg10=-1.0", "some avg10=101", "some avg10=bad"}) {
            healthy();
            Files.writeString(pressure.resolve("cpu"), reading);
            assertTrue(assertThrows(GradleException.class,
                    () -> RecordClientGameTestTask.requireHealthyHost(pressure)).getMessage().contains("cpu"));
        }
    }

    @Test
    void bundledReviewCanImportCheckerAndParseItsCommandLine() throws Exception {
        RecordClientGameTestTask.copyFlipbookModule(pressure);
        ProcessBuilder builder = new ProcessBuilder("python3", "-", "--help");
        builder.environment().put("PYTHONPATH", pressure.toString());
        builder.environment().put("PYTHONDONTWRITEBYTECODE", "1");
        builder.redirectErrorStream(true);
        Process process = builder.start();
        try (java.io.InputStream script = RecordClientGameTestTask.class.getResourceAsStream(
                RecordClientGameTestTask.FILM_REVIEW_RESOURCE);
                java.io.OutputStream stdin = process.getOutputStream()) {
            java.util.Objects.requireNonNull(script).transferTo(stdin);
        }
        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        org.junit.jupiter.api.Assertions.assertEquals(0, process.waitFor(), output);
        assertTrue(output.contains("video"), output);
    }

    @Test
    void strictTickRuleFailureRejectsRecording() {
        String rule = "R7 FAIL stage a: server tick interval exceeds 52 ms";
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of(rule),
                RecordClientGameTestTask.flipbookFailures(3, rule));
    }

    @Test
    void missingPressureDirectoryNamesItAndHowToRecordWithoutTheRecorder() {
        Path missing = pressure.resolve("absent");
        String message = assertThrows(GradleException.class,
                () -> RecordClientGameTestTask.requireHealthyHost(missing)).getMessage();
        assertTrue(message.contains(missing.toString()), message);
        assertTrue(message.contains("PSI"), message);
        assertTrue(message.contains("runProductionClientGameTest"), message);
    }

    @Test
    void filmReviewIssuesAreReportedWithTheVerdictPath() {
        String issue = "film review issue frames 3-9: black flash";
        String summary = "film review: anthropic/claude-sonnet-5-5, G, 1 issues, verdict /out/verdict.json";
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of(issue, summary),
                RecordClientGameTestTask.flipbookFailures(3, issue + "\n" + summary));
    }

    private void healthy() throws IOException {
        for (String resource : new String[] {"cpu", "memory", "io"}) {
            Files.writeString(pressure.resolve(resource),
                    "some avg10=0.00 avg60=0.00 avg300=0.00 total=1\n"
                            + "full avg10=0.00 avg60=0.00 avg300=0.00 total=1\n");
        }
    }
}
