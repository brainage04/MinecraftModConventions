package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.mixin.ChatScreenAccessor;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.ControlsScreen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Stream;

/**
 * R20: a setting changes, or a command replies, only right after an input that the picture shows. What a task of the
 * film script does itself fails at any time. One exception: a film has one client, so a second player's command is
 * shown by a chat line {@code <name> /command} that the picture shows before the command runs.
 */
public final class HiddenChanges {
    static final String COMMAND_REPLY = "command reply";
    /** How long after its input a change may come. */
    static final int CAUSE_TICKS = 20;
    private static final int NEVER = -CAUSE_TICKS - 1;

    // TestServerContext.runOnServer and ClientGameTestContext.runOnClient run their task in it (fabric-client-gametest-api-v1 5.1.0).
    private static final String SCRIPT_TASK_CLASS = "net.fabricmc.fabric.impl.client.gametest.threading.ThreadingImpl";
    private static final String SCRIPT_TASK_METHOD = "runTaskOnThisThread";
    private static final StackWalker STACK = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private static final Queue<String> FOUND = new ConcurrentLinkedQueue<>();
    private static final Set<String> ALLOWED_IN_STAGE = ConcurrentHashMap.newKeySet();
    private static final Set<String> ALLOWED_IN_TAKE = ConcurrentHashMap.newKeySet();
    private static volatile int lastInput = NEVER;
    private static Map<Path, SavedFile> files = Map.of();
    private static @Nullable ChatScreen drawnChat;
    private static String drawnText = "";
    /** The chat lines that no command sent the filming player in this stage, until the picture shows them. */
    private static final Queue<String> SENT_LINES = new ConcurrentLinkedQueue<>();
    private static final Queue<String> SHOWN_LINES = new ConcurrentLinkedQueue<>();
    private static @Nullable UUID commandSender;
    private static boolean commandHidden;
    private static boolean commandShownInChat;

    private HiddenChanges() {
    }

    private record SavedFile(FileTime modified, long size, int contents) {
        boolean sameStamp(BasicFileAttributes now) {
            return modified.equals(now.lastModifiedTime()) && size == now.size();
        }
    }

    static void beginFilm() {
        ALLOWED_IN_TAKE.clear();
        beginStage(Map.of());
    }

    static void beginStage() {
        beginStage(readFiles(FabricLoader.getInstance().getConfigDir(), Map.of()));
    }

    private static synchronized void beginStage(Map<Path, SavedFile> before) {
        FOUND.clear();
        drawnChat = null;
        drawnText = "";
        SENT_LINES.clear();
        SHOWN_LINES.clear();
        lastInput = NEVER;
        ALLOWED_IN_STAGE.clear();
        files = before;
    }

    static void allow(String name, boolean forTake) {
        (forTake ? ALLOWED_IN_TAKE : ALLOWED_IN_STAGE).add(name);
    }

    /** The viewer saw a key, a click on a screen or a sent command. */
    static void visibleInput() {
        lastInput = RuntimeChecks.clientTicks();
    }

    private enum Source { INPUT, SCRIPT, GAME }

    /** Fabric delivers keys and mouse clicks inside script tasks. The innermost handler wins. */
    private static Source source() {
        return STACK.walk(frames -> frames
                .filter(frame -> isInput(frame.getDeclaringClass()) || isScriptTask(frame))
                .findFirst().map(frame -> isScriptTask(frame) ? Source.SCRIPT : Source.INPUT).orElse(Source.GAME));
    }

    private static boolean isScripted() {
        return source() == Source.SCRIPT;
    }

    private static boolean isInput(Class<?> type) {
        return type == KeyboardHandler.class || type == MouseHandler.class;
    }

    private static boolean isScriptTask(StackWalker.StackFrame frame) {
        return frame.getClassName().equals(SCRIPT_TASK_CLASS) && frame.getMethodName().equals(SCRIPT_TASK_METHOD);
    }

