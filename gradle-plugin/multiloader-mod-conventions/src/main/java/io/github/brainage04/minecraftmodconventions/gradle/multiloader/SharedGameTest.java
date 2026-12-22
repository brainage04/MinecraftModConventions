package io.github.brainage04.minecraftmodconventions.gradle.multiloader;

import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens;
import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Kind;
import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Token;
import org.gradle.api.GradleException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** One method marked with {@code @ServerGameTest}, which every loader runs as a server GameTest. */
record SharedGameTest(String type, String method, Map<String, String> settings) {
    static final String ANNOTATION = "ServerGameTest";

    /** Each setting of the annotation with its default, which the loaders would otherwise choose differently. */
    static final Map<String, String> DEFAULTS = Collections.unmodifiableMap(new TreeMap<>(Map.of(
            "maxTicks", "20",
            "environment", "\"minecraft:default\"",
            "structure", "\"minecraftmodconventions:empty\"",
            "padding", "1",
            "skyAccess", "false")));

    static String snakeCase(String camelCase) {
        return camelCase.replaceAll("([A-Z])", "_$1").toLowerCase(Locale.ROOT);
    }

    String id() {
        return snakeCase(method);
    }

    static List<SharedGameTest> read(String file, String source) {
        List<Token> tokens = JavaTokens.lex(source).tokens();
        List<SharedGameTest> tests = new ArrayList<>();
        for (int index = 1; index + 1 < tokens.size(); index++) {
            if (tokens.get(index - 1).is("@") && tokens.get(index).is(ANNOTATION)) {
                tests.add(readTest(file, tokens, index + 1));
            }
        }
        return tests;
    }

    private static SharedGameTest readTest(String file, List<Token> tokens, int afterName) {
        Map<String, String> settings = new TreeMap<>(DEFAULTS);
        int index = afterName;
        if (tokens.get(index).is("(")) {
            int close = JavaTokens.matching(tokens, index);
            for (index++; index < close; index += 4) {
                boolean readable = index + 2 < close && DEFAULTS.containsKey(tokens.get(index).text())
                        && tokens.get(index + 1).is("=") && isLiteral(tokens.get(index + 2))
                        && (index + 3 == close || tokens.get(index + 3).is(","));
                if (!readable) {
                    throw fault(file, tokens.get(index), "takes only " + DEFAULTS.keySet() + ", each with a literal value");
                }
                Token value = tokens.get(index + 2);
                settings.put(tokens.get(index).text(),
                        value.kind() == Kind.STRING ? '"' + value.text() + '"' : value.text().replace("_", ""));
            }
            index = close + 1;
        }
        List<String> modifiers = new ArrayList<>();
        while (tokens.get(index).kind() == Kind.IDENT && !tokens.get(index).is("void")) {
            modifiers.add(tokens.get(index++).text());
        }
        if (!tokens.get(index).is("void") || !modifiers.contains("public") || !modifiers.contains("static")) {
            throw fault(file, tokens.get(index), "must be the last annotation of a public static void method");
        }
        return new SharedGameTest(topLevelType(tokens), tokens.get(index + 1).text(), settings);
    }

    private static boolean isLiteral(Token token) {
        return token.kind() == Kind.STRING || token.kind() == Kind.NUMBER || token.is("true") || token.is("false");
    }

    private static String topLevelType(List<Token> tokens) {
        StringBuilder name = new StringBuilder();
        int index = 0;
        if (tokens.getFirst().is("package")) {
            for (index = 1; !tokens.get(index).is(";"); index++) {
                name.append(tokens.get(index).text());
            }
            name.append('.');
        }
        while (!tokens.get(index).is("class") && !tokens.get(index).is("interface") && !tokens.get(index).is("enum")) {
            index++;
        }
        return name.append(tokens.get(index + 1).text()).toString();
    }

    private static GradleException fault(String file, Token token, String problem) {
        return new GradleException(file + ":" + token.line() + ": @" + ANNOTATION + " " + problem);
    }
}
