package io.github.brainage04.fixture;

import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;

public final class CursorCount {
    public static final AtomicInteger DRAWN = new AtomicInteger();
    private static volatile boolean firstInTheMiddle;

    private CursorCount() {}

    public static void draw(Minecraft client) {
        if (DRAWN.getAndIncrement() == 0) {
            firstInTheMiddle = client.mouseHandler.xpos() == client.getWindow().getScreenWidth() / 2.0D
                    && client.mouseHandler.ypos() == client.getWindow().getScreenHeight() / 2.0D;
        }
    }

    /** Whether the cursor was drawn since the count was reset, and in the middle of the window the first time. */
    static boolean startedInTheMiddle() {
        return DRAWN.get() > 0 && firstInTheMiddle;
    }
}
