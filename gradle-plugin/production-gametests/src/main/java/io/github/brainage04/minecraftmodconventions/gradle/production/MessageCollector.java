package io.github.brainage04.minecraftmodconventions.gradle.production;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.ProtectionDomain;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Runs inside the game's JVM beside {@link TestServerAgent} and uses nothing but the JDK. Writes every chat, title and
 * action bar message that the mod's own code sends or shows, one per line: kind, answer, text and the colour of each
 * character of the text. The game's own translated messages are left out.
 *
 * <p>The game's classes cannot see this one, so the code added to them reaches it through a system property that holds
 * a {@link BiConsumer}.
 */
public final class MessageCollector implements ClassFileTransformer, BiConsumer<String, Object> {
    static final String CLASSES_FILE = "classes.txt";
    static final String TRANSLATIONS_FILE = "translations.properties";
    static final String MESSAGES_FILE = "messages.txt";
    static final String CHAT = "chat";
    static final String PLAYER = "player";
    private static final String PROFILE = "profile";
    static final String ACTION_BAR = "action bar";
    static final String TITLE = "title";
    static final String SUBTITLE = "subtitle";
    private static final String COMMAND = "command";
    private static final String PROPERTY = "minecraftmodconventions.messageCollector";
    /** The game's own form of a translation's arguments (TranslatableContents.java:53 in 26.3). */
    private static final Pattern PLACEHOLDER = Pattern.compile("%(?:(\\d+)\\$)?s|%%");
    /** The lines of one key press follow at once, but a busy computer can pause between two of them. */
    private static final long BURST_NANOS = 500_000_000L;
    /** Repeats a reply, which is checked where it goes to the sender, to the other operators. */
    private static final String ADMIN_ECHO = "chat.type.admin";
    /** Text without a colour of its own, which chat shows in white. */
    static final char NO_COLOUR = '.';
    /** A name that the game coloured itself, such as an item by its rarity. In grey it does not stand out as a value. */
    static final char GAME_COLOUR = '*';
    static final char OTHER_COLOUR = '#';
    private static final char GREY = '7';
    private static final char WHITE = 'f';
    /** The codes of the game's named colours, by their value (TextColor.java:14 in 26.3). */
    private static final Map<Integer, Character> COLOUR_CODES = Map.ofEntries(
            Map.entry(0x000000, '0'), Map.entry(0x0000AA, '1'), Map.entry(0x00AA00, '2'), Map.entry(0x00AAAA, '3'),
            Map.entry(0xAA0000, '4'), Map.entry(0xAA00AA, '5'), Map.entry(0xFFAA00, '6'), Map.entry(0xAAAAAA, '7'),
            Map.entry(0x555555, '8'), Map.entry(0x5555FF, '9'), Map.entry(0x55FF55, 'a'), Map.entry(0x55FFFF, 'b'),
            Map.entry(0xFF5555, 'c'), Map.entry(0xFF55FF, 'd'), Map.entry(0xFFFF55, 'e'), Map.entry(0xFFFFFF, 'f'));
    private static final String ITEM_FRAME = "chat.square_brackets";
    private static final Pattern NAMED_THING = Pattern.compile("(?:item|block|entity|enchantment)\\..+");
    private static final String GAME_LANGUAGE = "/assets/minecraft/lang/en_us.json";

