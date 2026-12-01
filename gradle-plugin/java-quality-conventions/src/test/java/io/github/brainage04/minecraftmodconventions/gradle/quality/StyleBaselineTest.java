package io.github.brainage04.minecraftmodconventions.gradle.quality;

import io.github.brainage04.minecraftmodconventions.gradle.quality.StyleBaseline.Hit;
import org.gradle.api.logging.Logging;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StyleBaselineTest {
    private static final int TASKS = 8;
    private static final int ROUNDS = 200;

    @TempDir
    Path projectDir;

    @Test
    void tasksThatUpdateTheBaselineAtTheSameTimeKeepEachOthersEntries() throws Exception {
        Path baseline = projectDir.resolve(StyleBaseline.FILE_NAME);
        try (ExecutorService pool = Executors.newFixedThreadPool(TASKS)) {
            for (int round = 0; round < ROUNDS; round++) {
                Files.deleteIfExists(baseline);
                CyclicBarrier together = new CyclicBarrier(TASKS);
                List<Future<?>> updates = IntStream.range(0, TASKS).mapToObj(task -> pool.submit(() -> {
                    String rule = "Rule" + task;
                    String path = "File" + task + ".java";
                    together.await();
                    StyleBaseline.enforce(baseline, projectDir, List.of(new Hit(rule, path, 1, "message")),
                            Set.of(rule), List.of(path), true, false, List.of(), "", Logging.getLogger("test"));
                    return null;
                })).collect(java.util.stream.Collectors.toList());
                for (Future<?> update : updates) {
                    update.get();
                }
                assertEquals(TASKS, StyleBaseline.read(baseline).size(), "round " + round);
            }
        }
    }
}
