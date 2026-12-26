package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import org.jspecify.annotations.Nullable;

/**
 * The recorder draws its panels after the open menu. The menu's tooltip waits for them, so that it is in front of them as it
 * is in front of all else in the game. Client thread only.
 */
public final class FilmTooltip {
    private static @Nullable Runnable waiting;

    private FilmTooltip() {
    }

    /** Whether the film draws {@code tooltip} after its panels. */
    public static boolean waits(Runnable tooltip) {
        if (!ClientGameTestRecordingSession.isEnabled() || UiTrace.isChecking()) {
            return false;
        }
        waiting = tooltip;
        return true;
    }

    static void render(GuiGraphicsExtractor graphics) {
        Runnable tooltip = waiting;
        if (tooltip != null) {
            waiting = null;
            graphics.nextStratum();
            tooltip.run();
        }
    }

    /** Runs for each tooltip that is drawn, with the place of its text. A moving cursor opens tooltips in passing. */
    public static void drawnAt(int x, int y, int width, int height) {
        if (!UiTrace.isChecking() && !CursorGlide.isMoving()) {
            ClientGameTestRecordingHud.noteTooltip(new int[] {
                x - TooltipRenderUtil.PADDING_LEFT,
                y - TooltipRenderUtil.PADDING_TOP,
                width + TooltipRenderUtil.PADDING_LEFT + TooltipRenderUtil.PADDING_RIGHT,
                height + TooltipRenderUtil.PADDING_TOP + TooltipRenderUtil.PADDING_BOTTOM,
            });
        }
    }
}