    private static void changed(String name, String what, boolean byScript) {
        if (byScript) {
            found(name, what + " by the script itself");
        } else if (RuntimeChecks.clientTicks() - lastInput > CAUSE_TICKS) {
            found(name, what + " without a visible input in the " + CAUSE_TICKS + " ticks before it");
        }
    }

    private static void found(String name, String what) {
        if (RuntimeChecks.isStageOpen() && !ALLOWED_IN_STAGE.contains(name) && !ALLOWED_IN_TAKE.contains(name)) {
            FOUND.add(what + ". Do it with a key, a click or a typed command that the picture shows, or allow it with"
                    + " ClientGameTestStages.allowHiddenChange(context, \"" + name + "\", \"<reason>\")");
        }
    }

    /** The game got a key that has no place on the film's keyboard. */
    static void unseenKey(String key) {
        found(key, "the film's keyboard has no key " + key + ", so the viewer cannot see it");
    }

    public static void gameRule(String rule, Object before, Object after) {
        if (RuntimeChecks.isStageOpen() && !before.equals(after) && !commandShownInChat) {
            changed("gamerule " + rule, "the gamerule " + rule + " went from " + before + " to " + after,
                    commandHidden || isScripted());
        }
    }

    public static void option(OptionInstance<?> option, String caption, Object before, Object after) {
        // R6 holds the options of the film profile.
        if (!RuntimeChecks.isStageOpen() || Objects.equals(before, after) || FilmProfileOptions.holds(Minecraft.getInstance().options, option)) {
            return;
        }
        changed("option " + caption, "the client setting " + caption + " went from " + before + " to " + after,
                isScripted());
    }

    /** A server opening a container, a screen closing and the chat resetting itself are not menu shortcuts. */
    public static void openingScreen(@Nullable Screen before, @Nullable Screen next) {
        if (!RuntimeChecks.isStageOpen() || before == next) {
            return;
        }
        drawnChat = null;
        if (next == null) {
            return;
        }
        if (next instanceof KeyBindsScreen) {
            if (!(before instanceof ControlsScreen) || source() != Source.INPUT) {
                FOUND.add("KeyBindsScreen opened without input on Controls. Use Escape, Options, Controls, Key Binds");
            }
        } else if (isScripted()) {
            found("screen " + next.getClass().getName(), "the script opened " + next.getClass().getSimpleName()
                    + " directly instead of navigating to it");
        }
    }

    /** Remember what was drawn, not the field's possibly newer value at Enter. */
    public static void fieldDrawn(EditBox field, String value) {
        if (RuntimeChecks.isStageOpen() && Minecraft.getInstance().gui.screen() instanceof ChatScreen chat
                && ((ChatScreenAccessor) chat).minecraftmodconventions$input() == field) {
            drawnChat = chat;
            drawnText = value;
        }
    }

    /** Check at dispatch as well as on the wire: a client command may consume the call without sending anything. */
    public static void commandSent(String command) {
        if (!RuntimeChecks.isStageOpen()) {
            return;
        }
        if (source() != Source.INPUT) {
            unseenCommand(command);
            return;
        }
        if (Minecraft.getInstance().gui.screen() instanceof ChatScreen chat) {
            if (chat != drawnChat || !chat.normalizeChatMessage(drawnText).equals("/" + command)) {
                unseenCommand(command);
                return;
            }
            RuntimeChecks.typedCommand(command);
        }
    }

    private static void unseenCommand(String command) {
        FOUND.add("the player sent /" + command + " without visible input. Use ClientGameTestCommands.typeCommand"
                + " or do setup outside the stage");
    }

