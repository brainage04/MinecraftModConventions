package io.github.brainage04.minecraftmodconventions.gradle.quality;

import java.util.List;
import java.util.regex.Pattern;

public final class VanillaIdentityScanner {
    public static final String PATTERNS_RESOURCE = "vanilla-identity-patterns.txt";

    private static final Pattern OPT_OUT = Pattern.compile("^//\\s*vanilla-identity:(.*)$");

    private final List<Pattern> hits;

    public record Finding(int line, String source, boolean missingReason) {
    }

    VanillaIdentityScanner(List<Pattern> hits) {
        this.hits = List.copyOf(hits);
    }

    public static VanillaIdentityScanner load() {
        return new VanillaIdentityScanner(
                SourceCheckSupport.loadPatterns(VanillaIdentityScanner.class, PATTERNS_RESOURCE, null));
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
