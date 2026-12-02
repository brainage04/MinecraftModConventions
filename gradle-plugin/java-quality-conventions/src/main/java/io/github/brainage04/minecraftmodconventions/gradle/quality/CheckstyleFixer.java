package io.github.brainage04.minecraftmodconventions.gradle.quality;

import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Kind;
import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Token;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Edits a source file where Checkstyle says a {@code final} or a {@code this.} is missing. The OpenRewrite recipes
 * of {@code fixStyle} skip some code that the checks report, such as a local assigned after its declaration, a field
 * used as the receiver of a field access, or a parameter whose name an assignment elsewhere in the class also uses.
 * Each edit is an insertion at the place Checkstyle reported, so a file that already holds is never changed.
 */
final class CheckstyleFixer {
    static final String FINAL_PARAMETERS = "FinalParametersCheck";
    static final String FINAL_LOCAL_VARIABLE = "FinalLocalVariableCheck";
    static final String REQUIRE_THIS = "RequireThisCheck";

    private static final String THIS = "this.";
    private static final int TAB_WIDTH = 8;
    private static final int QUALIFIED_NAME_STEP = 2;
    private static final String OPERATOR_CHARACTERS = "+-*/%&|^<>=!";
    private static final Set<String> ASSIGNMENT_OPERATORS =
            Set.of("=", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "<<=", ">>=", ">>>=");
    private static final Pattern QUOTED_NAME = Pattern.compile("'([^']+)'");
    /** The qualifier RequireThis asks for: {@code this.}, or {@code Outer.this.} for a member of an enclosing class. */
    private static final Pattern REQUIRED_QUALIFIER = Pattern.compile("needs \"([^\"]+)\"");
    private static final Pattern PARAMETER_NAME = Pattern.compile("^Parameter (\\S+) should be final");

    /** A Checkstyle finding: the check class's simple name, and the 1-based line and column it reports. */
    record Violation(String check, int line, int column, String message) {
    }

    private CheckstyleFixer() {
    }

    static boolean fixes(String check) {
        return check.equals(FINAL_PARAMETERS) || check.equals(FINAL_LOCAL_VARIABLE) || check.equals(REQUIRE_THIS);
    }

    static String apply(String source, List<Violation> violations) {
        List<Token> tokens = JavaTokens.lex(source).tokens();
        Map<Integer, Integer> indexByOffset = new HashMap<>();
        for (int index = 0; index < tokens.size(); index++) {
            indexByOffset.put(tokens.get(index).offset(), index);
        }
        int[] lineStarts = lineStarts(source);
        TreeMap<Integer, String> insertions = new TreeMap<>();
        for (Violation violation : violations) {
            int offset = offset(source, lineStarts, violation.line(), violation.column());
            Integer tokenIndex = indexByOffset.get(offset);
            if (tokenIndex == null) {
                continue;
            }
            switch (violation.check()) {
                case REQUIRE_THIS -> {
                    String name = quoted(violation.message());
                    Token token = tokens.get(tokenIndex);
                    Matcher qualifier = REQUIRED_QUALIFIER.matcher(violation.message());
                    if (token.kind() == Kind.IDENT && token.text().equals(name) && qualifier.find()
                            && (qualifier.group(1).equals(THIS) || !inherits(tokens))) {
                        insertions.putIfAbsent(offset, qualifier.group(1));
                    }
                }
                case FINAL_PARAMETERS -> {
                    Matcher name = PARAMETER_NAME.matcher(violation.message());
                    if (name.find() && !tokens.get(tokenIndex).is("final") && namesParameter(tokens, tokenIndex, name.group(1))
                            && !reassignedInBody(tokens, tokenIndex, name.group(1), false)) {
                        insertions.putIfAbsent(offset, "final ");
                    }
                }
                case FINAL_LOCAL_VARIABLE -> {
                    Token token = tokens.get(tokenIndex);
                    int start = token.kind() == Kind.IDENT && token.text().equals(quoted(violation.message()))
                            && !hasOtherDeclarators(tokens, tokenIndex) ? declarationStart(tokens, tokenIndex) : -1;
                    if (start >= 0 && (enhancedForColon(tokens, tokenIndex) < 0
                            || !reassignedInBody(tokens, tokenIndex, token.text(), true))) {
                        insertions.putIfAbsent(tokens.get(start).offset(), "final ");
                    }
                }
                default -> {
                }
            }
        }
        StringBuilder fixed = new StringBuilder(source);
        for (Map.Entry<Integer, String> insertion : insertions.descendingMap().entrySet()) {
            fixed.insert(insertion.getKey(), insertion.getValue());
        }
        return fixed.toString();
    }