    /** Observe the actual send, including mod actions and raw packets that bypass the GameTest helpers. */
    public static void sending(Packet<?> packet) {
        if (!RuntimeChecks.isStageOpen()) {
            return;
        }
        if (packet instanceof ServerboundUseItemOnPacket || packet instanceof ServerboundPickItemFromBlockPacket
                || packet instanceof ServerboundPlayerActionPacket) {
            checkBlock(packet, Minecraft.getInstance().hitResult);
        } else if (packet instanceof ServerboundChatCommandPacket command && source() != Source.INPUT) {
            unseenCommand(command.command());
        } else if (packet instanceof ServerboundChatCommandSignedPacket signed && source() != Source.INPUT) {
            unseenCommand(signed.command());
        }
    }

    static void checkBlock(Packet<?> packet, @Nullable HitResult crosshair) {
        String failure;
        if (packet instanceof ServerboundUseItemOnPacket use) {
            BlockHitResult target = use.hitResult();
            failure = ClientGameTestPlayerActions.blockTargetViolation(crosshair, target.getBlockPos());
            if (failure == null && crosshair instanceof BlockHitResult hit && hit.getDirection() != target.getDirection()) {
                failure = "The crosshair is on the " + hit.getDirection() + " face of " + hit.getBlockPos()
                        + ", not the requested " + target.getDirection() + " face";
            }
        } else if (packet instanceof ServerboundPickItemFromBlockPacket pick) {
            failure = ClientGameTestPlayerActions.blockTargetViolation(crosshair, pick.pos());
        } else if (packet instanceof ServerboundPlayerActionPacket action
                && (action.getAction() == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK
                || action.getAction() == ServerboundPlayerActionPacket.Action.CHANGE_DESTROY_DIRECTION
                || action.getAction() == ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK)) {
            failure = ClientGameTestPlayerActions.blockTargetViolation(crosshair, action.getPos());
        } else {
            // ABORT_DESTROY_BLOCK normally names the block the player just looked away from.
            return;
        }
        if (failure != null) {
            FOUND.add(packet.getClass().getSimpleName() + ": " + failure + ". Aim first, then use the game input");
        }
    }

    /** Server thread. A command of the console has no sender. */
    public static void commandStarted(@Nullable ServerPlayer sender, String command) {
        if (sender == null || RuntimeChecks.isFilmingPlayer(sender.getUUID())) {
            commandStarted(sender == null ? null : sender.getUUID(), command);
        } else {
            secondPlayerCommandStarted(sender.getUUID(), sender.getScoreboardName(), command);
        }
    }

    static void secondPlayerCommandStarted(UUID sender, String name, String command) {
        commandSender = sender;
        commandHidden = true;
        String line = "<" + name + "> /" + command;
        commandShownInChat = SHOWN_LINES.remove(line);
        if (commandShownInChat) {
            noteFileChanges();
        } else if (RuntimeChecks.isStageOpen()) {
            FOUND.add(name + " ran /" + command + " before the picture showed the chat line \"" + line
                    + "\". Send the line, wait until the chat shows it, and then run the command");
        }
    }

    /** Server thread. A chat line that no command sent. */
    public static void chatLine(UUID recipient, String text) {
        if (RuntimeChecks.isStageOpen() && RuntimeChecks.isFilmingPlayer(recipient)) {
            SENT_LINES.add(text);
        }
    }

    static boolean awaitsChatLine() {
        return !SENT_LINES.isEmpty();
    }

    /** The messages whose every line lies between these indexes, where each entry of {@code lines} is a line's message. */
    static <T> List<T> wholeMessages(List<T> lines, int from, int to) {
        List<T> whole = new ArrayList<>();
        int start = from;
        while (start < to) {
            T message = lines.get(start);
            int end = start + 1;
            while (end < lines.size() && lines.get(end) == message) {
                end++;
            }
            if (end <= to && (start == 0 || lines.get(start - 1) != message)) {
                whole.add(message);
            }
            start = end;
        }
        return whole;
    }

