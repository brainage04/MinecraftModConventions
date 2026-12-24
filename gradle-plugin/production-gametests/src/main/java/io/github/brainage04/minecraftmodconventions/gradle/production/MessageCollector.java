package io.github.brainage04.minecraftmodconventions.gradle.production;

import java.io.IOException;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.ProtectionDomain;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Runs inside the game's JVM beside {@link TestServerAgent} and uses nothing but the JDK. Writes every chat, title and
 * action bar message that the mod's own code sends or shows, one per line: kind, answer, translation key and text.
 *
 * <p>The game's classes cannot see this one, so the code added to them reaches it through a system property that holds
 * a {@link BiConsumer}.
 */
public final class MessageCollector implements ClassFileTransformer, BiConsumer<String, Object> {
    static final String CLASSES_FILE = "classes.txt";
    static final String MESSAGES_FILE = "messages.txt";
    static final String CHAT = "chat";
    static final String ACTION_BAR = "action bar";
    static final String TITLE = "title";
    static final String SUBTITLE = "subtitle";
    private static final String COMMAND = "command";
    private static final String PROPERTY = "minecraftmodconventions.messageCollector";
    private static final int KEY_DEPTH = 8;
    private static final Pattern TRANSLATION = Pattern.compile("^translation\\{key='([^']*)'");

    private static final ClassDesc COMPONENT = ClassDesc.of("net.minecraft.network.chat.Component");
    private static final ClassDesc PARSE_RESULTS = ClassDesc.of("com.mojang.brigadier.ParseResults");
    private static final ClassDesc CONSUMER = ClassDesc.of(BiConsumer.class.getName());
    private static final ClassDesc PROPERTIES = ClassDesc.of(Properties.class.getName());
    private static final MethodTypeDesc ONE_COMPONENT = MethodTypeDesc.of(ConstantDescs.CD_void, COMPONENT);
    private static final MethodTypeDesc WITH_SWITCH =
            MethodTypeDesc.of(ConstantDescs.CD_void, COMPONENT, ConstantDescs.CD_boolean);
    private static final String COMMAND_SOURCE_STACK = "net/minecraft/commands/CommandSourceStack";
    private static final String COMMAND_SOURCE = "net/minecraft/commands/CommandSource";
    private static final String SEND_SYSTEM_MESSAGE = "sendSystemMessage";
    private static final String PACKETS = "net/minecraft/network/protocol/game/Clientbound";
    private static final Set<String> COMMAND_RUNNERS =
            Set.of("com.mojang.brigadier.CommandDispatcher", "net.minecraft.commands.Commands");

    /** Class name, then the methods that take the message as their first argument. */
    private static final Map<String, List<Hook>> HOOKS = Map.of(
            "net/minecraft/server/level/ServerPlayer", List.of(new Hook(SEND_SYSTEM_MESSAGE, WITH_SWITCH, CHAT)),
            PACKETS + "SetTitleTextPacket", List.of(new Hook(ConstantDescs.INIT_NAME, ONE_COMPONENT, TITLE)),
            PACKETS + "SetSubtitleTextPacket", List.of(new Hook(ConstantDescs.INIT_NAME, ONE_COMPONENT, SUBTITLE)),
            PACKETS + "SetActionBarTextPacket", List.of(new Hook(ConstantDescs.INIT_NAME, ONE_COMPONENT, ACTION_BAR)),
            "net/minecraft/client/gui/components/ChatComponent", List.of(
                    new Hook("addClientSystemMessage", ONE_COMPONENT, CHAT),
                    new Hook("addServerSystemMessage", ONE_COMPONENT, CHAT)),
            "net/minecraft/client/gui/Hud", List.of(
                    new Hook("setOverlayMessage", WITH_SWITCH, ACTION_BAR),
                    new Hook("setTitle", ONE_COMPONENT, TITLE),
                    new Hook("setSubtitle", ONE_COMPONENT, SUBTITLE)),
            "net/minecraft/commands/Commands", List.of(new Hook("performCommand",
                    MethodTypeDesc.of(ConstantDescs.CD_void, PARSE_RESULTS, ConstantDescs.CD_String), COMMAND)),
            "com/mojang/brigadier/CommandDispatcher", List.of(new Hook("execute",
                    MethodTypeDesc.of(ConstantDescs.CD_int, PARSE_RESULTS), COMMAND)));

    private final Set<String> modClasses;
    private final Path messages;
    private final AtomicInteger commands = new AtomicInteger();
    private final ThreadLocal<Integer> command = ThreadLocal.withInitial(() -> 0);

    private record Hook(String method, MethodTypeDesc type, String kind) {
    }

    private MessageCollector(Path directory) {
        try {
            modClasses = new HashSet<>(Files.readAllLines(directory.resolve(CLASSES_FILE)));
            messages = directory.resolve(MESSAGES_FILE);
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
                            code.dup().astore(message);
                            report(code, builder -> builder.ldc(CHAT), message);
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
                            report(code, builder -> loadKind(builder, hook), code.parameterSlot(0));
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

    private static void report(CodeBuilder code, Consumer<CodeBuilder> kind, int messageSlot) {
        code.invokestatic(ClassDesc.of(System.class.getName()), "getProperties", MethodTypeDesc.of(PROPERTIES))
                .ldc(PROPERTY)
                .invokevirtual(PROPERTIES, "get", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object))
                .checkcast(CONSUMER);
        kind.accept(code);
        code.aload(messageSlot)
                .invokeinterface(CONSUMER, "accept",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_Object));
    }

    @Override
    public void accept(String kind, Object message) {
        if (kind.equals(COMMAND)) {
            command.set(commands.incrementAndGet());
            return;
        }
        List<String> classes = StackWalker.getInstance().walk(frames -> frames.map(frame ->
                frame.getClassName()).toList());
        if (classes.stream().noneMatch(name -> modClasses.contains(name))) {
            return;
        }
        int answer = classes.stream().anyMatch(COMMAND_RUNNERS::contains) ? command.get() : 0;
        String line = Stream.of(kind, Integer.toString(answer), translationKey(message), text(message))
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

    /** The key of a translated message, also when a style wraps it, and nothing for the mod's own literal text. */
    private static String translationKey(Object message) {
        Object part = message;
        for (int depth = 0; depth < KEY_DEPTH; depth++) {
            String contents = String.valueOf(call(part, "getContents"));
            Matcher translation = TRANSLATION.matcher(contents);
            if (translation.find()) {
                return translation.group(1);
            }
            List<?> siblings = (List<?>) call(part, "getSiblings");
            if (!contents.equals("empty") || siblings.isEmpty()) {
                return "";
            }
            part = siblings.getFirst();
        }
        return "";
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
