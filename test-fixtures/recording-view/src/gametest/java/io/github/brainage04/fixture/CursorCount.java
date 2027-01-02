package io.github.brainage04.fixture;

import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;

public final class CursorCount {
    public static final AtomicInteger DRAWN = new AtomicInteger();
    private static volatile boolean firstInTheMiddle;

    private CursorCount() {}

    public static void draw(Minecraft client) {
        if (DRAWN.getAndIncrement() == 0) {
            var window = client.getWindow();
            firstInTheMiddle = rawX(client) == window.getScreenWidth() / 2.0D
                    && rawY(client) == window.getScreenHeight() / 2.0D;
        }
    }

    static boolean cursorAt(Minecraft client, double x, double y) {
        return rawX(client) == x && rawY(client) == y;
    }

    /** The raw pointer position in window pixels; MouseHandler keeps its position fields private in 26.4. */
    private static double rawX(Minecraft client) {
        var window = client.getWindow();
        return client.mouseHandler.getScaledXPos(window) * window.getScreenWidth() / window.getGuiScaledWidth();
    }

    private static double rawY(Minecraft client) {
        var window = client.getWindow();
        return client.mouseHandler.getScaledYPos(window) * window.getScreenHeight() / window.getGuiScaledHeight();
    }

    static boolean startedInTheMiddle() {
        return DRAWN.get() > 0 && firstInTheMiddle;
    }
}
