package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.world.phys.Vec2;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Objects;

public final class ClientGameTestCommands {
    public static final int DEFAULT_CHAT_TIMEOUT_TICKS = 200;
    private static final String ALL_MESSAGES_FIELD = "allMessages";
    private static final String TRIMMED_MESSAGES_FIELD = "trimmedMessages";
    static final int CHAT_LINE_VISIBLE_TICKS = 200;

    private ClientGameTestCommands() {
    }

    public static void assertCommandTree(ClientGameTestContext context, String... commands) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(commands, "commands");
        List<String> expected = List.of(commands);
        if (expected.isEmpty()) {
            throw new IllegalArgumentException("At least one command name is required");
        }
        context.computeOnClient(client -> {
            if (client.getConnection() == null) {
                throw new AssertionError("Expected a connected client.");
            }
            var root = client.getConnection().getCommands().getRoot();
            for (String command : expected) {
                if (root.getChild(commandName(command)) == null) {
                    throw new AssertionError("Expected /" + command + " in the client command tree.");
                }
            }
            return null;
        });
    }

    public static void runCommand(ClientGameTestContext context, String command) {
        Objects.requireNonNull(context, "context");
        String line = commandWithoutSlash(command);
        context.runOnClient(client -> {
            if (client.getConnection() == null) {
                throw new AssertionError("Expected a connected client to run /" + line + '.');
            }
            client.getConnection().sendCommand(line);
        });
    }

    public static void typeCommand(ClientGameTestContext context, String command, int visibleTicks) {
        Objects.requireNonNull(context, "context");
        if (visibleTicks < 0) {
            throw new IllegalArgumentException("visibleTicks must not be negative: " + visibleTicks);
        }
        String line = "/" + commandWithoutSlash(command);
        context.setScreen(() -> new ChatScreen("", false));
        context.getInput().typeChars(line);
        context.waitTicks(visibleTicks);
        context.getInput().pressKey(InputConstants.KEY_RETURN);
    }

    public static void clearChat(ClientGameTestContext context) {
        Objects.requireNonNull(context, "context");
        context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false));
    }

    public static List<String> chatLines(ClientGameTestContext context) {
        Objects.requireNonNull(context, "context");
        return context.computeOnClient(client -> {
            try {
                Field field = ChatComponent.class.getDeclaredField(ALL_MESSAGES_FIELD);
                field.setAccessible(true);
                @SuppressWarnings("unchecked")
                List<GuiMessage> messages = (List<GuiMessage>) field.get(client.gui.hud.getChat());
                return messages.stream().map(message -> message.content().getString()).toList();
            } catch (ReflectiveOperationException exception) {
                throw new AssertionError("Cannot read the client's chat messages", exception);
            }
        });
    }

    static VisibleChat visibleChat(ClientGameTestContext context) {
        Objects.requireNonNull(context, "context");
        return context.computeOnClient(client -> {
            if (client == null) {
                return new VisibleChat(0, StepPacing.NO_TEXT);
            }
            ChatComponent chat = client.gui.hud.getChat();
            try {
                Field field = ChatComponent.class.getDeclaredField(TRIMMED_MESSAGES_FIELD);
                field.setAccessible(true);
                @SuppressWarnings("unchecked")
                List<GuiMessage.Line> lines = (List<GuiMessage.Line>) field.get(chat);
                int[] addedTimes = lines.stream().mapToInt(GuiMessage.Line::addedTime).toArray();
                return visibleChat(addedTimes, chat.getLinesPerPage(), client.gui.hud.getGuiTicks(),
                        chat.isChatFocused(), ClientGameTestRecordingHud.captionShownGuiTick());
            } catch (ReflectiveOperationException exception) {
                throw new AssertionError("Cannot read the client's chat lines", exception);
            }
        });
    }

    record VisibleChat(int lines, int newestAgeTicks) {
    }

    static VisibleChat visibleChat(
            int[] addedTimes, int linesPerPage, int guiTicks, boolean focused, int stepStartGuiTick) {
        int drawn = Math.min(addedTimes.length, linesPerPage);
        int visible = 0;
        int newestAge = StepPacing.NO_TEXT;
        for (int index = 0; index < drawn; index++) {
            int age = guiTicks - addedTimes[index];
            if (addedTimes[index] >= stepStartGuiTick && (focused || age < CHAT_LINE_VISIBLE_TICKS)) {
                visible++;
                newestAge = Math.min(newestAge, age);
            }
        }
        return new VisibleChat(visible, newestAge);
    }

    static int visibleChatLines(
            int[] addedTimes, int linesPerPage, int guiTicks, boolean focused, int stepStartGuiTick) {
        return visibleChat(addedTimes, linesPerPage, guiTicks, focused, stepStartGuiTick).lines();
    }

    public static void awaitChat(ClientGameTestContext context, String... expected) {
        awaitChat(context, DEFAULT_CHAT_TIMEOUT_TICKS, expected);
    }

    public static void awaitChat(ClientGameTestContext context, int timeoutTicks, String... expected) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(expected, "expected");
        if (timeoutTicks <= 0) {
            throw new IllegalArgumentException("timeoutTicks must be positive: " + timeoutTicks);
        }
        List<String> wanted = List.of(expected);
        for (int tick = 0; tick < timeoutTicks; tick++) {
            List<String> messages = chatLines(context);
            if (containsAll(messages, wanted)) {
                return;
            }
            context.waitTick();
        }
        throw new AssertionError("Missing chat " + wanted + "; received " + chatLines(context));
    }

    public static void clickChatCommand(ClientGameTestContext context, String command, int settleTicks) {
        Objects.requireNonNull(context, "context");
        if (settleTicks < 0) {
            throw new IllegalArgumentException("settleTicks must not be negative: " + settleTicks);
        }
        String wrongScreen = context.computeOnClient(client -> {
            Screen openScreen = client.gui.screen();
            if (openScreen instanceof ChatScreen) {
                return null;
            }
            return openScreen == null
                    ? "no screen is open, so the click would land on the world"
                    : "the " + openScreen.getClass().getSimpleName() + " screen is open, not the chat";
        });
        if (wrongScreen != null) {
            throw new AssertionError("clickChatCommand clicks a chat link, which needs the chat screen open: "
                    + wrongScreen + ". Open it first with context.setScreen(() -> new ChatScreen(\"\", false)).");
        }
        double[] point = chatCommandScreenPoint(context, command);
        ClientGameTestMouse.glideTo(context, context.computeOnClient(client -> new Vec2(
                (float) MouseHandler.getScaledXPos(client.getWindow(), point[0]),
                (float) MouseHandler.getScaledYPos(client.getWindow(), point[1]))));
        context.waitTicks(settleTicks);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
    }

    public static double[] chatCommandScreenPoint(ClientGameTestContext context, String command) {
        Objects.requireNonNull(context, "context");
        String line = commandWithoutSlash(command);
        return context.computeOnClient(client -> clickableCommandPoint(client, line));
    }

    static double[] clickableCommandPoint(Minecraft client, String command) {
        Window window = client.getWindow();
        ChatComponent chat = client.gui.hud.getChat();
        int guiWidth = window.getGuiScaledWidth();
        int guiHeight = window.getGuiScaledHeight();
        long sumX = 0;
        long sumY = 0;
        int hits = 0;
        for (int y = guiHeight / 2; y < guiHeight; y++) {
            for (int x = 0; x < guiWidth; x++) {
                ActiveTextCollector.ClickableStyleFinder finder =
                        new ActiveTextCollector.ClickableStyleFinder(client.font, x, y);
                chat.captureClickableText(
                        finder, guiHeight, client.gui.hud.getGuiTicks(), ChatComponent.DisplayMode.FOREGROUND);
                Style style = finder.result();
                if (style != null
                        && style.getClickEvent() instanceof ClickEvent.RunCommand(String run)
                        && trimmedCommand(run).equals(command)) {
                    sumX += x;
                    sumY += y;
                    hits++;
                }
            }
        }
        if (hits == 0) {
            throw new AssertionError("No chat text runs " + command);
        }
        return screenPoint(
                sumX / (double) hits,
                sumY / (double) hits,
                guiWidth,
                guiHeight,
                window.getScreenWidth(),
                window.getScreenHeight());
    }

    static double[] screenPoint(
            double guiX, double guiY, int guiWidth, int guiHeight, int screenWidth, int screenHeight) {
        if (guiWidth <= 0 || guiHeight <= 0) {
            throw new IllegalArgumentException("The GUI is empty: " + guiWidth + "x" + guiHeight);
        }
        return new double[] {
            (guiX + 0.5D) * screenWidth / guiWidth, (guiY + 0.5D) * screenHeight / guiHeight
        };
    }

    static boolean containsAll(List<String> messages, List<String> expected) {
        return expected.stream().allMatch(text -> messages.stream().anyMatch(line -> line.contains(text)));
    }

    static String commandWithoutSlash(String command) {
        String line = trimmedCommand(command);
        if (line.isEmpty()) {
            throw new IllegalArgumentException("An empty command cannot be run");
        }
        return line;
    }

    static String trimmedCommand(String command) {
        Objects.requireNonNull(command, "command");
        String line = command.strip();
        return line.startsWith("/") ? line.substring(1).strip() : line;
    }

    static String commandName(String command) {
        String line = commandWithoutSlash(command);
        int space = line.indexOf(' ');
        return space < 0 ? line : line.substring(0, space);
    }
}
