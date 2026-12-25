package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.world.inventory.AnvilMenu;

/**
 * R26: text appears one character a tick, as a person types it. A script that types a whole word at once, sets a text
 * field, pastes or takes a suggestion fails, unless the film names the reason. Client thread only.
 */
public final class TextEntry {
    private static final int UNKNOWN_TICK = -1;
    private static int tick = UNKNOWN_TICK;
    private static int typed;
    private static int inserted;
    private static Screen screen;
    private static int typedOnScreen;
    private static boolean allowed;

    private TextEntry() {
    }

    static void beginStage() {
        tick = UNKNOWN_TICK;
        screen = null;
        allowed = false;
    }

    static void allow() {
        allowed = true;
    }

    /** A character that reached the open screen, whatever it writes into: a sign and a book have no text field. */
    static void typed() {
        startTick();
        Minecraft client = Minecraft.getInstance();
        Screen now = client == null ? null : client.gui.screen();
        if (now != screen) {
            screen = now;
            typedOnScreen = 0;
        }
        typedOnScreen++;
        typed++;
        if (typed > 1) {
            fail(typed + " characters are typed at once");
        }
    }

    /**
     * The game names the item in an anvil itself (AnvilScreen.java:143 in 26.3), and a slider writes its value into
     * a field that does not have the focus.
     */
    public static void changed(String before, String after, boolean focused) {
        if (focused && !isItemName(after)) {
            changed(before, after);
        }
    }

    private static boolean isItemName(String text) {
        return Minecraft.getInstance().gui.screen() instanceof AnvilScreen anvil
                && text.equals(anvil.getMenu().getSlot(AnvilMenu.INPUT_SLOT).getItem().getHoverName().getString());
    }

    static void changed(String before, String after) {
        int count = insertedCharacters(before, after);
        if (count == 0) {
            return;
        }
        startTick();
        inserted += count;
        if (inserted > 1) {
            fail("the text field shows \"" + after + "\" with " + inserted + " new characters at once");
        }
    }

    /** What a field holds when it is drawn first belongs to its screen. The chat opens empty or with a slash. */
    public static void firstDrawn(String text) {
        Screen now = Minecraft.getInstance().gui.screen();
        int characters = text.codePointCount(0, text.length()) - (now == screen ? typedOnScreen : 0);
        if (characters > 1 && now instanceof ChatScreen) {
            fail("the chat opens with \"" + text + "\" already typed");
        }
    }

    static int insertedCharacters(String before, String after) {
        int shorter = Math.min(before.length(), after.length());
        int start = 0;
        while (start < shorter && before.charAt(start) == after.charAt(start)) {
            start++;
        }
        int end = 0;
        while (end < shorter - start
                && before.charAt(before.length() - 1 - end) == after.charAt(after.length() - 1 - end)) {
            end++;
        }
        return after.codePointCount(start, after.length() - end);
    }

    private static void startTick() {
        int now = RuntimeChecks.clientTicks();
        if (now != tick) {
            tick = now;
            typed = 0;
            inserted = 0;
        }
    }

    private static void fail(String what) {
        if (RuntimeChecks.isStageOpen() && !allowed) {
            RecordingFaults.note(RecordingFaults.Rule.R26, what + ". Type it with ClientGameTestTyping.type(context,"
                    + " text) or ClientGameTestCommands.typeCommand, or name the reason with"
                    + " ClientGameTestStages.allowInstantText(context, \"<text>\", \"<reason>\")");
        }
    }
}
