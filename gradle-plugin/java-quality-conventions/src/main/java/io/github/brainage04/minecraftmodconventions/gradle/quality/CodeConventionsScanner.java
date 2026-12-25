package io.github.brainage04.minecraftmodconventions.gradle.quality;

import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Kind;
import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Lexed;
import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Token;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class CodeConventionsScanner {
    public enum Rule {
        MIXIN_MEMBER(false),
        INJECTOR_NAME(false),
        EXTENSION_MEMBER(false),
        STRING_ID(false),
        CONFIG_KEY_TEXT(false),
        LOGGER_NAME(true),
        KEY_CATEGORY(true),
        BOXED_COLLECTION(true);

        private final boolean hint;

        Rule(boolean hint) {
            this.hint = hint;
        }

        public boolean isHint() {
            return hint;
        }
    }

    public record Finding(int line, Rule rule, String message, boolean missingReason) {
    }

    static final Set<String> INJECTORS = Set.of(
            "Inject", "Redirect", "ModifyArg", "ModifyArgs", "ModifyVariable", "ModifyConstant",
            "ModifyExpressionValue", "ModifyReceiver", "ModifyReturnValue",
            "WrapOperation", "WrapWithCondition", "WrapMethod");
    static final Set<String> BOUND_TO_TARGET = Set.of("Shadow", "Accessor", "Invoker", "Overwrite", "Override");
    private static final Pattern CALLBACK_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*\\$[A-Za-z][A-Za-z0-9]*");
    private static final Set<String> TYPE_KEYWORDS = Set.of("class", "interface", "enum", "record");

    private static final Set<String> IDENTIFIER_TYPES = Set.of("Identifier", "ResourceLocation");
    private static final Set<String> IDENTIFIER_FACTORIES = Set.of(
            "fromNamespaceAndPath", "withDefaultNamespace", "parse", "tryParse", "tryBuild");
    private static final Set<String> IDENTIFIER_INSTANCE_METHODS = Set.of("withPath", "withPrefix", "withSuffix");
    private static final Set<String> ID_SETTERS = Set.of("id", "setId", "withId");
    private static final Pattern ID_NAME = Pattern.compile("(?:[A-Z0-9_]*_ID|[a-z][A-Za-z0-9]*Id|id|ID)");
    private static final Set<String> MOD_ID_NAMES = Set.of("MOD_ID", "MODID", "modId", "modid", "NAMESPACE");
    private static final Set<String> LOGGER_ID_NAMES = Set.of("MOD_ID", "MODID", "modId", "modid");
    private static final String KEY_CATEGORY_PATH = "keys";
    private static final Pattern NOT_LOWERCASE_UNDERSCORE = Pattern.compile("[A-Z \\-]");
    private static final Pattern TEMPLATE_CHARACTER = Pattern.compile("[%{}$]");

    private static final Set<String> BOXED_NUMBERS =
            Set.of("Integer", "Long", "Double", "Float", "Short", "Byte");
    private static final Set<String> COLLECTIONS = Set.of(
            "List", "ArrayList", "LinkedList", "Set", "HashSet", "LinkedHashSet", "TreeSet", "SortedSet",
            "NavigableSet", "Map", "HashMap", "LinkedHashMap", "TreeMap", "SortedMap", "NavigableMap",
            "ConcurrentHashMap", "Collection", "Deque", "ArrayDeque", "Queue", "PriorityQueue");

    private final String memberPrefix;
    private final ConfigKeys configKeys;

    public CodeConventionsScanner(String modId, ConfigKeys configKeys) {
        this.memberPrefix = codePrefix(modId);
        this.configKeys = configKeys;
    }

    public static String codePrefix(String modId) {
        StringBuilder prefix = new StringBuilder();
        for (int index = 0; index < modId.length(); index++) {
            char character = modId.charAt(index);
            boolean legal = index == 0 ? Character.isJavaIdentifierStart(character)
                    : Character.isJavaIdentifierPart(character);
            prefix.append(legal ? character : '_');
        }
        return prefix.append('$').toString();
    }

    public List<Finding> scan(List<String> lines) {
        Lexed lexed = JavaTokens.lex(lines);
        List<Token> tokens = lexed.tokens();
        List<Finding> raw = new ArrayList<>();
        scanTypes(tokens, 0, tokens.size(), raw);
        scanStringIds(tokens, raw);
        scanLoggerNames(tokens, raw);
        scanKeyCategories(tokens, raw);
        scanBoxedCollections(tokens, raw);
        configKeys.inPlayerText(tokens).forEach(mention -> raw.add(configKeyText(mention)));
        return applyOptOuts(raw, lexed.optOuts());
    }

    public List<Finding> scanLanguageFile(List<String> lines) {
        return configKeys.inLanguageFile(String.join("\n", lines)).stream().map(CodeConventionsScanner::configKeyText).toList();
    }

    private static Finding configKeyText(ConfigKeys.Mention mention) {
        return new Finding(mention.line(), Rule.CONFIG_KEY_TEXT, "Player text names the config key `" + mention.key()
                + "`. Say what the setting does in plain words.", false);
    }

    private static List<Finding> applyOptOuts(List<Finding> raw, Map<Integer, String> optOuts) {
        List<Finding> findings = new ArrayList<>();
        for (Finding finding : raw) {
            String own = optOuts.get(finding.line());
            String above = optOuts.get(finding.line() - 1);
            boolean reasoned = (own != null && !own.isEmpty()) || (above != null && !above.isEmpty());
            if (!reasoned) {
                boolean marked = own != null || above != null;
                findings.add(new Finding(finding.line(), finding.rule(), finding.message(), marked));
            }
        }
        findings.sort((a, b) -> Integer.compare(a.line(), b.line()));
        return findings;
    }

    private void scanTypes(List<Token> tokens, int from, int to, List<Finding> findings) {
        int index = from;
        while (index < to) {
            int headerStart = index;
            int paren = 0;
            while (index < to && !(paren == 0 && (tokens.get(index).is("{") || tokens.get(index).is(";")))) {
                Token token = tokens.get(index);
                if (token.is("(")) {
                    paren++;
                } else if (token.is(")")) {
                    paren--;
                }
                index++;
            }
            if (index >= to) {
                return;
            }
            if (tokens.get(index).is(";")) {
                index++;
                continue;
            }
            int close = JavaTokens.matching(tokens, index);
            Declaration header = readHeader(tokens, headerStart, index);
            if (header.typeKeyword != null && !header.annotationType && header.typeName != null) {
                boolean classLike = header.typeKeyword.equals("class") || header.typeKeyword.equals("interface");
                boolean mixin = classLike && header.annotations.contains("Mixin");
                boolean extension = header.typeKeyword.equals("interface") && header.typeName.endsWith("Extension");
                if (mixin) {
                    scanMixinMembers(tokens, index + 1, close, header.typeName, findings);
                } else if (extension) {
                    scanExtensionMembers(tokens, index + 1, close, header.typeName, findings);
                }
                scanTypes(tokens, index + 1, close, findings);
            }
            index = close + 1;
        }
    }

    private static final class Declaration {
        final List<String> annotations = new ArrayList<>();
        String typeKeyword;
        String typeName;
        boolean annotationType;
        Token methodName;
        Token fieldName;
        int end;
    }

    private static Declaration readHeader(List<Token> tokens, int from, int to) {
        Declaration declaration = new Declaration();
        int index = from;
        int angle = 0;
        while (index < to) {
            Token token = tokens.get(index);
            if (token.is("@") && index + 1 < to && tokens.get(index + 1).kind() == Kind.IDENT) {
                if (tokens.get(index + 1).is("interface")) {
                    declaration.annotationType = true;
                    index += 2;
                    continue;
                }
                int name = index + 1;
                while (name + 2 < to && tokens.get(name + 1).is(".") && tokens.get(name + 2).kind() == Kind.IDENT) {
                    name += 2;
                }
                declaration.annotations.add(tokens.get(name).text());
                index = name + 1;
                if (index < to && tokens.get(index).is("(")) {
                    index = JavaTokens.matching(tokens, index) + 1;
                }
                continue;
            }
            if (declaration.typeKeyword == null && token.kind() == Kind.IDENT
                    && TYPE_KEYWORDS.contains(token.text())
                    && index + 1 < to && tokens.get(index + 1).kind() == Kind.IDENT) {
                declaration.typeKeyword = token.text();
                declaration.typeName = tokens.get(index + 1).text();
                break;
            }
            if (token.is("{")) {
                break;
            }
            if (token.is("(") && index > from) {
                declaration.methodName = tokens.get(index - 1);
                break;
            }
            if (token.is("<") && isTypeArguments(tokens, index)) {
                angle++;
            } else if (token.is(">") && angle > 0) {
                angle--;
            }
            boolean declaratorEnd = token.is("=") || token.is(";") || (token.is(",") && angle == 0);
            if (declaratorEnd && index > from) {
                declaration.fieldName = tokens.get(index - 1);
                break;
            }
            index++;
        }
        declaration.end = index;
        return declaration;
    }

    private void scanMixinMembers(List<Token> tokens, int from, int to, String typeName, List<Finding> findings) {
        for (Member member : members(tokens, from, to, typeName)) {
            boolean injector = member.annotations.stream().anyMatch(INJECTORS::contains);
            if (injector) {
                if (!CALLBACK_NAME.matcher(member.name.text()).matches()
                        || member.name.text().startsWith(memberPrefix)) {
                    findings.add(new Finding(member.name.line(), Rule.INJECTOR_NAME,
                            "Injection callback `" + member.name.text() + "` should be named `target$purpose`, "
                                    + "such as `update$head` or `handleLogin$tail`.", false));
                }
            } else if (member.annotations.stream().noneMatch(BOUND_TO_TARGET::contains)) {
                boolean unique = member.annotations.contains("Unique");
                boolean prefixed = member.name.text().startsWith(memberPrefix);
                if (!unique || !prefixed) {
                    String missing = !unique && !prefixed ? "`@Unique` and the `" + memberPrefix + "` prefix"
                            : !unique ? "`@Unique`" : "the `" + memberPrefix + "` prefix";
                    findings.add(new Finding(member.name.line(), Rule.MIXIN_MEMBER,
                            "Member `" + member.name.text() + "` added by a mixin needs " + missing + ".", false));
                }
            }
        }
    }

    private void scanExtensionMembers(List<Token> tokens, int from, int to, String typeName, List<Finding> findings) {
        for (Member member : members(tokens, from, to, typeName)) {
            if (member.method && !member.name.text().startsWith(memberPrefix)) {
                findings.add(new Finding(member.name.line(), Rule.EXTENSION_MEMBER,
                        "Method `" + member.name.text() + "` of the extension interface `" + typeName
                                + "` needs the `" + memberPrefix + "` prefix.", false));
            }
        }
    }

    private record Member(Token name, boolean method, List<String> annotations) {
    }

    private static List<Member> members(List<Token> tokens, int from, int to, String typeName) {
        List<Member> members = new ArrayList<>();
        int index = from;
        while (index < to) {
            Declaration header = readHeader(tokens, index, to);
            int end = header.end;
            if (header.typeKeyword != null) {
                index = skipBody(tokens, end, to);
            } else if (header.methodName != null) {
                int afterParameters = JavaTokens.matching(tokens, end) + 1;
                while (afterParameters < to && !tokens.get(afterParameters).is("{")
                        && !tokens.get(afterParameters).is(";")) {
                    afterParameters++;
                }
                if (!header.methodName.text().equals(typeName)) {
                    members.add(new Member(header.methodName, true, header.annotations));
                }
                index = afterParameters < to && tokens.get(afterParameters).is("{")
                        ? JavaTokens.matching(tokens, afterParameters) + 1
                        : afterParameters + 1;
            } else if (header.fieldName != null) {
                members.add(new Member(header.fieldName, false, header.annotations));
                List<Token> declarators = new ArrayList<>();
                index = collectDeclarators(tokens, end, to, declarators);
                for (Token declarator : declarators) {
                    members.add(new Member(declarator, false, header.annotations));
                }
            } else if (end < to && tokens.get(end).is("{")) {
                index = JavaTokens.matching(tokens, end) + 1;
            } else {
                index = end + 1;
            }
        }
        return members;
    }

    private static int skipBody(List<Token> tokens, int from, int to) {
        int index = from;
        while (index < to && !tokens.get(index).is("{")) {
            index = tokens.get(index).is("(") ? JavaTokens.matching(tokens, index) + 1 : index + 1;
        }
        return index < to ? JavaTokens.matching(tokens, index) + 1 : to;
    }

    static int collectDeclarators(List<Token> tokens, int from, int to, List<Token> names) {
        int angle = 0;
        int index = from;
        while (index < to && !tokens.get(index).is(";")) {
            Token token = tokens.get(index);
            if (token.is("(") || token.is("{") || token.is("[")) {
                index = JavaTokens.matching(tokens, index) + 1;
                continue;
            }
            if (token.is("<") && isTypeArguments(tokens, index)) {
                angle++;
            } else if (token.is(">") && angle > 0) {
                angle--;
            } else if (token.is(",") && angle == 0 && index + 1 < to && tokens.get(index + 1).kind() == Kind.IDENT) {
                names.add(tokens.get(index + 1));
            }
            index++;
        }
        return index + 1;
    }

    private static boolean isTypeArguments(List<Token> tokens, int open) {
        int depth = 0;
        for (int index = open; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            if (token.is("<")) {
                depth++;
            } else if (token.is(">")) {
                depth--;
                if (depth == 0) {
                    return true;
                }
            } else if (token.is("(") && isAnnotationName(tokens, index - 1)) {
                index = JavaTokens.matching(tokens, index);
            } else if (!(token.kind() == Kind.IDENT || token.is(",") || token.is(".") || token.is("?")
                    || token.is("&") || token.is("[") || token.is("]") || token.is("@"))) {
                return false;
            }
        }
        return false;
    }

    private static boolean isAnnotationName(List<Token> tokens, int last) {
        int index = last;
        while (index >= 2 && tokens.get(index - 1).is(".") && tokens.get(index - 2).kind() == Kind.IDENT) {
            index -= 2;
        }
        return index >= 1 && tokens.get(last).kind() == Kind.IDENT && tokens.get(index - 1).is("@");
    }

    private void scanLoggerNames(List<Token> tokens, List<Finding> findings) {
        for (int index = 0; index + 3 < tokens.size(); index++) {
            Token token = tokens.get(index);
            if (token.kind() != Kind.IDENT || !token.is("getLogger") || !tokens.get(index + 1).is("(")) {
                continue;
            }
            int close = JavaTokens.matching(tokens, index + 1);
            if (close <= index + 2 || !tokens.get(close).is(")")) {
                continue;
            }
            Token last = tokens.get(close - 1);
            if (last.kind() != Kind.IDENT || !LOGGER_ID_NAMES.contains(last.text())) {
                continue;
            }
            boolean qualified = true;
            for (int part = index + 2; part < close; part++) {
                Token current = tokens.get(part);
                boolean isName = (part - (index + 2)) % 2 == 0;
                if (isName ? current.kind() != Kind.IDENT : !current.is(".")) {
                    qualified = false;
                    break;
                }
            }
            if (qualified) {
                findings.add(new Finding(last.line(), Rule.LOGGER_NAME,
                        "Logger name uses `" + last.text()
                                + "`; use `MOD_NAME` so the log shows the mod's display name.", false));
            }
        }
    }

    private void scanKeyCategories(List<Token> tokens, List<Finding> findings) {
        for (int index = 0; index + 4 < tokens.size(); index++) {
            if (!tokens.get(index).is("KeyMapping") || !tokens.get(index + 1).is(".")
                    || !tokens.get(index + 2).is("Category")) {
                continue;
            }
            int open;
            if (tokens.get(index + 3).is("(")) {
                open = index + 3;
            } else if (index + 5 < tokens.size() && tokens.get(index + 3).is(".")
                    && tokens.get(index + 4).is("register") && tokens.get(index + 5).is("(")) {
                open = index + 5;
            } else {
                continue;
            }
            int close = JavaTokens.matching(tokens, open);
            scanCategoryIdentifier(tokens, open + 1, close, findings);
        }
    }

    private void scanCategoryIdentifier(List<Token> tokens, int from, int to, List<Finding> findings) {
        for (int index = from; index + 3 < to; index++) {
            if (!IDENTIFIER_TYPES.contains(tokens.get(index).text()) || !tokens.get(index + 1).is(".")) {
                continue;
            }
            String factory = tokens.get(index + 2).text();
            if (!IDENTIFIER_FACTORIES.contains(factory) || !tokens.get(index + 3).is("(")) {
                continue;
            }
            int open = index + 3;
            int close = JavaTokens.matching(tokens, open);
            List<int[]> arguments = argumentRanges(tokens, open, close);
            if (arguments.isEmpty()) {
                continue;
            }
            int[] argument = arguments.get(lastArgument(factory) ? arguments.size() - 1 : 0);
            if (argument[1] - argument[0] == 1 && tokens.get(argument[0]).kind() == Kind.STRING) {
                Token literal = tokens.get(argument[0]);
                String path = literal.text();
                int colon = path.indexOf(':');
                if (colon >= 0) {
                    path = path.substring(colon + 1);
                }
                if (!path.equals(KEY_CATEGORY_PATH) && !TEMPLATE_CHARACTER.matcher(path).find()) {
                    findings.add(new Finding(literal.line(), Rule.KEY_CATEGORY,
                            "Keybind category id ends with \"" + path + "\"; use \"" + KEY_CATEGORY_PATH
                                    + "\" so every mod's keys sit in one category.", false));
                }
            }
        }
    }

    private static List<int[]> argumentRanges(List<Token> tokens, int open, int close) {
        List<int[]> arguments = new ArrayList<>();
        int start = open + 1;
        for (int index = open + 1; index <= close; index++) {
            Token token = tokens.get(index);
            if (index < close && (token.is("(") || token.is("{") || token.is("["))) {
                index = JavaTokens.matching(tokens, index);
            } else if (index == close || token.is(",")) {
                if (index > start) {
                    arguments.add(new int[] {start, index});
                }
                start = index + 1;
            }
        }
        return arguments;
    }

    private void scanStringIds(List<Token> tokens, List<Finding> findings) {
        for (int index = 0; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            if (token.kind() != Kind.IDENT) {
                continue;
            }
            if (IDENTIFIER_TYPES.contains(token.text()) && index + 3 < tokens.size()
                    && tokens.get(index + 1).is(".") && tokens.get(index + 2).kind() == Kind.IDENT
                    && IDENTIFIER_FACTORIES.contains(tokens.get(index + 2).text())
                    && tokens.get(index + 3).is("(")) {
                checkCallArgument(tokens, index + 3, lastArgument(tokens.get(index + 2).text()), findings);
            } else if ((ID_SETTERS.contains(token.text()) || (IDENTIFIER_INSTANCE_METHODS.contains(token.text())
                    && index > 0 && tokens.get(index - 1).is("."))) && index + 1 < tokens.size()
                    && tokens.get(index + 1).is("(")) {
                checkCallArgument(tokens, index + 1, false, findings);
            } else if (ID_NAME.matcher(token.text()).matches() && !MOD_ID_NAMES.contains(token.text())
                    && index + 2 < tokens.size() && tokens.get(index + 1).is("=")
                    && tokens.get(index + 2).kind() == Kind.STRING
                    && index + 3 < tokens.size()
                    && (tokens.get(index + 3).is(";") || tokens.get(index + 3).is(",") || tokens.get(index + 3).is(")"))) {
                checkLiteral(tokens.get(index + 2), findings);
            }
        }
    }

    private static boolean lastArgument(String factory) {
        return factory.equals("fromNamespaceAndPath") || factory.equals("tryBuild");
    }

    private void checkCallArgument(List<Token> tokens, int open, boolean last, List<Finding> findings) {
        int close = JavaTokens.matching(tokens, open);
        List<int[]> arguments = new ArrayList<>();
        int start = open + 1;
        for (int index = open + 1; index <= close; index++) {
            Token token = tokens.get(index);
            if (index < close && (token.is("(") || token.is("{") || token.is("["))) {
                index = JavaTokens.matching(tokens, index);
            } else if (index == close || token.is(",")) {
                if (index > start) {
                    arguments.add(new int[] {start, index});
                }
                start = index + 1;
            }
        }
        if (arguments.isEmpty()) {
            return;
        }
        int[] argument = last ? arguments.get(arguments.size() - 1) : arguments.get(0);
        if (argument[1] - argument[0] == 1 && tokens.get(argument[0]).kind() == Kind.STRING) {
            checkLiteral(tokens.get(argument[0]), findings);
        }
    }

    private void checkLiteral(Token literal, List<Finding> findings) {
        String value = literal.text();
        String path = value.substring(value.indexOf(':') + 1);
        if (!TEMPLATE_CHARACTER.matcher(value).find() && NOT_LOWERCASE_UNDERSCORE.matcher(path).find()) {
            findings.add(new Finding(literal.line(), Rule.STRING_ID,
                    "Internal id \"" + value + "\" should be lowercase with underscores between words.", false));
        }
    }

    private void scanBoxedCollections(List<Token> tokens, List<Finding> findings) {
        for (int index = 0; index + 1 < tokens.size(); index++) {
            Token token = tokens.get(index);
            if (token.kind() != Kind.IDENT || !COLLECTIONS.contains(token.text()) || !tokens.get(index + 1).is("<")) {
                continue;
            }
            String boxed = boxedArgument(tokens, index + 1);
            if (boxed != null) {
                findings.add(new Finding(token.line(), Rule.BOXED_COLLECTION,
                        token.text() + " of boxed " + boxed + " is a Fastutil candidate "
                                + "(for example Int2ObjectMap, Object2IntMap, IntList or LongSet) when it is used "
                                + "repeatedly in game code.", false));
            }
        }
    }

    private static String boxedName(List<Token> tokens, int from, int to) {
        int length = to - from;
        if (length == 5 && tokens.get(from).is("java") && tokens.get(from + 1).is(".")
                && tokens.get(from + 2).is("lang") && tokens.get(from + 3).is(".")) {
            return BOXED_NUMBERS.contains(tokens.get(from + 4).text()) ? tokens.get(from + 4).text() : null;
        }
        return length == 1 && BOXED_NUMBERS.contains(tokens.get(from).text()) ? tokens.get(from).text() : null;
    }

    private static String boxedArgument(List<Token> tokens, int open) {
        int depth = 0;
        int argumentStart = open + 1;
        for (int index = open; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            if (token.is("<")) {
                depth++;
            } else if (token.is(">") || (depth == 1 && token.is(","))) {
                String boxed = depth == 1 ? boxedName(tokens, argumentStart, index) : null;
                if (boxed != null) {
                    return boxed;
                }
                if (token.is(">")) {
                    depth--;
                }
                if (depth == 0) {
                    return null;
                }
                argumentStart = index + 1;
            } else if (token.is(";") || token.is("{") || token.is("(") || token.is("=")) {
                return null;
            }
        }
        return null;
    }
}
