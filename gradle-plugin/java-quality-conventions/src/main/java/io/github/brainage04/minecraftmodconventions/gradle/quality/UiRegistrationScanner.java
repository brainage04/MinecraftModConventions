package io.github.brainage04.minecraftmodconventions.gradle.quality;

import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Kind;
import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Token;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Finds the classes that draw a screen or a HUD element, and the ones that no client GameTest gives to UiChecks. */
final class UiRegistrationScanner {
    private static final String CHECKS = "UiChecks";
    private static final String SCREEN = "Screen";
    /** Fabric's HudElement, HudRendererLib's interfaces that end the same way, and NeoForge's GuiLayer. */
    private static final Pattern HUD_INTERFACE = Pattern.compile("\\w*HudElement|GuiLayer");
    /** Fabric's and NeoForge's ways to put something on the HUD. */
    private static final Set<String> HUD_REGISTRIES = Set.of("HudElementRegistry", "RegisterGuiLayersEvent");
    /** The game's classes that draw the HUD. */
    private static final Set<String> HUD_CLASSES = Set.of("Hud", "Gui");
    private static final String GRAPHICS = "GuiGraphicsExtractor";
    private static final Set<String> ADDED_WIDGETS = Set.of("addRenderableWidget", "addRenderableOnly", "addWidget");

    enum Drawn {
        SCREEN("is a screen: add .screen(\"%1$s\", () -> new %1$s(...)), or .screenOpenedBy(\"%1$s\", context -> ...) when only a server or a key opens it"),
        WIDGETS("adds widgets to one of the game's screens: add .vanillaScreen(\"...\", context -> ..., widget -> ...)"),
        HUD("draws on the HUD: add .hud(\"%1$s\", graphics -> ...)");

        private final String advice;

        Drawn(String advice) {
            this.advice = advice;
        }
    }

    /** {@code firstLine} is where its annotations begin. */
    private record Declaration(Token name, int firstLine) {
    }

    record Finding(int line, String type, Drawn drawn) {
        String advice() {
            return type + " " + drawn.advice.formatted(type);
        }
    }

    private final Set<String> named = new HashSet<>();
    private final Set<String> calls = new HashSet<>();

    /** Reads one source file of the client GameTests. */
    void readTest(List<String> lines) {
        List<Token> tokens = JavaTokens.lex(lines).tokens();
        if (tokens.stream().noneMatch(token -> token.is(CHECKS))) {
            return;
        }
        for (int index = 0; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            if (token.kind() == Kind.IDENT) {
                named.add(token.text());
                if (index > 0 && index + 1 < tokens.size() && tokens.get(index - 1).is(".") && tokens.get(index + 1).is("(")) {
                    calls.add(token.text());
                }
            }
        }
    }

    /** The classes of one shipped source file that no test registers. All tests have to be read before. */
    List<Finding> scan(List<String> lines) {
        JavaTokens.Lexed lexed = JavaTokens.lex(lines);
        List<Token> tokens = lexed.tokens();
        List<Finding> findings = new ArrayList<>();
        boolean isMixin = tokens.stream().anyMatch(token -> token.is("Mixin"));
        boolean isHudMixin = isMixin && mixesIntoHud(tokens);
        Declaration type = null;
        for (int index = 0; index + 1 < tokens.size(); index++) {
            Token token = tokens.get(index);
            boolean declares = (token.is("class") || token.is("enum") || token.is("record"))
                    && tokens.get(index + 1).kind() == Kind.IDENT && (index == 0 || !tokens.get(index - 1).is("."));
            if (declares) {
                Declaration declaration = new Declaration(tokens.get(index + 1), firstLine(tokens, index));
                type = type == null ? declaration : type;
                boolean isAbstract = index > 0 && isAbstract(tokens, index);
                Drawn drawn = isMixin || isAbstract ? null : drawnBy(tokens, index + 2);
                if (drawn != null) {
                    add(findings, lexed.optOuts(), declaration, drawn);
                }
            } else if (type != null && isMixin && ADDED_WIDGETS.contains(token.text()) && tokens.get(index + 1).is("(")) {
                add(findings, lexed.optOuts(), type, Drawn.WIDGETS);
            } else if (type != null && !isImported(tokens, index)
                    && (HUD_REGISTRIES.contains(token.text()) || isHudMixin && token.is(GRAPHICS))) {
                add(findings, lexed.optOuts(), type, Drawn.HUD);
            }
        }
        return findings;
    }

    /** The line where the annotations and modifiers of a class begin. */
    private static int firstLine(List<Token> tokens, int keyword) {
        int first = keyword;
        // An annotation can hold braces, as in @Mixin({A.class, B.class}).
        while (first > 0 && !tokens.get(first - 1).is(";") && !tokens.get(first - 1).is("{")
                && !(tokens.get(first - 1).is("}") && !tokens.get(first).is(")") && !tokens.get(first).is(","))) {
            first--;
            if (tokens.get(first).is("}")) {
                while (first > 0 && !tokens.get(first).is("{")) {
                    first--;
                }
            }
        }
        return tokens.get(first).line();
    }

    private static boolean mixesIntoHud(List<Token> tokens) {
        for (int index = 0; index + 2 < tokens.size(); index++) {
            if (tokens.get(index).is("@") && tokens.get(index + 1).is("Mixin")) {
                for (int target = index + 2; target < tokens.size() && !tokens.get(target).is(")"); target++) {
                    if (HUD_CLASSES.contains(tokens.get(target).text())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isAbstract(List<Token> tokens, int keyword) {
        for (int index = keyword - 1; index >= 0 && tokens.get(index).kind() == Kind.IDENT; index--) {
            if (tokens.get(index).is("abstract")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isImported(List<Token> tokens, int index) {
        return index > 0 && tokens.get(index - 1).is(".");
    }

    /** Reads {@code extends} and {@code implements} up to the class body. */
    private static Drawn drawnBy(List<Token> tokens, int from) {
        boolean isSuperclass = false;
        int depth = 0;
        for (int index = from; index < tokens.size() && !tokens.get(index).is("{"); index++) {
            Token token = tokens.get(index);
            if (token.is("<") || token.is("(")) {
                depth++;
            } else if (token.is(">") || token.is(")")) {
                depth--;
            } else if (depth == 0 && token.is("extends")) {
                isSuperclass = true;
            } else if (depth == 0 && token.is("implements")) {
                isSuperclass = false;
            } else if (depth == 0 && isSuperclass && token.kind() == Kind.IDENT && token.text().endsWith(SCREEN)) {
                return Drawn.SCREEN;
            } else if (depth == 0 && !isSuperclass && HUD_INTERFACE.matcher(token.text()).matches()) {
                return Drawn.HUD;
            }
        }
        return null;
    }

    private void add(List<Finding> findings, Map<Integer, String> optOuts, Declaration declaration, Drawn drawn) {
        Token type = declaration.name();
        boolean registered = switch (drawn) {
            case SCREEN -> named.contains(type.text()) || calls.contains("screenOpenedBy");
            case WIDGETS -> calls.contains("vanillaScreen");
            case HUD -> calls.contains("hud");
        };
        boolean hasReason = Stream.of(type.line(), type.line() - 1, declaration.firstLine() - 1)
                .anyMatch(line -> !optOuts.getOrDefault(line, "").isEmpty());
        Finding finding = new Finding(type.line(), type.text(), drawn);
        if (!registered && !hasReason && !findings.contains(finding)) {
            findings.add(finding);
        }
    }
}
