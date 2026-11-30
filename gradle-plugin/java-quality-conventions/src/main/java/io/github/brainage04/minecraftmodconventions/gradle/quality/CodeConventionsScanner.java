package io.github.brainage04.minecraftmodconventions.gradle.quality;

import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Kind;
import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Lexed;
import io.github.brainage04.minecraftmodconventions.gradle.quality.JavaTokens.Token;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Finds the mixin, naming and collection conventions that Checkstyle cannot express: members a mixin adds, the names
 * of injection callbacks, internal string identifiers and collections of boxed numbers. The conventions are the ones
 * of the fabric-26-3 skill; every rule keeps to what a token scan can decide and leaves the rest to review.
 */
public final class CodeConventionsScanner {
    /** When a rule fails the build; the tier is the fleet's hit count, measured, not a judgement of importance. */
    public enum Severity {
        /** No mod of the fleet breaks the rule, so it fails whatever {@code strictStyle} says. */
        ALWAYS,
        /** Existing mods still break it: a warning until {@code strictStyle} is on. */
        STRICT_STYLE,
        /** Only a hint, because the code cannot tell a hot path from a cold one. */
        NEVER
    }

    public enum Rule {
        MIXIN_MEMBER(Severity.STRICT_STYLE),
        INJECTOR_NAME(Severity.STRICT_STYLE),
        EXTENSION_MEMBER(Severity.ALWAYS),
        STRING_ID(Severity.ALWAYS),
        BOXED_COLLECTION(Severity.NEVER);

        private final Severity severity;

        Rule(Severity severity) {
            this.severity = severity;
        }

        /** Whether a finding of this rule fails the build, given the {@code strictStyle} switch. */
        public boolean fails(boolean strictStyle) {
            return severity == Severity.ALWAYS || (severity == Severity.STRICT_STYLE && strictStyle);
        }
    }

    /** A finding at a 1-based line; {@code missingReason} when an opt-out marker covers it without a reason. */
    public record Finding(int line, Rule rule, String message, boolean missingReason) {
    }

    /** Annotations whose method is a callback that Mixin calls from the target, which a mod names. */
    static final Set<String> INJECTORS = Set.of(
            "Inject", "Redirect", "ModifyArg", "ModifyArgs", "ModifyVariable", "ModifyConstant",
            "ModifyExpressionValue", "ModifyReceiver", "ModifyReturnValue",
            "WrapOperation", "WrapWithCondition", "WrapMethod");
    /** Members that Mixin binds to the target by name or signature, or that implement an interface. */
    static final Set<String> BOUND_TO_TARGET = Set.of("Shadow", "Accessor", "Invoker", "Overwrite", "Override");
    private static final Pattern CALLBACK_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*\\$[A-Za-z][A-Za-z0-9]*");
    private static final Set<String> TYPE_KEYWORDS = Set.of("class", "interface", "enum", "record");

    private static final Set<String> IDENTIFIER_TYPES = Set.of("Identifier", "ResourceLocation");
    /** Factories whose last string argument is the path (or {@code namespace:path}) of an identifier. */
    private static final Set<String> IDENTIFIER_FACTORIES = Set.of(
            "fromNamespaceAndPath", "withDefaultNamespace", "parse", "tryParse", "tryBuild");
    /** Instance methods of an identifier that take the new path, prefix or suffix as a string. */
    private static final Set<String> IDENTIFIER_INSTANCE_METHODS = Set.of("withPath", "withPrefix", "withSuffix");
    private static final Set<String> ID_SETTERS = Set.of("id", "setId", "withId");
    private static final Pattern ID_NAME = Pattern.compile("(?:[A-Z0-9_]*_ID|[a-z][A-Za-z0-9]*Id|id|ID)");
    /** The mod's own id may keep a hyphen, because it is the id Fabric and NeoForge know the mod by. */
    private static final Set<String> MOD_ID_NAMES = Set.of("MOD_ID", "MODID", "modId", "modid", "NAMESPACE");
    private static final Pattern NOT_LOWERCASE_UNDERSCORE = Pattern.compile("[A-Z \\-]");
    private static final Pattern TEMPLATE_CHARACTER = Pattern.compile("[%{}$]");

    private static final Set<String> BOXED_NUMBERS =
            Set.of("Integer", "Long", "Double", "Float", "Short", "Byte");
    private static final Set<String> COLLECTIONS = Set.of(
            "List", "ArrayList", "LinkedList", "Set", "HashSet", "LinkedHashSet", "TreeSet", "SortedSet",
            "NavigableSet", "Map", "HashMap", "LinkedHashMap", "TreeMap", "SortedMap", "NavigableMap",
            "ConcurrentHashMap", "Collection", "Deque", "ArrayDeque", "Queue", "PriorityQueue");

    private final String memberPrefix;

    /** @param modId the {@code mod_id}; the member prefix is it with every character a Java name cannot hold as {@code _} */
    public CodeConventionsScanner(String modId) {
        this.memberPrefix = codePrefix(modId);
    }

    /** {@code modid$} for the mod id {@code mod-id}: characters illegal in a Java identifier become underscores. */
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
        scanBoxedCollections(tokens, raw);
        return applyOptOuts(raw, lexed.optOuts());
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

    // ---- mixin and extension members -------------------------------------------------------------------------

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

    /** What the tokens before a body say about the declaration that owns it. */
    private static final class Declaration {
        final List<String> annotations = new ArrayList<>();
        String typeKeyword;
        String typeName;
        boolean annotationType;
        /** The token before the first {@code (} outside an annotation, or null. */
        Token methodName;
        /** The token before the first {@code =}, {@code ;} or {@code ,} when no {@code (} came first. */
        Token fieldName;
        /** The index after the declaration's header: the {@code (}, {@code =}, {@code ;} or {@code {}. */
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

    /** The fields and methods declared directly in a type body, skipping constructors, initializers and nested types. */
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

    /**
     * The index after the {@code ;} that ends a field declaration whose first declarator ended at {@code from}, with
     * the tokens that name its other declarators ({@code int a, b = 1;} has {@code b}) added to {@code names}.
     */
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

    // ---- string identifiers ----------------------------------------------------------------------------------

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

    /** Checks the first, or the last, argument of the call whose {@code (} is at {@code open} when it is one literal. */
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
        // The namespace is the mod id or a vanilla one and may hold a hyphen (validNamespaceChar,
        // Identifier.java:266 in the 26.4-snapshot-2 sources), so only the path is checked.
        String path = value.substring(value.indexOf(':') + 1);
        if (!TEMPLATE_CHARACTER.matcher(value).find() && NOT_LOWERCASE_UNDERSCORE.matcher(path).find()) {
            findings.add(new Finding(literal.line(), Rule.STRING_ID,
                    "Internal id \"" + value + "\" should be lowercase with underscores between words.", false));
        }
    }

    // ---- boxed number collections ----------------------------------------------------------------------------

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

    /** The boxed number among the top-level type arguments of the {@code <} at {@code open}, or null. */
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
