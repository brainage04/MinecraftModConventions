package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

import java.util.Objects;

/** Types text into the open screen the way a person does: chat, a search field, a sign or an anvil name. */
public final class ClientGameTestTyping {
    /** Twenty characters a second. A command of 40 characters takes two seconds. */
    static final int TICKS_PER_CHARACTER = 1;

    private static boolean typing;

    private ClientGameTestTyping() {
    }

    /** Types one character after another. R26 fails a film whose text appears any other way. */
    public static void type(ClientGameTestContext context, String text) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(text, "text");
        if (context.computeOnClient(client -> client.gui.screen() == null)) {
            throw new AssertionError("Open the screen that takes the text before typing \"" + text + "\"");
        }
        context.runOnClient(_ -> typing = true);
        try {
            text.codePoints().forEach(character -> {
                context.getInput().typeChar(character);
                context.waitTicks(TICKS_PER_CHARACTER);
            });
        } finally {
            context.runOnClient(_ -> typing = false);
        }
    }

    /** Whether half a command may stand in the chat, which the game shows as an error. Client thread only. */
    public static boolean isTyping() {
        return typing;
    }
}