    private static String quoted(String message) {
        Matcher matcher = QUOTED_NAME.matcher(message);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static boolean namesParameter(List<Token> tokens, int from, String name) {
        int angle = 0;
        Token last = null;
        for (int index = from; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            if (token.is("(")) {
                index = JavaTokens.matching(tokens, index);
            } else if (token.is("<")) {
                angle++;
            } else if (token.is(">")) {
                angle--;
            } else if ((token.is(",") && angle <= 0) || token.is(")")) {
                return last != null && last.text().equals(name);
            } else if (token.kind() == Kind.IDENT) {
                last = token;
            }
        }
        return false;
    }

    /**
     * Whether the file has a class that extends or implements anything, or an anonymous class. Checkstyle finds a
     * field in the class or an enclosing one and never in a superclass, so for a file with inheritance it cannot say
     * that {@code Outer.this.} reaches the field that the name means.
     */
    private static boolean inherits(List<Token> tokens) {
        for (int index = 0; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            if (token.is("extends") || token.is("implements")) {
                return true;
            }
            if (token.is("new")) {
                int next = index + 1;
                while (next < tokens.size() && !tokens.get(next).is("{") && !tokens.get(next).is("[")
                        && !tokens.get(next).is(";")) {
                    next = tokens.get(next).is("(") ? JavaTokens.matching(tokens, next) + 1 : next + 1;
                }
                if (next < tokens.size() && tokens.get(next).is("{")) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether the declaration of the local at {@code nameIndex} declares others after it ({@code int a, b = 0;}). One
     * {@code final} would cover them all, and the others may be assigned again.
     */
    private static boolean hasOtherDeclarators(List<Token> tokens, int nameIndex) {
        if (enhancedForColon(tokens, nameIndex) >= 0) {
            return false;
        }
        List<Token> others = new ArrayList<>();
        CodeConventionsScanner.collectDeclarators(tokens, nameIndex + 1, tokens.size(), others);
        return !others.isEmpty();
    }

    /**
     * Whether the body after the header holding {@code from} assigns {@code name}. A same-named local or lambda
     * parameter counts too, which only leaves a {@code final} out. Loop edits require a braced body so an
     * unrecognized statement cannot hide a reassignment.
     */
    private static boolean reassignedInBody(List<Token> tokens, int from, String name, boolean loop) {
        int depth = 0;
        int index = from;
        while (index < tokens.size() && !(depth == 0 && tokens.get(index).is(")"))) {
            if (tokens.get(index).is("(")) {
                depth++;
            } else if (tokens.get(index).is(")")) {
                depth--;
            }
            index++;
        }
        if (loop && (index + 1 >= tokens.size() || !tokens.get(index + 1).is("{"))) {
            return true;
        }
        while (index < tokens.size() && !tokens.get(index).is("{") && !tokens.get(index).is(";")) {
            index++;
        }
        if (index >= tokens.size() || tokens.get(index).is(";")) {
            return false;
        }
        int end = JavaTokens.matching(tokens, index);
        for (int use = index + 1; use < end; use++) {
            Token token = tokens.get(use);
            if (token.kind() != Kind.IDENT || !token.text().equals(name) || tokens.get(use - 1).is(".")) {
                continue;
            }
            int first = use;
            int last = use;
            while (first > 0 && last + 1 < end && tokens.get(first - 1).is("(")
                    && tokens.get(last + 1).is(")") && JavaTokens.matching(tokens, first - 1) == last + 1) {
                first--;
                last++;
            }
            String after = operatorsAfter(tokens, last);
            boolean qualified = last + 1 < end && (tokens.get(last + 1).is(".") || tokens.get(last + 1).is("["));
            String before = qualified ? "" : operatorsBefore(tokens, first);
            if (ASSIGNMENT_OPERATORS.contains(after) || (after.startsWith("=") && !after.startsWith("=="))
                    || after.startsWith("++") || after.startsWith("--")
                    || before.endsWith("++") || before.endsWith("--")) {
                return true;
            }
        }
        return false;
    }

    /** The operator tokens that touch each other after the token at {@code index}, spaces before the first allowed. */
    private static String operatorsAfter(List<Token> tokens, int index) {
        StringBuilder operators = new StringBuilder();
        int expectedStart = -1;
        for (int next = index + 1; next < tokens.size(); next++) {
            Token token = tokens.get(next);
            if (token.kind() != Kind.PUNCT || OPERATOR_CHARACTERS.indexOf(token.text().charAt(0)) < 0
                    || (expectedStart >= 0 && token.offset() != expectedStart)) {
                break;
            }
            operators.append(token.text());
            expectedStart = token.offset() + 1;
        }
        return operators.toString();
    }

    private static String operatorsBefore(List<Token> tokens, int index) {
        StringBuilder operators = new StringBuilder();
        int expectedEnd = -1;
        for (int before = index - 1; before >= 0; before--) {
            Token token = tokens.get(before);
            if (token.kind() != Kind.PUNCT || OPERATOR_CHARACTERS.indexOf(token.text().charAt(0)) < 0
                    || (expectedEnd >= 0 && token.offset() + 1 != expectedEnd)) {
                break;
            }
            operators.insert(0, token.text());
            expectedEnd = token.offset();
        }
        return operators.toString();
    }

    /**
     * The index of the first token of the local variable declaration whose name is at {@code nameIndex}: its
     * annotations, then its type. It is -1 outside a statement or enhanced-for declaration, or when the
     * declaration has several variables and this one is not the first.
     */
    private static int declarationStart(List<Token> tokens, int nameIndex) {
        int start = -1;
        int angle = 0;
        int index = nameIndex - 1;
        while (index >= 0) {
            Token token = tokens.get(index);
            if (token.is(")")) {
                int open = openingParenthesis(tokens, index);
                if (open < 0 || !CodeConventionsScanner.isAnnotationName(tokens, open - 1)) {
                    break;
                }
                index = open - 1;
            } else if (token.is(">")) {
                angle++;
                start = index--;
            } else if (token.is("<")) {
                angle--;
                start = index--;
            } else if (token.kind() == Kind.IDENT || token.is(".") || token.is("?") || token.is("[")
                    || token.is("]") || token.is("@") || token.is("&") || (token.is(",") && angle > 0)) {
                start = index--;
            } else {
                break;
            }
        }
        if (start < 0 || angle != 0) {
            return -1;
        }
        int boundary = start - 1;
        boolean startsStatement = boundary < 0 || tokens.get(boundary).is(";") || tokens.get(boundary).is("{")
                || tokens.get(boundary).is("}") || tokens.get(boundary).is(":");
        boolean startsEnhancedFor = boundary > 0 && tokens.get(boundary).is("(")
                && tokens.get(boundary - 1).is("for") && enhancedForColon(tokens, nameIndex) >= 0;
        return (startsStatement || startsEnhancedFor) && !tokens.get(start).is("final") ? start : -1;
    }

    private static int enhancedForColon(List<Token> tokens, int nameIndex) {
        int index = nameIndex + 1;
        while (index < tokens.size()) {
            if (tokens.get(index).is("[")) {
                index = JavaTokens.matching(tokens, index) + 1;
            } else if (tokens.get(index).is("@")) {
                index++;
                if (index >= tokens.size() || tokens.get(index).kind() != Kind.IDENT) {
                    return -1;
                }
                index++;
                while (index + 1 < tokens.size() && tokens.get(index).is(".")
                        && tokens.get(index + 1).kind() == Kind.IDENT) {
                    index += QUALIFIED_NAME_STEP;
                }
                if (index < tokens.size() && tokens.get(index).is("(")) {
                    index = JavaTokens.matching(tokens, index) + 1;
                }
            } else {
                return tokens.get(index).is(":") ? index : -1;
            }
        }
        return -1;
    }

    private static int openingParenthesis(List<Token> tokens, int close) {
        int depth = 0;
        for (int index = close; index >= 0; index--) {
            if (tokens.get(index).is(")")) {
                depth++;
            } else if (tokens.get(index).is("(")) {
                depth--;
                if (depth == 0) {
                    return index;
                }
            }
        }
        return -1;
    }

    private static int[] lineStarts(String source) {
        int count = 1;
        for (int index = 0; index < source.length(); index++) {
            if (source.charAt(index) == '\n') {
                count++;
            }
        }
        int[] starts = new int[count];
        int line = 1;
        for (int index = 0; index < source.length(); index++) {
            if (source.charAt(index) == '\n') {
                starts[line++] = index + 1;
            }
        }
        return starts;
    }

    /**
     * The offset of Checkstyle's 1-based line and column. Checkstyle counts a tab as the distance to the next tab
     * stop, {@value #TAB_WIDTH} columns apart, so the column is the width of the text before it plus one.
     */
    private static int offset(String source, int[] lineStarts, int line, int column) {
        if (line < 1 || line > lineStarts.length) {
            return -1;
        }
        int width = 0;
        int index = lineStarts[line - 1];
        while (index < source.length() && source.charAt(index) != '\n' && width < column - 1) {
            width += source.charAt(index) == '\t' ? TAB_WIDTH - (width % TAB_WIDTH) : 1;
            index++;
        }
        return width == column - 1 ? index : -1;
    }
}
