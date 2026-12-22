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
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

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

    private static final Set<String> TYPE_KEYWORDS = Set.of("class", "interface", "enum", "record");

    /** Fabric names its tests this way (TestAnnotationLocator.camelToSnake), so a name is unique on both or neither. */
    static String snakeCase(String camelCase) {
        return camelCase.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    String id() {
        return snakeCase(method);
    }

    static List<SharedGameTest> read(String file, String source) {
        List<Token> tokens = JavaTokens.lex(source).tokens();
        List<SharedGameTest> tests = new ArrayList<>();
        for (int index = 1; index + 1 < tokens.size(); index++) {
            if (isMark(tokens, index)) {
                tests.add(readTest(file, tokens, index));
            }
        }
        return tests;
    }

    private static SharedGameTest readTest(String file, List<Token> tokens, int mark) {
        Map<String, String> settings = new TreeMap<>(DEFAULTS);
        int index = mark + 1;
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
        int parameter = index + (tokens.get(index + 3).is("final") ? 4 : 3);
        if (!tokens.get(parameter).is("GameTestHelper") || !tokens.get(parameter + 2).is(")")) {
            throw fault(file, tokens.get(index + 1), "needs a method that takes only a GameTestHelper");
        }
        return new SharedGameTest(enclosingType(file, tokens, mark), tokens.get(index + 1).text(), settings);
    }

    private static boolean isLiteral(Token token) {
        return token.kind() == Kind.STRING || token.kind() == Kind.NUMBER || token.is("true") || token.is("false");
    }

    private static boolean isMark(List<Token> tokens, int name) {
        if (!tokens.get(name).is(ANNOTATION)) {
            return false;
        }
        int start = name;
        while (start >= 2 && tokens.get(start - 1).is(".")) {
            start -= 2;
        }
        return start > 0 && tokens.get(start - 1).is("@");
    }

    private static String enclosingType(String file, List<Token> tokens, int mark) {
        String packageName = "";
        int start = 0;
        if (tokens.getFirst().is("package")) {
            while (!tokens.get(start).is(";")) {
                start++;
            }
            packageName = tokens.subList(1, start).stream().map(Token::text).collect(Collectors.joining()) + ".";
        }
        String type = "";
        int depth = 0;
        for (int index = start; index < mark; index++) {
            Token token = tokens.get(index);
            if (token.is("{")) {
                depth++;
            } else if (token.is("}")) {
                depth--;
            } else if (depth == 0 && TYPE_KEYWORDS.contains(token.text())
                    && (index == 0 || !tokens.get(index - 1).is("."))
                    && tokens.get(index + 1).kind() == Kind.IDENT) {
                type = tokens.get(index + 1).text();
            }
        }
        if (depth != 1) {
            throw fault(file, tokens.get(mark), "cannot mark a method of a nested type");
        }
        return packageName + type;
    }

    private static GradleException fault(String file, Token token, String problem) {
        return new GradleException(file + ":" + token.line() + ": @" + ANNOTATION + " " + problem);
    }
}
