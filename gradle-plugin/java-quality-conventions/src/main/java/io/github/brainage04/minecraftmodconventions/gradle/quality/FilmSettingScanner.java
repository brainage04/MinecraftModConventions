package io.github.brainage04.minecraftmodconventions.gradle.quality;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the places where recording or gallery code writes a setting that the film profile locks: a camera,
 * lens, HUD, distance, particle, cloud, light, time or weather setting. A hit needs a reason, because a write
 * in the middle of a video is drift between its scenarios, and a write at its start repeats what the shared
 * film options already hold.
 */
public final class FilmSettingScanner {
    public static final String PATTERNS_RESOURCE = "film-setting-patterns.txt";
    public static final String SETTING_GROUP = "setting";

    private static final Set<String> PROFILE_IDS = Set.of("fov", "fovEffectScale", "bobView", "damageTiltStrength",
            "screenEffectScale", "darknessEffectScale", "cameraType", "notificationDisplayTime", "hideGui", "smartCull",
            "autoSuggestions", "showSubtitles", "gamma", "guiScale", "renderDistance", "simulationDistance", "particles",
            "chunkSectionFadeInTime", "entityDistanceScaling", "cloudStatus", "biomeBlendRadius", "ambientOcclusion",
            "entityShadows", "weatherRadius", "attackIndicator");
    private static final Pattern OPT_OUT = Pattern.compile("^//\\s*film-setting:(.*)$");
    private static final Pattern RUNTIME_DECLARATION = Pattern.compile(
            "allowSetting(?:ForTake)?\\s*\\(\\s*[^,()]+,\\s*\"(?<setting>\\w+)\"\\s*,\\s*\"(?<reason>[^\"]*)\"");
    private static final Pattern CLIENT_TEST_MARKER = Pattern.compile("\\b(?:ClientGameTestContext|FabricClientGameTest)\\b");
    private static final Pattern FILM_DIRECTORY = Pattern.compile("(?:^|/)src/(?:recording|gallery)/");

    private final List<Pattern> hits;

    public record Finding(int line, String source, String setting, boolean missingReason) {
    }

    FilmSettingScanner(List<Pattern> hits) {
        this.hits = List.copyOf(hits);
    }

    public static FilmSettingScanner load() {
        return new FilmSettingScanner(
                SourceCheckSupport.loadPatterns(FilmSettingScanner.class, PATTERNS_RESOURCE, SETTING_GROUP));
    }

    public static boolean isFilmSource(String relativePath, List<String> lines) {
        if (FILM_DIRECTORY.matcher(relativePath.replace('\\', '/')).find()) {
            return true;
        }
        for (String line : lines) {
            if (CLIENT_TEST_MARKER.matcher(line).find()) {
                return true;
            }
        }
        return false;
    }

    public List<Finding> scan(List<String> lines) {
        Lexer lexer = new Lexer();
        List<String> codeLines = new ArrayList<>(lines.size());
        List<String> comments = new ArrayList<>(lines.size());
        StringBuilder source = new StringBuilder();
        for (String line : lines) {
            lexer.split(line, source);
            codeLines.add(lexer.code);
            comments.add(lexer.comment);
        }
        Set<String> declared = runtimeDeclarations(source);

        List<Finding> findings = new ArrayList<>();
        Boolean previousOptOut = null;
        Boolean chainOptOut = null;
        Boolean beforeChainOptOut = null;
        String chain = "";
        for (int index = 0; index < lines.size(); index++) {
            String code = codeLines.get(index).strip();
            Boolean optOut = parseOptOut(comments.get(index));
            String prefix;
            if (code.startsWith(".") || chain.endsWith("(") || chain.endsWith(",") || chain.endsWith(".")) {
                prefix = chain;
                chain += code;
            } else {
                prefix = "";
                chain = code;
                beforeChainOptOut = previousOptOut;
                chainOptOut = optOut;
            }
            Set<String> seen = new HashSet<>();
            for (Pattern pattern : hits) {
                Matcher matcher = pattern.matcher(chain);
                while (matcher.find()) {
                    if (matcher.end() <= prefix.length() || !seen.add(matcher.start() + ":" + matcher.group(SETTING_GROUP))) {
                        continue;
                    }
                    String setting = canonical(matcher.group(SETTING_GROUP));
                    boolean reasoned = Boolean.TRUE.equals(optOut) || Boolean.TRUE.equals(previousOptOut)
                            || Boolean.TRUE.equals(chainOptOut) || Boolean.TRUE.equals(beforeChainOptOut)
                            || declared.contains(setting);
                    if (!reasoned) {
                        boolean blankReason = optOut != null || previousOptOut != null || chainOptOut != null
                                || beforeChainOptOut != null;
                        findings.add(new Finding(index + 1, lines.get(index).strip(), setting, blankReason));
                    }
                }
            }
            previousOptOut = code.isEmpty() ? optOut : null;
        }
        return findings;
    }

