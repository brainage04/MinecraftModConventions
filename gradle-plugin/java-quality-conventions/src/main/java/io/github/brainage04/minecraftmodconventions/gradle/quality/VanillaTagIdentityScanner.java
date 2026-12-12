package io.github.brainage04.minecraftmodconventions.gradle.quality;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class VanillaTagIdentityScanner {
    public static final String PATTERNS_RESOURCE = "vanilla-tag-identity-patterns.txt";

    private static final Pattern OPT_OUT = Pattern.compile("^//\\s*vanilla-tag:(.*)$");
    private static final Pattern IDENTITY = Pattern.compile("\\b(Blocks|Items|Biomes)\\.([A-Z][A-Z0-9_]*)");

    private final List<Pattern> hits;
    private final VanillaTagIndex tags;

    public record Finding(int line, String source, boolean missingReason, List<String> tags) {
    }

    VanillaTagIdentityScanner(List<Pattern> hits, VanillaTagIndex tags) {
        this.hits = List.copyOf(hits);
        this.tags = tags;
    }

    public static VanillaTagIdentityScanner load(VanillaTagIndex tags) {
        return new VanillaTagIdentityScanner(
                SourceCheckSupport.loadPatterns(VanillaTagIdentityScanner.class, PATTERNS_RESOURCE, "identity"), tags);
    }

    public List<Finding> scan(List<String> lines) {
        return SourceCheckSupport.scanLinesWithOptOut(
                lines,
                OPT_OUT,
                code -> {
                    List<String> matched = tags(code);
                    return matched.isEmpty() ? null : matched;
                },
                Finding::new
        );
    }

    private List<String> tags(String code) {
        List<String> matched = new ArrayList<>();
        for (Pattern pattern : hits) {
            Matcher matcher = pattern.matcher(code);
            while (matcher.find()) {
                Matcher identity = IDENTITY.matcher(matcher.group());
                while (identity.find()) {
                    for (VanillaTagIndex.Member member : members(identity.group(1), identity.group(2))) {
                        String tag = VanillaTagIndex.reference(member);
                        if (!matched.contains(tag)) {
                            matched.add(tag);
                        }
                    }
                }
            }
        }
        return matched;
    }

    private List<VanillaTagIndex.Member> members(String registryToken, String name) {
        String registry = switch (registryToken) {
            case "Blocks" -> "block";
            case "Items" -> "item";
            default -> "biome";
        };
        return tags.members(registry, name.toLowerCase(Locale.ROOT));
    }
}