    private static final ClassDesc COMPONENT = ClassDesc.of("net.minecraft.network.chat.Component");
    private static final ClassDesc PARSE_RESULTS = ClassDesc.of("com.mojang.brigadier.ParseResults");
    private static final ClassDesc COMMAND_SOURCE_STACK_TYPE = ClassDesc.of("net.minecraft.commands.CommandSourceStack");
    private static final ClassDesc PARSE_BOX_RESULT = ClassDesc.of("net.minecraft.commands.ParseBox$Result");
    private static final ClassDesc RESULT_CONSUMER = ClassDesc.of("com.mojang.brigadier.ResultConsumer");
    private static final ClassDesc CONSUMER = ClassDesc.of(BiConsumer.class.getName());
    private static final ClassDesc PROPERTIES = ClassDesc.of(Properties.class.getName());
    private static final MethodTypeDesc ONE_COMPONENT = MethodTypeDesc.of(ConstantDescs.CD_void, COMPONENT);
    private static final MethodTypeDesc WITH_SWITCH =
            MethodTypeDesc.of(ConstantDescs.CD_void, COMPONENT, ConstantDescs.CD_boolean);
    private static final String COMMAND_SOURCE_STACK = "net/minecraft/commands/CommandSourceStack";
    private static final String COMMAND_SOURCE = "net/minecraft/commands/CommandSource";
    /** It passes each message on to its player, where another hook reads it (ServerPlayer.java:350-370 in 26.3). */
    private static final String PLAYER_COMMAND_SOURCE = "net.minecraft.server.level.ServerPlayer$";
    private static final String SEND_SYSTEM_MESSAGE = "sendSystemMessage";
    private static final String PACKETS = "net/minecraft/network/protocol/game/Clientbound";
    private static final Set<String> COMMAND_RUNNERS =
            Set.of("com.mojang.brigadier.CommandDispatcher", "com.mojang.brigadier.context.ContextChain",
                    "net.minecraft.commands.Commands");

