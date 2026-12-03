package io.github.brainage04.minecraftmodconventions.gradle.quality;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits Java source into tokens with their line numbers, dropping comments and keeping string contents. It is not a
 * parser: it only has to find names, string literals and bracket pairs, so a number or an operator is one token per
 * character or per run of letters and digits.
 */
final class JavaTokens {
    private static final Pattern OPT_OUT = Pattern.compile("^//\\s*convention:(.*)$");

    enum Kind { IDENT, STRING, CHAR, NUMBER, PUNCT }

    /**
     * One token; {@code text} of a string is its content between the quotes, escapes unprocessed, and {@code offset}
     * is where the token starts in the source text.
     */
    record Token(Kind kind, String text, int line, int offset) {
        boolean is(String punctOrKeyword) {
            return kind != Kind.STRING && kind != Kind.CHAR && text.equals(punctOrKeyword);
        }
    }

    /**
     * The tokens of one file and its {@code // convention: <reason>} markers: line number to the trimmed reason, empty
     * when the marker has none.
     */
    record Lexed(List<Token> tokens, Map<Integer, String> optOuts) {
    }

    private JavaTokens() {
    }

    static Lexed lex(List<String> lines) {
        return lex(String.join("\n", lines));
    }

    static Lexed lex(String source) {
        List<Token> tokens = new ArrayList<>();
        Map<Integer, String> optOuts = new HashMap<>();
        int line = 1;
        int index = 0;
        int length = source.length();
        while (index < length) {
            char current = source.charAt(index);
            if (current == '\n') {
                line++;
                index++;
            } else if (Character.isWhitespace(current)) {
                index++;
            } else if (source.startsWith("//", index)) {
                int end = source.indexOf('\n', index);
                end = end < 0 ? length : end;
                Matcher marker = OPT_OUT.matcher(source.substring(index, end).strip());
                if (marker.matches()) {
                    optOuts.put(line, marker.group(1).strip());
                }
                index = end;
            } else if (source.startsWith("/*", index)) {
                int end = source.indexOf("*/", index + 2);
                end = end < 0 ? length : end + 2;
                line += countNewlines(source, index, end);
                index = end;
            } else if (source.startsWith("\"\"\"", index)) {
                int end = textBlockEnd(source, index + 3);
                tokens.add(new Token(Kind.STRING, source.substring(index + 3, Math.max(index + 3, end - 3)), line, index));
                line += countNewlines(source, index, end);
                index = end;
            } else if (current == '"' || current == '\'') {
                int end = quotedEnd(source, index);
                Kind kind = current == '"' ? Kind.STRING : Kind.CHAR;
                tokens.add(new Token(kind, source.substring(index + 1, Math.max(index + 1, end - 1)), line, index));
                index = end;
            } else if (Character.isJavaIdentifierStart(current)) {
                int end = index + 1;
                while (end < length && Character.isJavaIdentifierPart(source.charAt(end))) {
                    end++;
                }
                tokens.add(new Token(Kind.IDENT, source.substring(index, end), line, index));
                index = end;
            } else if (Character.isDigit(current)) {
                int end = index + 1;
                while (end < length && (Character.isLetterOrDigit(source.charAt(end))
                        || source.charAt(end) == '_' || source.charAt(end) == '.')) {
                    end++;
                }
                tokens.add(new Token(Kind.NUMBER, source.substring(index, end), line, index));
                index = end;
            } else {
                tokens.add(new Token(Kind.PUNCT, String.valueOf(current), line, index));
                index++;
            }
        }
        return new Lexed(List.copyOf(tokens), Map.copyOf(optOuts));
    }

    /** The index just after the closing quote of the literal that opens at {@code start}, or the end of the line. */
    private static int quotedEnd(String source, int start) {
        char quote = source.charAt(start);
        int index = start + 1;
        while (index < source.length() && source.charAt(index) != quote && source.charAt(index) != '\n') {
            index += source.charAt(index) == '\\' ? 2 : 1;
        }
        return Math.min(source.length(), index + 1);
    }

    private static int textBlockEnd(String source, int from) {
        int index = from;
        while (index < source.length() && !source.startsWith("\"\"\"", index)) {
            index += source.charAt(index) == '\\' ? 2 : 1;
        }
        return Math.min(source.length(), index + 3);
    }

    private static int countNewlines(String source, int from, int to) {
        int count = 0;
        for (int index = from; index < to; index++) {
            if (source.charAt(index) == '\n') {
                count++;
            }
        }
        return count;
    }

    /** The index of the bracket that closes the one at {@code open}, or the last index when it never closes. */
    static int matching(List<Token> tokens, int open) {
        String opener = tokens.get(open).text();
        String closer = switch (opener) {
            case "(" -> ")";
            case "{" -> "}";
            case "[" -> "]";
            default -> throw new IllegalArgumentException("Not an opening bracket: " + opener);
        };
        int depth = 0;
        for (int index = open; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            if (token.is(opener)) {
                depth++;
            } else if (token.is(closer)) {
                depth--;
                if (depth == 0) {
                    return index;
                }
            }
        }
        return tokens.size() - 1;
    }
}
