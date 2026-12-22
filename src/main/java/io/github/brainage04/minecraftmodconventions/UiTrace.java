package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Remembers which widget draws what while {@link UiLayout} reads a frame, and draws the checked HUD into its pictures. */
public final class UiTrace {
    private static final Deque<AbstractWidget> DRAWING = new ArrayDeque<>();
    private static Map<Object, AbstractWidget> drawnBy;
    private static boolean blurs;
    private static volatile Collection<Consumer<GuiGraphicsExtractor>> picturedHuds = List.of();
    private static volatile boolean checking;

    private UiTrace() {
    }

    /** {@code blurs} says that the frame blurs the world and the HUD behind a screen. */
    record Frame(Map<Object, AbstractWidget> drawnBy, boolean blurs) {
    }

    static Frame read(Runnable draw) {
        drawnBy = new IdentityHashMap<>();
        blurs = false;
        try {
            draw.run();
            return new Frame(drawnBy, blurs);
        } finally {
            drawnBy = null;
            DRAWING.clear();
        }
    }

    public static void enter(AbstractWidget widget) {
        if (drawnBy != null) {
            DRAWING.push(widget);
        }
    }

    public static void exit() {
        if (drawnBy != null) {
            DRAWING.pop();
        }
    }

    public static void drew(Object part) {
        if (drawnBy != null && !DRAWING.isEmpty()) {
            drawnBy.put(part, DRAWING.peek());
        }
    }

    public static void blurred() {
        blurs = true;
    }

    static void setChecking(boolean value) {
        checking = value;
    }

    static boolean isChecking() {
        return checking;
    }

    static void picture(Collection<Consumer<GuiGraphicsExtractor>> huds, Runnable takePicture) {
        picturedHuds = huds;
        try {
            takePicture.run();
        } finally {
            picturedHuds = List.of();
        }
    }

    public static void renderPicturedHuds(GuiGraphicsExtractor graphics) {
        for (Consumer<GuiGraphicsExtractor> hud : picturedHuds) {
            graphics.nextStratum();
            hud.accept(graphics);
        }
    }
}