    private static final Map<String, List<Hook>> HOOKS = Map.ofEntries(
            Map.entry("net/minecraft/server/players/PlayerList", List.of(new Hook("placeNewPlayer",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("net.minecraft.network.Connection"),
                            ClassDesc.of("net.minecraft.server.level.ServerPlayer"),
                            ClassDesc.of("net.minecraft.server.network.CommonListenerCookie")), PLAYER))),
            Map.entry("net/minecraft/client/multiplayer/PlayerInfo", List.of(new Hook(ConstantDescs.INIT_NAME,
                    MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("com.mojang.authlib.GameProfile"),
                            ConstantDescs.CD_boolean), PROFILE))),
            Map.entry("net/minecraft/server/level/ServerPlayer", List.of(new Hook(SEND_SYSTEM_MESSAGE, WITH_SWITCH, CHAT))),
            Map.entry(PACKETS + "SetTitleTextPacket", List.of(new Hook(ConstantDescs.INIT_NAME, ONE_COMPONENT, TITLE))),
            Map.entry(PACKETS + "SetSubtitleTextPacket", List.of(new Hook(ConstantDescs.INIT_NAME, ONE_COMPONENT, SUBTITLE))),
            Map.entry(PACKETS + "SetActionBarTextPacket", List.of(new Hook(ConstantDescs.INIT_NAME, ONE_COMPONENT, ACTION_BAR))),
            Map.entry("net/minecraft/client/gui/components/ChatComponent", List.of(
                    new Hook("addClientSystemMessage", ONE_COMPONENT, CHAT),
                    new Hook("addServerSystemMessage", ONE_COMPONENT, CHAT))),
            Map.entry("net/minecraft/client/gui/Hud", List.of(
                    new Hook("setOverlayMessage", WITH_SWITCH, ACTION_BAR),
                    new Hook("setTitle", ONE_COMPONENT, TITLE),
                    new Hook("setSubtitle", ONE_COMPONENT, SUBTITLE))),
            Map.entry("net/minecraft/commands/Commands", List.of(new Hook("performCommand",
                    MethodTypeDesc.of(ConstantDescs.CD_void, COMMAND_SOURCE_STACK_TYPE, PARSE_BOX_RESULT,
                            ConstantDescs.CD_String), COMMAND))),
            Map.entry("com/mojang/brigadier/CommandDispatcher", List.of(new Hook("execute",
                    MethodTypeDesc.of(ConstantDescs.CD_int, PARSE_RESULTS), COMMAND))),
            Map.entry("com/mojang/brigadier/context/ContextChain", List.of(new Hook("executeAll",
                    MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_Object, RESULT_CONSUMER), COMMAND))));

    private final Set<String> modClasses;
    private final Path messages;
    private final Properties translations = new Properties();
    private String gameTexts;
    private final AtomicInteger commands = new AtomicInteger();
    private final AtomicInteger newAnswer = new AtomicInteger();
    private final Map<String, Integer> answers = new ConcurrentHashMap<>();
    private final Map<Integer, Burst> bursts = new ConcurrentHashMap<>();
    private final ThreadLocal<Integer> command = ThreadLocal.withInitial(() -> 0);

    private record Hook(String method, MethodTypeDesc type, String kind) {
    }

    private record Burst(int id, long nanos) {
    }

    private static final class Text {
        private final StringBuilder characters = new StringBuilder();
        private final StringBuilder colours = new StringBuilder();

        private void add(String text, char colour) {
            characters.append(text);
            colours.repeat(colour, text.length());
        }
    }

    private MessageCollector(Path directory) {
        try {
            modClasses = new HashSet<>(Files.readAllLines(directory.resolve(CLASSES_FILE)));
            messages = directory.resolve(MESSAGES_FILE);
            try (Reader reader = Files.newBufferedReader(directory.resolve(TRANSLATIONS_FILE))) {
                translations.load(reader);
            }
            Files.writeString(messages, "");
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    static MessageCollector install(Path directory) {
        MessageCollector collector = new MessageCollector(directory);
        System.getProperties().put(PROPERTY, collector);
        return collector;
    }

    @Override
    public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
        if (name == null || !HOOKS.containsKey(name) && !name.equals(COMMAND_SOURCE_STACK)) {
            return null;
        }
        try {
            return transform(loader, name, bytes);
        } catch (RuntimeException | Error failure) {
            // The JVM drops what a transformer throws, and the check would then pass without a message.
            failure.printStackTrace();
            Runtime.getRuntime().halt(1);
            throw failure;
        }
    }

    private static byte[] transform(ClassLoader loader, String name, byte[] bytes) {
        ClassFile classFile = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
                ClassHierarchyResolver.ofResourceParsing(loader).orElse(ClassHierarchyResolver.defaultResolver())));
        if (name.equals(COMMAND_SOURCE_STACK)) {
            return classFile.transformClass(classFile.parse(bytes), ClassTransform.transformingMethodBodies(
                    (code, element) -> {
                        if (element instanceof InvokeInstruction call
                                && call.owner().asInternalName().equals(COMMAND_SOURCE)
                                && call.name().equalsString(SEND_SYSTEM_MESSAGE)) {
                            int message = code.allocateLocal(TypeKind.REFERENCE);
                            int receiver = code.allocateLocal(TypeKind.REFERENCE);
                            code.astore(message).dup().astore(receiver);
                            report(code, builder -> builder.ldc(CHAT), builder -> builder.aload(receiver), message);
                            code.aload(message);
                        }
                        code.with(element);
                    }));
        }
        ClassTransform transform = ClassTransform.ACCEPT_ALL;
        for (Hook hook : HOOKS.get(name)) {
            transform = transform.andThen(ClassTransform.transformingMethodBodies(
                    method -> method.methodName().equalsString(hook.method())
                            && method.methodTypeSymbol().equals(hook.type()),
                    new CodeTransform() {
                        @Override
                        public void atStart(CodeBuilder code) {
                            report(code, builder -> loadKind(builder, hook), builder -> loadReceiver(builder, hook),
                                    code.parameterSlot(hook.kind().equals(PLAYER) ? 1 : 0));
                        }

                        @Override
                        public void accept(CodeBuilder code, CodeElement element) {
                            code.with(element);
                        }
                    }));
        }
        return classFile.transformClass(classFile.parse(bytes), transform);
    }

    private static void loadKind(CodeBuilder code, Hook hook) {
        if (hook.method().equals(SEND_SYSTEM_MESSAGE)) {
            code.iload(code.parameterSlot(1))
                    .ifThenElse(overlay -> overlay.ldc(ACTION_BAR), chat -> chat.ldc(CHAT));
        } else {
            code.ldc(hook.kind());
        }
    }

    /** Only a chat message has a receiver that matters, and a constructor cannot pass its unfinished object on. */
    private static void loadReceiver(CodeBuilder code, Hook hook) {
        if (hook.kind().equals(CHAT)) {
            code.aload(0);
        } else {
            code.aconst_null();
        }
    }

    private static void report(
            CodeBuilder code, Consumer<CodeBuilder> kind, Consumer<CodeBuilder> receiver, int messageSlot) {
        code.invokestatic(ClassDesc.of(System.class.getName()), "getProperties", MethodTypeDesc.of(PROPERTIES))
                .ldc(PROPERTY)
                .invokevirtual(PROPERTIES, "get", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object))
                .checkcast(CONSUMER);
        kind.accept(code);
        code.iconst_2().anewarray(ConstantDescs.CD_Object).dup().iconst_0();
        receiver.accept(code);
        code.aastore().dup().iconst_1().aload(messageSlot).aastore()
                .invokeinterface(CONSUMER, "accept",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_Object));
    }

    @Override
    public void accept(String kind, Object receiverAndMessage) {
        if (kind.equals(COMMAND)) {
            command.set(commands.incrementAndGet());
            return;
        }
        Object message = ((Object[]) receiverAndMessage)[1];
        if (kind.equals(PLAYER) || kind.equals(PROFILE)) {
            write(PLAYER, 0, (String) call(message, kind.equals(PLAYER) ? "getPlainTextName" : "name"), "");
            return;
        }
        List<String> classes = StackWalker.getInstance().walk(frames -> frames.map(frame ->
                frame.getClassName()).toList());
        if (classes.stream().noneMatch(name -> modClasses.contains(name))) {
            return;
        }
        Object receiver = ((Object[]) receiverAndMessage)[0];
        if (receiver != null && receiver.getClass().getName().startsWith(PLAYER_COMMAND_SOURCE)) {
            return;
        }
        Text read = new Text();
        read(message, NO_COLOUR, read);
        String text = read.characters.toString();
        if (!text.isBlank() && isGameText(message)) {
            return;
        }
        int answer = classes.stream().anyMatch(COMMAND_RUNNERS::contains)
                ? answers.computeIfAbsent(command.get() + "/" + System.identityHashCode(receiver), _ -> newAnswer.incrementAndGet())
                : -burst(receiver);
        write(kind, answer, text, read.colours.toString());
    }

    private void write(String kind, int answer, String text, String colours) {
        String line = Stream.of(kind, Integer.toString(answer), text, colours)
                .map(MessageCollector::escape)
                .reduce((left, right) -> left + '\t' + right)
                .orElseThrow() + '\n';
        try {
            synchronized (this) {
                Files.writeString(messages, line, StandardOpenOption.APPEND);
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private boolean isGameText(Object component) {
        Object contents = call(component, "getContents");
        return (isTranslation(contents) ? isGameKey(component, key(contents)) : ownText(component).isBlank())
                && siblings(component).stream().allMatch(this::isGameText);
    }

    /** Lines that reach one player at once, such as those that a key press prints, read as one message. */
    private int burst(Object receiver) {
        Burst burst = bursts.compute(System.identityHashCode(receiver), (_, last) -> {
            long now = System.nanoTime();
            return new Burst(last != null && now - last.nanos() < BURST_NANOS ? last.id() : newAnswer.incrementAndGet(), now);
        });
        return burst.id();
    }

    /** The text that the player reads. A server does not load a mod's language file, but the player's client does. */
    private void read(Object component, char inherited, Text text) {
        Object contents = call(component, "getContents");
        char real = colour(component, inherited);
        boolean framed = isTranslation(contents) && key(contents).equals(ITEM_FRAME);
        char colour = colours(component) && real != GREY && (real != WHITE || framed) && isNameOfTheGame(component)
                ? GAME_COLOUR : real;
        String template = isTranslation(contents) ? template(component, key(contents)) : null;
        if (template == null) {
            text.add(ownText(component), colour);
        } else {
            fill(template, contents, colour, text);
        }
        // What the mod adds to a name of the game takes the colour, but is no name.
        siblings(component).forEach(sibling -> read(sibling, isNameOfTheGame(sibling) ? colour : real, text));
    }

    /** What the mod says, or a frame of the game around it. The game's own text needs none. */
    private String template(Object component, String key) {
        String own = translations.getProperty(key);
        return own != null || isGameKey(component, key) ? own : gameText(component, key);
    }

    /** A style without a colour takes the one around it (Style.java:501 in 26.3). */
    private static char colour(Object component, char inherited) {
        return colours(component)
                ? COLOUR_CODES.getOrDefault((Integer) call(styleColour(component), "getValue"), OTHER_COLOUR) : inherited;
    }

    private static boolean colours(Object component) {
        return styleColour(component) != null;
    }

    private static Object styleColour(Object component) {
        return call(call(component, "getStyle"), "getColor");
    }

    /**
     * A translation of the game, the name of a mod's item, or an item's name, whose rarity colours a component around it
     * (ItemStack.java:835 and :1045 in 26.3).
     */
    private boolean isNameOfTheGame(Object component) {
        Object contents = call(component, "getContents");
        if (isTranslation(contents)) {
            String key = key(contents);
            return isGameKey(component, key) || translations.containsKey(key) && NAMED_THING.matcher(key).matches()
                    || key.equals(ITEM_FRAME)
                    && Stream.of((Object[]) call(contents, "getArgs"))
                            .allMatch(argument -> isComponent(argument) && isNameOfTheGame(argument));
        }
        return ownText(component).isEmpty() && siblings(component).size() == 1
                && isTranslation(call(siblings(component).getFirst(), "getContents"))
                && isNameOfTheGame(siblings(component).getFirst());
    }

    private void fill(String template, Object translation, char colour, Text text) {
        Object[] arguments = (Object[]) call(translation, "getArgs");
        Matcher place = PLACEHOLDER.matcher(template);
        int next = 0;
        int end = 0;
        while (place.find()) {
            text.add(template.substring(end, place.start()), colour);
            end = place.end();
            if (place.group().equals("%%")) {
                text.add("%", colour);
                continue;
            }
            Object argument = arguments[place.group(1) == null ? next++ : Integer.parseInt(place.group(1)) - 1];
            if (isComponent(argument)) {
                read(argument, colour, text);
            } else {
                text.add(String.valueOf(argument), colour);
            }
        }
        text.add(template.substring(end), colour);
    }

    private static String ownText(Object component) {
        String all = text(component);
        return all.substring(0, all.length() - siblings(component).stream().mapToInt(part -> text(part).length()).sum());
    }

    private static List<?> siblings(Object component) {
        return (List<?>) call(component, "getSiblings");
    }

    private static boolean isTranslation(Object contents) {
        return contents.toString().startsWith("translation{");
    }

    private static String key(Object translation) {
        return (String) call(translation, "getKey");
    }

    private boolean isGameKey(Object message, String key) {
        String text = gameText(message, key);
        // A frame without words of its own, such as "[%s] %s", holds what the mod says.
        return text != null && (key.equals(ADMIN_ECHO)
                || PLACEHOLDER.matcher(text).replaceAll("").codePoints().anyMatch(Character::isLetter));
    }

    private synchronized String gameText(Object message, String key) {
        if (gameTexts == null) {
            try (InputStream language = message.getClass().getResourceAsStream(GAME_LANGUAGE)) {
                gameTexts = new String(language.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        }
        Matcher text = Pattern.compile('"' + Pattern.quote(key) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(gameTexts);
        return text.find() ? text.group(1) : null;
    }

    private static boolean isComponent(Object argument) {
        return argument != null && Stream.of(argument.getClass().getMethods())
                .anyMatch(method -> method.getName().equals("getString") && method.getParameterCount() == 0);
    }

    private static String text(Object message) {
        return (String) call(message, "getString");
    }

    private static Object call(Object component, String method) {
        try {
            return component.getClass().getMethod(method).invoke(component);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Cannot read " + component.getClass(), exception);
        }
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\t", "\\t").replace("\r", "\\r").replace("\n", "\\n");
    }
}
