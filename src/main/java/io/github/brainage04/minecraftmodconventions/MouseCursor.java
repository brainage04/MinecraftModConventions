package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;

/** The raw pointer position in window pixels; MouseHandler keeps its position fields private in 26.4. */
final class MouseCursor {
    private MouseCursor() {
    }

    static double rawX(Minecraft client) {
        return rawX(client, client.getWindow());
    }

    static double rawY(Minecraft client) {
        return rawY(client, client.getWindow());
    }

    static double rawX(Minecraft client, Window window) {
        return client.mouseHandler.getScaledXPos(window) * window.getScreenWidth() / window.getGuiScaledWidth();
    }

    static double rawY(Minecraft client, Window window) {
        return client.mouseHandler.getScaledYPos(window) * window.getScreenHeight() / window.getGuiScaledHeight();
    }
}