    /** Client thread. The picture shows this whole message. */
    public static void chatDrawn(List<GuiMessage.Line> lines, int offset) {
        if (awaitsChatLine()) {
            int end = Math.min(lines.size(), offset + ClientGameTestCommands.shownChatLines(Minecraft.getInstance()));
            wholeMessages(lines.stream().map(GuiMessage.Line::parent).toList(), offset, end)
                    .forEach(message -> chatShown(message.content().getString()));
        }
    }

    static void chatShown(String text) {
        if (SENT_LINES.remove(text)) {
            SHOWN_LINES.add(text);
        }
    }

    static void commandStarted(@Nullable UUID sender, String command) {
        commandSender = sender;
        boolean scripted = RuntimeChecks.isStageOpen() && isScripted();
        commandHidden = scripted || sender == null;
        if (scripted) {
            if (sender == null) {
                found("console /" + command, "the console ran /" + command + " by the script itself");
            } else {
                unseenCommand(command);
            }
        }
    }

    /** Server thread. */
    public static void commandEnded() {
        if (commandShownInChat) {
            takeFiles();
        }
        commandSender = null;
        commandHidden = false;
        commandShownInChat = false;
    }

    /** Server thread. Another player's command may send the filming player a message of its own accord. */
    public static void commandReplied(UUID recipient, String text) {
        if (RuntimeChecks.isFilmingPlayer(recipient) && (commandSender == null || commandSender.equals(recipient))) {
            changed(COMMAND_REPLY, "the chat shows the command reply \"" + text + "\"", commandHidden);
        }
    }

    /** Hands what the server and the client found to the open stage. */
    static void collect() {
        noteFileChanges();
        for (String found = FOUND.poll(); found != null; found = FOUND.poll()) {
            RecordingFaults.note(RecordingFaults.Rule.R20, found);
        }
    }

    private static synchronized void noteFileChanges() {
        if (!RuntimeChecks.isStageOpen()) {
            return;
        }
        Path directory = FabricLoader.getInstance().getConfigDir();
        Map<Path, SavedFile> before = files;
        takeFiles();
        for (Path file : changedFiles(before, files)) {
            String name = "config " + directory.relativize(file).toString().replace('\\', '/');
            changed(name, "a mod setting changed in " + name, false);
        }
    }

    private static synchronized void takeFiles() {
        files = readFiles(FabricLoader.getInstance().getConfigDir(), files);
    }

    private static List<Path> changedFiles(Map<Path, SavedFile> before, Map<Path, SavedFile> now) {
        return Stream.concat(before.keySet().stream(), now.keySet().stream()).distinct().filter(file -> {
            SavedFile old = before.get(file);
            SavedFile current = now.get(file);
            return old == null || current == null || old.contents() != current.contents();
        }).sorted().toList();
    }

    /** Reads only the files whose time or size differs from {@code before}. */
    static Map<Path, SavedFile> readFiles(Path directory, Map<Path, SavedFile> before) {
        if (!Files.isDirectory(directory)) {
            return Map.of();
        }
        Map<Path, SavedFile> found = new HashMap<>();
        try {
            Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path path, BasicFileAttributes ofLink) throws IOException {
                    try {
                        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
                        if (attributes.isRegularFile()) {
                            SavedFile old = before.get(path);
                            found.put(path, old != null && old.sameStamp(attributes) ? old : new SavedFile(
                                    attributes.lastModifiedTime(), attributes.size(), Arrays.hashCode(Files.readAllBytes(path))));
                        }
                        return FileVisitResult.CONTINUE;
                    } catch (IOException exception) {
                        return visitFileFailed(path, exception);
                    }
                }

                /** A mod saves by replacing its file, so a temporary file can be gone by now. */
                @Override
                public FileVisitResult visitFileFailed(Path path, IOException exception) throws IOException {
                    if (exception instanceof NoSuchFileException) {
                        return FileVisitResult.CONTINUE;
                    }
                    throw exception;
                }
            });
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return found;
    }
}
