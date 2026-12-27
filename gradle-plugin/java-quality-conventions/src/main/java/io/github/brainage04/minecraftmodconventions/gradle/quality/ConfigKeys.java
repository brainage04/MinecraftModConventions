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
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The keys of a mod's config file, read from its config classes, and the player text that names one of them. */
public final class ConfigKeys {
    private static final Pattern CONFIG_TYPE = Pattern.compile(".*(?:Config|Settings)");
    private static final Pattern CONFIG_COMMAND = Pattern.compile(
            "(?m)(?:^|(?<=\\\\[rn]))\\h*/[\\w:-]+\\h+config"
                    + "(?:\\h+(?!-\\h|(?:is|to|for|when|while|if|and|or)\\b)[\\w<>|\\[\\]*-]+(?:\\.\\w+)*)++");
    private static final Pattern RAW_KEY = Pattern.compile(".*(?:[_.]|[a-z0-9][A-Z]).*");
    private static final Pattern LOGGER = Pattern.compile("(?i)(?:.*_)?log(?:ger)?|getLogger");
    private static final Pattern LANG_ENTRY =
            Pattern.compile("\"((?:\\\\.|[^\"\\\\])*)\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Set<String> TYPE_KEYWORDS = Set.of("class", "record", "interface", "enum");
    private static final Set<String> CONTROL_KEYWORDS =
            Set.of("if", "for", "while", "switch", "catch", "synchronized", "try");
    private static final Set<String> UNSAVED_MODIFIERS = Set.of("static", "transient");
    private static final Set<String> TEXT_TYPES = Set.of("String", "Component", "MutableComponent");
    private static final Set<String> COMPONENT_FACTORIES = Set.of("literal", "translatable", "translatableWithFallback");
    private static final Set<String> MESSAGE_METHODS = Set.of(
            "sendSystemMessage", "sendSuccess", "sendFailure", "sendOverlayMessage", "displayClientMessage");
    private static final String HELP_LINE = "line";
    /** Calls whose text argument is part of the text they return. The empty name is a pair of plain brackets. */
    private static final Set<String> TEXT_BUILDERS =
            Set.of("", "format", "formatted", "join", "concat", "append", "requireNonNullElse");

    private static final int VARIABLE_ARITY = -1;

    private final Set<String> keys = new TreeSet<>();
    private final Set<String> rules = new TreeSet<>();
    /** The keys with a SerializedName. Other fields of a config class can be internal or saved data. */
    private final Set<String> settings = new TreeSet<>();
    private final Map<String, String> constants = new HashMap<>();
    private final Map<String, String> topLevelTypes = new HashMap<>();
    private final Set<String> shown = new HashSet<>();
    private final Map<String, Set<Integer>> shownArguments = new HashMap<>();
    private final Pattern mention;

    private ConfigKeys(Collection<List<Token>> files) {
        for (List<Token> tokens : files) {
            collectConstants(tokens);
        }
        for (List<Token> tokens : files) {
            String topLevel = firstType(tokens);
            for (int index = 0; index < tokens.size(); index++) {
                typeAt(tokens, index).ifPresent(type -> topLevelTypes.put(type.name(), topLevel));
            }
            collectTypes(tokens, 0, tokens.size(), false, Names.of(tokens));
            collectRules(tokens);
        }
        Set<String> all = new TreeSet<>(keys);
        all.addAll(rules);
        constants.values().retainAll(all);
        mention = all.isEmpty() ? null : Pattern.compile(
                all.stream().map(ConfigKeys::mentionPattern).collect(Collectors.joining("|")));
        int known;
        do {
            known = shown.size();
            files.forEach(tokens -> walk(tokens, visit -> traceText(tokens, visit)));
        } while (mention != null && shown.size() > known);
    }

    public static ConfigKeys read(Collection<String> sources) {
        return new ConfigKeys(sources.stream().map(source -> JavaTokens.lex(source).tokens()).toList());
    }

    public Set<String> keys() {
        return Set.copyOf(keys);
    }

    private void collectRules(List<Token> tokens) {
        Set<String> sets = new HashSet<>();
        Names names = Names.of(tokens);
        for (int i = 0; i + 1 < tokens.size(); i++) {
            if (tokens.get(i).is("GameRuleSet") && tokens.get(i + 1).kind() == Kind.IDENT) {
                sets.add(tokens.get(i + 1).text());
            }
        }
        for (int i = 0; i + 4 < tokens.size(); i++) {
            if (sets.contains(tokens.get(i).text()) && tokens.get(i + 1).is(".")
                    && Set.of("bool", "integer", "add").contains(tokens.get(i + 2).text())
                    && tokens.get(i + 3).is("(")) {
                rules.add(serializedName(tokens, i + 4, names.scope(), names).orElseThrow(
                        () -> new IllegalArgumentException("GameRuleSet needs a literal or constant rule id in " + names.scope())));
            }
        }
    }

    List<String> missingNames(String modId, Map<String, String> english) {
        List<String> missing = new ArrayList<>();
        for (String kind : List.of("config", "gamerule")) {
            for (String key : kind.equals("config") ? settings : rules) {
                String id = kind + "." + modId + "." + key;
                String name = english.get(id);
                if (name == null || name.isBlank() || name.strip().equals(key) || name.equals(id)
                        || name.contains("_") || name.codePoints().noneMatch(Character::isLetter)) {
                    missing.add("  assets/" + modId + "/lang/en_us.json: [SETTING_NAME] Give `" + id + "` a readable name.");
                }
            }
        }
        return missing;
    }

    /** A key that is also ordinary English, such as {@code enabled}, counts only in quotes. */
    private static String mentionPattern(String key) {
        String quoted = Pattern.quote(key);
        return RAW_KEY.matcher(key).matches()
                ? "(?<![\\w$.-])" + quoted + "(?![\\w$-])"
                : "(?<=['\"`])" + quoted + "(?=\\\\?['\"`])";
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
                        && tokens.get(member + 2).is("=") && tokens.get(member + 3).kind() == Kind.STRING
                        && !tokens.get(member + 4).is("+")) {
                    constants.put(type.get().name() + "." + tokens.get(member + 1).text(),
                            tokens.get(member + 3).text());
                }
            }
        }
    }

    private void collectTypes(List<Token> tokens, int from, int to, boolean insideConfig, Names names) {
        for (int index = from; index < to; index++) {
            Optional<Type> found = typeAt(tokens, index);
            if (found.isEmpty()) {
                continue;
            }
            Type type = found.get();
            boolean config = insideConfig || CONFIG_TYPE.matcher(type.name()).matches();
            if (config && type.record() && tokens.get(type.nameIndex() + 1).is("(")) {
                collectComponents(tokens, type, names);
            } else if (config && tokens.get(index).is("class")) {
                collectFields(tokens, type, names);
            }
            collectTypes(tokens, type.bodyOpen() + 1, type.bodyClose(), config, names);
            index = type.bodyClose();
        }
    }

    private void collectComponents(List<Token> tokens, Type type, Names names) {
        int open = type.nameIndex() + 1;
        int close = JavaTokens.matching(tokens, open);
        int start = open + 1;
        while (start < close) {
            int end = declaratorEnd(tokens, start, close);
            addKey(tokens, start, end, type.name(), names);
            start = end + 1;
        }
    }

    private void collectFields(List<Token> tokens, Type type, Names names) {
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
                index = collectDeclarators(tokens, start, index, type, names);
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

    /** Adds every field of the declaration that starts at {@code start} and returns the index of its semicolon. */
    private int collectDeclarators(List<Token> tokens, int start, int firstNameEnd, Type type, Names names) {
        boolean saved = tokens.subList(start, firstNameEnd).stream()
                .noneMatch(modifier -> UNSAVED_MODIFIERS.contains(modifier.text()));
        int from = start;
        int nameEnd = firstNameEnd;
        while (true) {
            if (saved) {
                addKey(tokens, from, nameEnd, type.name(), names);
            }
            int end = declaratorEnd(tokens, nameEnd, type.bodyClose());
            if (end >= type.bodyClose() || tokens.get(end).is(";")) {
                return end;
            }
            from = end + 1;
            nameEnd = from + 1;
        }
    }

    private static int declaratorEnd(List<Token> tokens, int from, int to) {
        int generics = 0;
        int index = from;
        while (index < to) {
            Token token = tokens.get(index);
            if (token.is(";") || token.is(",") && generics == 0) {
                return index;
            }
            if (token.is("<")) {
                generics++;
            } else if (token.is(">") && !tokens.get(index - 1).is("-")) {
                generics = Math.max(0, generics - 1);
            }
            boolean opens = token.is("(") || token.is("{") || token.is("[");
            index = opens ? JavaTokens.matching(tokens, index) + 1 : index + 1;
        }
        return to;
    }

    private static int skipAnnotation(List<Token> tokens, int at) {
        int index = at + 1;
        while (tokens.get(index + 1).is(".") && tokens.get(index + 2).kind() == Kind.IDENT) {
            index += 2;
        }
        return tokens.get(index + 1).is("(") ? JavaTokens.matching(tokens, index + 1) : index;
    }

    private void addKey(List<Token> tokens, int from, int nameEnd, String typeName, Names names) {
        for (int index = from; index + 2 < nameEnd; index++) {
            if (tokens.get(index).is("SerializedName") && tokens.get(index + 1).is("(")) {
                String key = serializedName(tokens, index + 2, typeName, names).orElseThrow(
                        () -> new IllegalArgumentException("SerializedName needs a literal or a constant with one in " + typeName));
                keys.add(key);
                settings.add(key);
                return;
            }
        }
        if (nameEnd > from && tokens.get(nameEnd - 1).kind() == Kind.IDENT) {
            keys.add(tokens.get(nameEnd - 1).text());
        }
    }

    private Optional<String> serializedName(List<Token> tokens, int from, String typeName, Names names) {
        int index = tokens.get(from).is("value") ? from + 2 : from;
        if (tokens.get(index).kind() == Kind.STRING) {
            return tokens.get(index + 1).is("+") ? Optional.empty() : Optional.of(tokens.get(index).text());
        }
        boolean qualified = tokens.get(index + 1).is(".");
        if (tokens.get(index + (qualified ? 3 : 1)).is("+")) {
            return Optional.empty();
        }
        if (qualified) {
            return Optional.ofNullable(constants.get(tokens.get(index).text() + "." + tokens.get(index + 2).text()));
        }
        String name = tokens.get(index).text();
        String own = constants.getOrDefault(typeName + "." + name,
                constants.get(topLevelTypes.get(typeName) + "." + name));
        return Optional.ofNullable(own == null ? constants.get(names.staticImports().get(name) + "." + name) : own);
    }

    public record Mention(int line, String key) {
    }

    private static final class Call {
        final String method;
        final String receiver;
        final boolean hidden;
        final Set<Integer> shownArguments;
        int argument;

        Call(String method, String receiver, boolean hidden, Set<Integer> shownArguments) {
            this.method = method;
            this.receiver = receiver;
            this.hidden = hidden;
            this.shownArguments = shownArguments;
        }

        boolean message() {
            return MESSAGE_METHODS.contains(method) || method.equals(HELP_LINE)
                    || receiver.toLowerCase(Locale.ROOT).endsWith("feedback")
                    || receiver.equals("Component") && COMPONENT_FACTORIES.contains(method)
                    || shownArguments.contains(argument);
        }
    }

    private static final class Method {
        final String scope;
        final String name;
        int parameters;
        boolean variableArity;
        final Map<String, Integer> textParameters = new HashMap<>();
        /** Each parameter and variable with the place of its latest declaration, which tells equal names apart. */
        final Map<String, Integer> locals = new HashMap<>();

        Method(String scope, String name) {
            this.scope = scope;
            this.name = name;
        }

        String key() {
            return methodKey(scope, name, variableArity ? VARIABLE_ARITY : parameters);
        }
    }

    private record Block(Method method, Set<String> owners, int callDepth) {
    }

    private record Visit(int index, Method method, Names names, boolean shown, boolean helpLine) {
    }

    private record Names(String scope, Map<String, String> staticImports) {
        static Names of(List<Token> tokens) {
            Map<String, String> imports = new HashMap<>();
            for (int index = 0; index + 1 < tokens.size() && typeAt(tokens, index).isEmpty(); index++) {
                if (tokens.get(index).is("import") && tokens.get(index + 1).is("static")) {
                    int end = declaratorEnd(tokens, index, tokens.size());
                    imports.put(tokens.get(end - 1).text(), tokens.get(end - 3).text());
                    index = end;
                }
            }
            return new Names(firstType(tokens), imports);
        }
    }

    private void walk(List<Token> tokens, Consumer<Visit> visitor) {
        Names names = Names.of(tokens);
        String scope = names.scope();
        Deque<Call> calls = new ArrayDeque<>();
        Deque<Block> blocks = new ArrayDeque<>();
        blocks.push(new Block(new Method(scope, ""), Set.of(), 0));
        Set<String> owners = Set.of();
        for (int index = 0; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            Block block = blocks.peek();
            boolean statementLevel = calls.size() == block.callDepth();
            if (token.is("(")) {
                calls.push(callAt(tokens, index, names));
            } else if (token.is(")") && !calls.isEmpty()) {
                calls.pop();
            } else if (token.is(",") && !statementLevel) {
                calls.peek().argument++;
            } else if (token.is("{")) {
                Optional<Method> method = methodAt(tokens, index, scope);
                blocks.push(new Block(method.orElse(block.method()), method.isPresent() ? Set.of() : owners,
                        calls.size()));
                owners = blocks.peek().owners();
            } else if (token.is("}") && blocks.size() > 1) {
                blocks.pop();
                owners = blocks.peek().owners();
            } else if (token.is(";")) {
                owners = block.owners();
            } else if (token.is("return")) {
                owners = Set.of(block.method().key());
            } else if (token.is("=") && statementLevel && !tokens.get(index + 1).is("=")) {
                int name = tokens.get(index - 1).is("+") ? index - 2 : index - 1;
                if (tokens.get(name).kind() == Kind.IDENT) {
                    if (!block.method().name.isEmpty() && isDeclaration(tokens, name)) {
                        block.method().locals.put(tokens.get(name).text(), name);
                    }
                    owners = variableKey(tokens, name, block.method(), names).map(Set::of).orElse(Set.of());
                }
            } else if (calls.stream().noneMatch(call -> call.hidden)) {
                if (token.kind() == Kind.IDENT && tokens.get(index + 1).is(";") && isDeclaration(tokens, index)
                        && !block.method().name.isEmpty()) {
                    block.method().locals.put(token.text(), index);
                }
                visitor.accept(new Visit(index, block.method(), names, isShown(calls, block.callDepth(), owners),
                        !calls.isEmpty() && calls.peek().method.equals(HELP_LINE)));
            }
        }
    }

    private static boolean isDeclaration(List<Token> tokens, int name) {
        Token type = tokens.get(name - 1);
        return type.kind() == Kind.IDENT && !type.is("return") || type.is(">") || type.is("]");
    }

    /** Overloads with equal parameter counts share a key, because a call does not show which of them it means. */
    private static String methodKey(String scope, String method, int parameters) {
        return scope + "." + method + "(" + parameters + ")";
    }

    /** The keys of the methods that the call with this opening parenthesis can mean. */
    private static Set<String> calledKeys(List<Token> tokens, int open, String scope, String method) {
        return Set.of(methodKey(scope, method, argumentCount(tokens, open)), methodKey(scope, method, VARIABLE_ARITY));
    }

    private static int argumentCount(List<Token> tokens, int open) {
        int close = JavaTokens.matching(tokens, open);
        int count = 0;
        for (int start = open + 1; start < close; start = declaratorEnd(tokens, start, close) + 1) {
            count++;
        }
        return count;
    }

    /** The local or field that the name at {@code index} refers to. A local hides only the unqualified name. */
    private Optional<String> variableKey(List<Token> tokens, int index, Method method, Names names) {
        String variable = tokens.get(index).text();
        return isLocal(tokens, index, method)
                ? Optional.of(names.scope() + "@" + method.locals.get(variable))
                : receiverScope(tokens, index, names).map(scope -> scope + "." + variable);
    }

    private static boolean isLocal(List<Token> tokens, int index, Method method) {
        return method.locals.containsKey(tokens.get(index).text()) && !tokens.get(index - 1).is(".");
    }

    private boolean isShown(Deque<Call> calls, int statementDepth, Set<String> owners) {
        int depth = calls.size();
        for (Call call : calls) {
            if (call.message()) {
                return true;
            }
            if (depth <= statementDepth) {
                break;
            }
            if (!TEXT_BUILDERS.contains(call.method)) {
                return false;
            }
            depth--;
        }
        return owners.stream().anyMatch(shown::contains);
    }

    private void traceText(List<Token> tokens, Visit visit) {
        int index = visit.index();
        Token token = tokens.get(index);
        boolean readFrom = tokens.get(index + 1).is(".") && !TEXT_BUILDERS.contains(tokens.get(index + 2).text());
        if (!visit.shown() || token.kind() != Kind.IDENT || readFrom) {
            return;
        }
        if (tokens.get(index + 1).is("(")) {
            receiverScope(tokens, index, visit.names()).ifPresent(scope ->
                    shown.addAll(calledKeys(tokens, index + 1, scope, token.text())));
            return;
        }
        variableKey(tokens, index, visit.method(), visit.names()).ifPresent(shown::add);
        Integer parameter = visit.method().textParameters.get(token.text());
        if (parameter != null && isLocal(tokens, index, visit.method())) {
            shownArguments.computeIfAbsent(visit.method().key(), _ -> new HashSet<>()).add(parameter);
        }
    }

    private Optional<String> receiverScope(List<Token> tokens, int index, Names names) {
        if (index >= 2 && tokens.get(index - 1).is(".") && !tokens.get(index - 2).is("this")) {
            return Optional.ofNullable(topLevelTypes.get(tokens.get(index - 2).text()));
        }
        String imported = names.staticImports().get(tokens.get(index).text());
        return Optional.ofNullable(imported == null ? names.scope() : topLevelTypes.get(imported));
    }

    List<Mention> inPlayerText(List<Token> tokens) {
        List<Mention> mentions = new ArrayList<>();
        if (mention == null) {
            return mentions;
        }
        walk(tokens, visit -> {
            Token token = tokens.get(visit.index());
            if (!visit.shown()) {
                return;
            }
            if (token.kind() == Kind.STRING) {
                String text = visit.helpLine() ? CONFIG_COMMAND.matcher(token.text()).replaceAll("") : token.text();
                mentionIn(text).ifPresent(key -> mentions.add(new Mention(token.line(), key)));
            } else if (visit.index() >= 2 && !isLocal(tokens, visit.index(), visit.method())) {
                String type = tokens.get(visit.index() - 1).is(".") ? tokens.get(visit.index() - 2).text()
                        : visit.names().staticImports().get(token.text());
                String key = constants.get(type + "." + token.text());
                if (key != null && RAW_KEY.matcher(key).matches()) {
                    mentions.add(new Mention(token.line(), key));
                }
            }
        });
        return mentions;
    }

    private static Optional<Method> methodAt(List<Token> tokens, int bodyOpen, String scope) {
        int close = bodyOpen - 1;
        while (close > 0 && (tokens.get(close).kind() == Kind.IDENT || tokens.get(close).is(",")
                || tokens.get(close).is("."))) {
            close--;
        }
        if (close < 1 || !tokens.get(close).is(")")) {
            return Optional.empty();
        }
        int open = openingOf(tokens, close);
        if (open < 2 || tokens.get(open - 1).kind() != Kind.IDENT
                || CONTROL_KEYWORDS.contains(tokens.get(open - 1).text()) || tokens.get(open - 2).is("new")
                || tokens.get(open - 2).is(".")) {
            return Optional.empty();
        }
        Method method = new Method(scope, tokens.get(open - 1).text());
        int start = open + 1;
        for (int position = 0; start < close; position++) {
            int end = declaratorEnd(tokens, start, close);
            String name = tokens.get(end - 1).text();
            method.locals.put(name, end - 1);
            if (end - 2 >= start && TEXT_TYPES.contains(tokens.get(end - 2).text())) {
                method.textParameters.put(name, position);
            }
            method.parameters++;
            method.variableArity |= end - 2 >= start && (tokens.get(end - 2).is("...") || tokens.get(end - 2).is("."));
            start = end + 1;
        }
        return Optional.of(method);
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
        Matcher matcher = mention.matcher(text);
        return matcher.find() ? Optional.of(matcher.group()) : Optional.empty();
    }

    private Call callAt(List<Token> tokens, int open, Names names) {
        if (open == 0 || tokens.get(open - 1).kind() != Kind.IDENT) {
            return new Call("", "", false, Set.of());
        }
        int name = open - 1;
        String receiver = "";
        int before = name - 1;
        if (before >= 1 && tokens.get(before).is(".")) {
            int end = before - 1;
            if (tokens.get(end).is(")")) {
                int inner = openingOf(tokens, end);
                receiver = inner > 0 ? tokens.get(inner - 1).text() : "";
            } else {
                receiver = tokens.get(end).text();
            }
        }
        while (before >= 1 && tokens.get(before).is(".") && tokens.get(before - 1).kind() == Kind.IDENT) {
            before -= 2;
        }
        String method = tokens.get(name).text();
        boolean annotation = before >= 0 && tokens.get(before).is("@");
        boolean exception = before >= 0 && tokens.get(before).is("new")
                && (method.endsWith("Exception") || method.endsWith("Error"));
        Set<Integer> arguments = receiverScope(tokens, name, names)
                .map(owner -> calledKeys(tokens, open, owner, method).stream()
                        .flatMap(key -> shownArguments.getOrDefault(key, Set.of()).stream()).collect(Collectors.toSet()))
                .orElse(Set.of());
        return new Call(method, receiver, annotation || exception || LOGGER.matcher(receiver).matches(),
                arguments);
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

    public List<Mention> inLanguageFile(String json) {
        List<Mention> mentions = new ArrayList<>();
        Matcher entry = LANG_ENTRY.matcher(json);
        while (mention != null && entry.find()) {
            int line = 1 + (int) json.substring(0, entry.start(2)).chars().filter(symbol -> symbol == '\n').count();
            mentionIn(entry.group(2)).ifPresent(key -> mentions.add(new Mention(line, key)));
        }
        return mentions;
    }
}
