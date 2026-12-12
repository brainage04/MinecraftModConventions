package io.github.brainage04.minecraftmodconventions.gradle.quality;

import java.util.List;
import java.util.regex.Pattern;

public final class WorldHeightScanner {
    public static final String PATTERNS_RESOURCE = "world-height-patterns.txt";

    private static final Pattern OPT_OUT = Pattern.compile("^//\\s*world-height:(.*)$");

    private final List<Pattern> hits;

    public record Finding(int line, String source, boolean missingReason) {
    }

    WorldHeightScanner(List<Pattern> hits) {
        this.hits = List.copyOf(hits);
    }

    public static WorldHeightScanner load() {
        return new WorldHeightScanner(
                SourceCheckSupport.loadPatterns(WorldHeightScanner.class, PATTERNS_RESOURCE, null));
    }

    public List<Finding> scan(List<String> lines) {
        return SourceCheckSupport.scanLinesWithOptOut(
                lines,
                OPT_OUT,
                code -> SourceCheckSupport.matchesAny(hits, code) ? Boolean.TRUE : null,
                (line, source, missingReason, _) -> new Finding(line, source, missingReason)
        );
    }
}
