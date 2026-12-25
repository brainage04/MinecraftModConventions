package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;

/**
 * R26: text appears one character a tick, as a person types it. A script that types a whole word at once, sets a text
 * field, pastes or takes a suggestion fails, unless the film names the reason. Client thread only.
 */
public final class TextEntry {
    private static final int UNKNOWN_TICK = -1;
    private static int tick = UNKNOWN_TICK;
    private static int typed;
    private static int inserted;
    private static boolean allowed;

    private TextEntry() {
    }

    static void beginStage() {
        tick = UNKNOWN_TICK;
        allowed = false;
    }

    static void allow() {
        allowed = true;
    }

    /** A character that reached the open screen, whatever it writes into: a sign and a book have no text field. */
    static void typed() {
        startTick();
        typed++;
        if (typed > 1) {
            fail(typed + " characters are typed at once");
        }
    }

    /** A text field on screen went from one text to another. */
    public static void changed(String before, String after) {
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

    /** What a field holds when it is drawn first belongs to its screen, except in the chat, which opens empty or with a slash. */
    public static void firstDrawn(String text) {
        if (text.length() > 1 && Minecraft.getInstance().gui.screen() instanceof ChatScreen) {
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
