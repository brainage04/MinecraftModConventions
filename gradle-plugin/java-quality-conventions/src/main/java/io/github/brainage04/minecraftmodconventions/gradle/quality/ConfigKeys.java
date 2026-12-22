package io.github.brainage04.minecraftmodconventions.gradle.quality;

import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Kind;
import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Token;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The keys of a mod's config file, read from its config classes, and the player text that names one of them.
 * Only a key that cannot be read as an English word counts: one with an underscore, a dot or an inner capital.
 */
public final class ConfigKeys {
    private static final Pattern CONFIG_TYPE = Pattern.compile(".*(?:Config|Settings)");
    private static final Pattern CONFIG_COMMAND_TYPE = Pattern.compile(".*Config.*Command.*|.*Command.*Config.*");
    private static final Pattern RAW_KEY = Pattern.compile(".*(?:[_.]|[a-z0-9][A-Z]).*");
    private static final Pattern CONFIG_COMMAND_USAGE = Pattern.compile("/[\\w-]+(?: [\\w-]+)* config\\b");
    private static final Pattern SENTENCE = Pattern.compile("\\S\\s+\\S|^\\s+\\S|\\S\\s+$");
    private static final Pattern LOGGER = Pattern.compile("(?i)(?:.*_)?log(?:ger)?|getLogger");
    private static final Pattern LANG_ENTRY =
            Pattern.compile("^\\s*\"((?:\\\\.|[^\"\\\\])+)\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Pattern CONFIG_COMMAND_LANG_KEY = Pattern.compile("(?:.*\\.)?config\\..*");
    private static final Set<String> TYPE_KEYWORDS = Set.of("class", "record", "interface", "enum");
    private static final Set<String> UNSAVED_MODIFIERS = Set.of("static", "transient");
    private static final Set<String> COMPONENT_FACTORIES = Set.of("literal", "translatable");
    private static final Set<String> MESSAGE_METHODS = Set.of(
            "sendSystemMessage", "sendSuccess", "sendFailure", "sendOverlayMessage", "displayClientMessage");

    private final Set<String> keys = new TreeSet<>();
    private final Map<String, String> constants = new HashMap<>();
    private final Pattern mention;

    private ConfigKeys(Collection<List<Token>> files) {
        for (List<Token> tokens : files) {
            collectConstants(tokens);
        }
        for (List<Token> tokens : files) {
            collectTypes(tokens, 0, tokens.size(), false);
        }
        keys.removeIf(key -> !RAW_KEY.matcher(key).matches());
        constants.values().retainAll(keys);
        mention = keys.isEmpty() ? null : Pattern.compile(keys.stream().map(Pattern::quote)
                .collect(Collectors.joining("|", "(?<![\\w$.-])(?:", ")(?![\\w$-])")));
    }

    public static ConfigKeys read(Collection<String> sources) {
        return new ConfigKeys(sources.stream().map(source -> JavaTokens.lex(source).tokens()).toList());
    }

    public Set<String> keys() {
        return Set.copyOf(keys);
    }

    private record Type(String name, boolean record, int bodyOpen, int bodyClose, int nameIndex) {
    }

    private static Optional<Type> typeAt(List<Token> tokens, int index) {
        if (index + 1 >= tokens.size() || !TYPE_KEYWORDS.contains(tokens.get(index).text())
                || tokens.get(index).kind() != Kind.IDENT || tokens.get(index + 1).kind() != Kind.IDENT
                || index > 0 && tokens.get(index - 1).is(".")) {
            return Optional.empty();
        }
        int open = index + 2;
        while (open < tokens.size() && !tokens.get(open).is("{")) {
            if (tokens.get(open).is(";") || tokens.get(open).is("=")) {
                return Optional.empty();
            }
            open = tokens.get(open).is("(") ? JavaTokens.matching(tokens, open) + 1 : open + 1;
        }
        return open >= tokens.size() ? Optional.empty() : Optional.of(new Type(tokens.get(index + 1).text(),
                tokens.get(index).is("record"), open, JavaTokens.matching(tokens, open), index + 1));
    }

    private void collectConstants(List<Token> tokens) {
        for (int index = 0; index < tokens.size(); index++) {
            Optional<Type> type = typeAt(tokens, index);
            if (type.isEmpty()) {
                continue;
            }
            for (int member = type.get().bodyOpen() + 1; member + 3 < type.get().bodyClose(); member++) {
                if (tokens.get(member).is("{")) {
                    member = JavaTokens.matching(tokens, member);
                } else if (tokens.get(member).is("String") && tokens.get(member + 1).kind() == Kind.IDENT
                        && tokens.get(member + 2).is("=") && tokens.get(member + 3).kind() == Kind.STRING) {
                    constants.put(type.get().name() + "." + tokens.get(member + 1).text(),
                            tokens.get(member + 3).text());
                }
            }
        }
    }

    private void collectTypes(List<Token> tokens, int from, int to, boolean insideConfig) {
        for (int index = from; index < to; index++) {
            Optional<Type> found = typeAt(tokens, index);
            if (found.isEmpty()) {
                continue;
            }
            Type type = found.get();
            boolean config = insideConfig || CONFIG_TYPE.matcher(type.name()).matches();
            if (config && type.record() && tokens.get(type.nameIndex() + 1).is("(")) {
                collectComponents(tokens, type);
            } else if (config && tokens.get(index).is("class")) {
                collectFields(tokens, type);
            }
            collectTypes(tokens, type.bodyOpen() + 1, type.bodyClose(), config);
            index = type.bodyClose();
        }
    }

    private void collectComponents(List<Token> tokens, Type type) {
        int open = type.nameIndex() + 1;
        int close = JavaTokens.matching(tokens, open);
        int start = open + 1;
        int generics = 0;
        for (int index = start; index <= close; index++) {
            Token token = tokens.get(index);
            if (token.is("(") && index < close) {
                index = JavaTokens.matching(tokens, index);
            } else if (token.is("<")) {
                generics++;
            } else if (token.is(">")) {
                generics--;
            } else if (index == close || token.is(",") && generics == 0) {
                addKey(tokens, start, index, type.name());
                start = index + 1;
            }
        }
    }

    private void collectFields(List<Token> tokens, Type type) {
        int start = type.bodyOpen() + 1;
        int generics = 0;
        for (int index = start; index < type.bodyClose(); index++) {
            Token token = tokens.get(index);
            if (token.is("@") && tokens.get(index + 1).kind() == Kind.IDENT) {
                index = skipAnnotation(tokens, index);
            } else if (token.is("<")) {
                generics++;
            } else if (token.is(">")) {
                generics--;
            } else if (token.is("=") || token.is(";") || token.is(",") && generics == 0) {
                boolean saved = tokens.subList(start, index).stream()
                        .noneMatch(modifier -> UNSAVED_MODIFIERS.contains(modifier.text()));
                if (saved) {
                    addKey(tokens, start, index, type.name());
                }
                index = statementEnd(tokens, index, type.bodyClose());
                start = index + 1;
                generics = 0;
            } else if (token.is("(")) {
                index = JavaTokens.matching(tokens, index);
            } else if (token.is("{")) {
                index = JavaTokens.matching(tokens, index);
                start = index + 1;
                generics = 0;
            }
        }
    }

    private static int skipAnnotation(List<Token> tokens, int at) {
        int index = at + 1;
        while (tokens.get(index + 1).is(".") && tokens.get(index + 2).kind() == Kind.IDENT) {
            index += 2;
        }
        return tokens.get(index + 1).is("(") ? JavaTokens.matching(tokens, index + 1) : index;
    }

    private static int statementEnd(List<Token> tokens, int from, int to) {
        int index = from;
        while (index < to && !tokens.get(index).is(";")) {
            boolean opens = tokens.get(index).is("(") || tokens.get(index).is("{") || tokens.get(index).is("[");
            index = opens ? JavaTokens.matching(tokens, index) + 1 : index + 1;
        }
        return index;
    }

    private void addKey(List<Token> tokens, int from, int nameEnd, String typeName) {
        for (int index = from; index + 2 < nameEnd; index++) {
            if (tokens.get(index).is("SerializedName") && tokens.get(index + 1).is("(")) {
                serializedName(tokens, index + 2, typeName).ifPresent(keys::add);
                return;
            }
        }
        if (nameEnd > from && tokens.get(nameEnd - 1).kind() == Kind.IDENT) {
            keys.add(tokens.get(nameEnd - 1).text());
        }
    }

    private Optional<String> serializedName(List<Token> tokens, int from, String typeName) {
        int index = tokens.get(from).is("value") ? from + 2 : from;
        if (tokens.get(index).kind() == Kind.STRING) {
            return Optional.of(tokens.get(index).text());
        }
        boolean qualified = tokens.get(index + 1).is(".");
        String owner = qualified ? tokens.get(index).text() : typeName;
        String name = tokens.get(qualified ? index + 2 : index).text();
        return Optional.ofNullable(constants.get(owner + "." + name));
    }

    public record Mention(int line, String key) {
    }

    private record Call(String method, String receiver, boolean annotation, boolean constructor, boolean config) {
        boolean hidden() {
            return annotation || config || LOGGER.matcher(receiver).matches()
                    || constructor && (method.endsWith("Exception") || method.endsWith("Error"));
        }

        boolean message() {
            return MESSAGE_METHODS.contains(method) || receiver.toLowerCase(Locale.ROOT).endsWith("feedback")
                    || receiver.equals("Component") && COMPONENT_FACTORIES.contains(method);
        }
    }

    List<Mention> inPlayerText(List<Token> tokens) {
        String type = firstType(tokens);
        if (mention == null || CONFIG_COMMAND_TYPE.matcher(type).matches()) {
            return List.of();
        }
        // The other text of a config class is file comments and log lines, such as the header of a properties file.
        boolean configType = CONFIG_TYPE.matcher(type).matches();
        List<Mention> mentions = new ArrayList<>();
        Deque<Call> calls = new ArrayDeque<>();
        for (int index = 0; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            if (token.is("(")) {
                calls.push(callAt(tokens, index));
            } else if (token.is(")") && !calls.isEmpty()) {
                calls.pop();
            } else if (calls.stream().noneMatch(Call::hidden)) {
                boolean inMessage = calls.stream().anyMatch(Call::message);
                if (token.kind() == Kind.STRING) {
                    if (inMessage || !configType && SENTENCE.matcher(token.text()).find()) {
                        mentionIn(token.text()).ifPresent(key -> mentions.add(new Mention(token.line(), key)));
                    }
                } else if (inMessage && index >= 2 && tokens.get(index - 1).is(".")) {
                    String key = constants.get(tokens.get(index - 2).text() + "." + token.text());
                    if (key != null) {
                        mentions.add(new Mention(token.line(), key));
                    }
                }
            }
        }
        return mentions;
    }

    private static String firstType(List<Token> tokens) {
        for (int index = 0; index < tokens.size(); index++) {
            Optional<Type> type = typeAt(tokens, index);
            if (type.isPresent()) {
                return type.get().name();
            }
        }
        return "";
    }

    private Optional<String> mentionIn(String text) {
        if (CONFIG_COMMAND_USAGE.matcher(text).find()) {
            return Optional.empty();
        }
        Matcher matcher = mention.matcher(text);
        return matcher.find() ? Optional.of(matcher.group()) : Optional.empty();
    }

    private static Call callAt(List<Token> tokens, int open) {
        if (open == 0 || tokens.get(open - 1).kind() != Kind.IDENT) {
            return new Call("", "", false, false, false);
        }
        int name = open - 1;
        String receiver = "";
        int before = name - 1;
        boolean config = false;
        if (before >= 1 && tokens.get(before).is(".")) {
            int end = before - 1;
            if (tokens.get(end).is(")")) {
                int inner = openingOf(tokens, end);
                receiver = inner > 0 ? tokens.get(inner - 1).text() : "";
                config = startsWithConfigLiteral(tokens, end);
            } else {
                receiver = tokens.get(end).text();
            }
        }
        while (before >= 1 && tokens.get(before).is(".") && tokens.get(before - 1).kind() == Kind.IDENT) {
            before -= 2;
        }
        return new Call(tokens.get(name).text(), receiver, before >= 0 && tokens.get(before).is("@"),
                before >= 0 && tokens.get(before).is("new"), config);
    }

    /** Whether the call chain that ends at {@code close} starts with the command node {@code literal("config")}. */
    private static boolean startsWithConfigLiteral(List<Token> tokens, int close) {
        int end = close;
        while (end > 0 && tokens.get(end).is(")")) {
            int open = openingOf(tokens, end);
            if (open < 1) {
                return false;
            }
            if (tokens.get(open - 1).is("literal") && end == open + 2 && tokens.get(open + 1).kind() == Kind.STRING
                    && tokens.get(open + 1).text().equals("config")) {
                return true;
            }
            if (open < 3 || !tokens.get(open - 2).is(".")) {
                return false;
            }
            end = open - 3;
        }
        return false;
    }

    private static int openingOf(List<Token> tokens, int close) {
        int depth = 0;
        for (int index = close; index >= 0; index--) {
            if (tokens.get(index).is(")")) {
                depth++;
            } else if (tokens.get(index).is("(") && --depth == 0) {
                return index;
            }
        }
        return -1;
    }

    /** A language file holds one entry a line. The text of the config command may name keys. */
    public List<Mention> inLanguageFile(List<String> lines) {
        List<Mention> mentions = new ArrayList<>();
        for (int index = 0; mention != null && index < lines.size(); index++) {
            Matcher entry = LANG_ENTRY.matcher(lines.get(index));
            if (entry.find() && !CONFIG_COMMAND_LANG_KEY.matcher(entry.group(1)).matches()) {
                int line = index + 1;
                mentionIn(entry.group(2)).ifPresent(key -> mentions.add(new Mention(line, key)));
            }
        }
        return mentions;
    }
}