    private static Boolean parseOptOut(String comment) {
        Matcher marker = OPT_OUT.matcher(comment);
        return marker.matches() ? !marker.group(1).isBlank() : null;
    }

    private static Set<String> runtimeDeclarations(CharSequence code) {
        Set<String> settings = new HashSet<>();
        Matcher declaration = RUNTIME_DECLARATION.matcher(code);
        while (declaration.find()) {
            if (!declaration.group("reason").isBlank() && PROFILE_IDS.contains(declaration.group(SETTING_GROUP))) {
                settings.add(declaration.group(SETTING_GROUP));
            }
        }
        return settings;
    }

    static String canonical(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.startsWith("time ") || lower.contains("advance_time") || lower.contains("daylight")
                || lower.equals("settimeofday") || lower.equals("setworldtime") || lower.equals("setdaytime")
                || lower.equals("movetotimemarker") || lower.equals("settotalticks") || lower.equals("preparedayclear")
                || lower.equals("addticks") || lower.equals("setpaused") || lower.equals("setrate")) {
            return "timeOfDay";
        }
        if (lower.startsWith("weather ") || lower.contains("weather_cycle") || lower.contains("advance_weather") || lower.equals("setweatherparameters")) {
            return "weather";
        }
        if (raw.equals("getResourcePackRepository()") || raw.equals("resourcePackRepository")) {
            return "resourcePacks";
        }
        if (lower.equals("toggle") || lower.equals("sethudhidden")) {
            return "hideGui";
        }
        if (lower.equals("setcameratype")) {
            return "cameraType";
        }
        if (lower.equals("recordingfog")) {
            return "fog";
        }
        if (lower.endsWith("shaderpack") || lower.startsWith("shaderpack") || lower.contains("shaderpack")) {
            return "shaders";
        }
        return raw;
    }

    private static final class Lexer {
        private static final Pattern DESCRIPTION = Pattern.compile(
                "\\b(?:allowSetting(?:ForTake)?|allowInstantText|\\w*[Cc]aption)\\s*$");
        private int descriptionDepth;
        private boolean inBlockComment;
        private String code = "";
        private String comment = "";

        void split(String line, StringBuilder source) {
            StringBuilder out = new StringBuilder();
            int copied = 0;
            comment = "";
            int index = 0;
            while (index < line.length()) {
                if (inBlockComment) {
                    if (line.startsWith("*/", index)) {
                        inBlockComment = false;
                        out.append(' ');
                        index += 2;
                    } else {
                        index++;
                    }
                } else if (line.charAt(index) == '"' || line.charAt(index) == '\'') {
                    char quote = line.charAt(index);
                    int start = index;
                    index++;
                    while (index < line.length() && line.charAt(index) != quote) {
                        index += line.charAt(index) == '\\' ? 2 : 1;
                    }
                    index++;
                    if (descriptionDepth > 0) {
                        source.append(out, copied, out.length()).append(line, start, Math.min(index, line.length()));
                        out.append(quote).append(quote);
                        copied = out.length();
                    } else {
                        out.append(line, start, Math.min(index, line.length()));
                    }
                } else if (line.startsWith("//", index)) {
                    comment = line.substring(index).strip();
                    break;
                } else if (line.startsWith("/*", index)) {
                    inBlockComment = true;
                    index += 2;
                } else {
                    char c = line.charAt(index++);
                    if (c == '(' && (descriptionDepth > 0 || DESCRIPTION.matcher(out).find())) {
                        descriptionDepth++;
                    } else if (c == ')' && descriptionDepth > 0) {
                        descriptionDepth--;
                    }
                    out.append(c);
                }
            }
            source.append(out, copied, out.length()).append('\n');
            code = out.toString();
        }
    }
}
