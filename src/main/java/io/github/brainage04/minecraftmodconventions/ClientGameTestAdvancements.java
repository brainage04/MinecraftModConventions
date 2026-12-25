package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.brainage04.minecraftmodconventions.mixin.AdvancementTabAccessor;
import io.github.brainage04.minecraftmodconventions.mixin.AdvancementsScreenAccessor;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.SharedConstants;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.advancements.AdvancementTab;
import net.minecraft.client.gui.screens.advancements.AdvancementWidget;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec2;

import java.util.Comparator;
import java.util.List;

/**
 * The last scene of a mod that adds advancements: the player opens the advancements screen and rests the cursor on each
 * of the mod's advancements for as long as its text takes to read. Call it inside a stage that already has its caption.
 */
public final class ClientGameTestAdvancements {
    // AdvancementsScreen.WINDOW_INSIDE_X and WINDOW_INSIDE_Y, private at AdvancementsScreen.java:28-29 in 26.3.
    private static final int INSIDE_X = 9;
    private static final int INSIDE_Y = 18;
    /** From a widget's corner to the middle of its frame (AdvancementWidget.java:295-301 in 26.3). */
    private static final int WIDGET_MIDDLE = 13;
    /** Adults read 238 words a minute on average (Brysbaert 2019), which is four a second. */
    private static final int TICKS_PER_WORD = SharedConstants.TICKS_PER_SECOND / 4;
    /** The eye has to find the box before it reads. */
    private static final int FIND_TICKS = SharedConstants.TICKS_PER_SECOND / 2;
    /** The first movement of a drag only starts it (AdvancementsScreen.java:171-172 in 26.3), so one drag may fall short. */
    private static final int MAX_DRAGS = 6;
    private static final int LONGEST_DRAG = 80;

    private ClientGameTestAdvancements() {
    }

    /** Shows every advancement of {@code modId} that has a display. The film has to earn them all before. */
    public static void show(ClientGameTestContext context, String modId) {
        ClientGameTestPlayerActions.click(context, options -> options.keyAdvancements);
        context.waitForScreen(AdvancementsScreen.class);
        context.waitTick();
        List<Entry> entries = context.computeOnClient(client -> entries(client, modId));
        ClientGameTestScenes.require(!entries.isEmpty(), "The advancements screen shows none of " + modId);
        for (Entry entry : entries) {
            if (context.computeOnClient(client -> screen(client).minecraftmodconventions$selectedTab() != entry.tab())) {
                ClientGameTestMouse.click(context,
                        context.computeOnClient(client -> tabMiddle(client, entry.tab())), InputConstants.MOUSE_BUTTON_LEFT);
                // The screen centres a tab when it first draws it (AdvancementTab.java:125-128 in 26.3).
                context.waitTick();
            }
            bringIntoView(context, entry);
            ClientGameTestMouse.glideTo(context, context.computeOnClient(client -> widgetMiddle(client, entry)));
            context.waitTick();
            ClientGameTestScenes.require(
                    context.computeOnClient(_ -> of(entry.tab()).minecraftmodconventions$hovered() == entry.widget()),
                    "The cursor must rest on the advancement " + entry.id());
            RecordingEvents.advancementShown(entry.id());
            ClientGameTestStages.hold(context, readingTicks(entry.text()));
        }
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
    }

    static int readingTicks(String text) {
        return FIND_TICKS + TICKS_PER_WORD * text.strip().split("\\s+").length;
    }

    private record Entry(AdvancementTab tab, AdvancementWidget widget, String id, String text) {
    }

    /** The mod's advancements, tab after tab, each from left to right and then down. */
    private static List<Entry> entries(Minecraft client, String modId) {
        return screen(client).minecraftmodconventions$tabs().values().stream()
                .flatMap(tab -> of(tab).minecraftmodconventions$widgets().values().stream()
                        .filter(widget -> widget.getAdvancement().id().getNamespace().equals(modId))
                        .sorted(Comparator.comparingInt(AdvancementWidget::getX).thenComparingInt(AdvancementWidget::getY))
                        .map(widget -> entry(tab, widget)))
                .toList();
    }

    private static Entry entry(AdvancementTab tab, AdvancementWidget widget) {
        AdvancementHolder advancement = widget.getAdvancement();
        DisplayInfo display = widget.getDisplay();
        return new Entry(tab, widget, advancement.id().toString(),
                display.title().getString() + " " + display.description().getString());
    }

    /** Drags the tree, as a player does, until the whole frame of the advancement is inside the window. */
    private static void bringIntoView(ClientGameTestContext context, Entry entry) {
        for (int drag = 0; ; drag++) {
            Vec2 away = context.computeOnClient(client -> outside(client, entry));
            if (away.equals(Vec2.ZERO)) {
                return;
            }
            ClientGameTestScenes.require(drag < MAX_DRAGS, "The advancement " + entry.id() + " stays outside the window");
            Vec2 middle = context.computeOnClient(client -> new Vec2(
                    client.getWindow().getGuiScaledWidth() / 2.0F, client.getWindow().getGuiScaledHeight() / 2.0F));
            ClientGameTestMouse.glideTo(context, middle);
            ClientGameTestMouse.drag(context, List.of(middle, new Vec2(
                    middle.x - Mth.clamp(away.x, -LONGEST_DRAG, LONGEST_DRAG),
                    middle.y - Mth.clamp(away.y, -LONGEST_DRAG / 2, LONGEST_DRAG / 2))), InputConstants.MOUSE_BUTTON_LEFT);
        }
    }

    /** How far the widget's middle is past the window's edge, with room for its frame, or zero when it is inside. */
    private static Vec2 outside(Minecraft client, Entry entry) {
        Vec2 at = widgetMiddle(client, entry);
        AdvancementsScreenAccessor screen = screen(client);
        float x = at.x - screen.minecraftmodconventions$leftPos() - INSIDE_X;
        float y = at.y - screen.minecraftmodconventions$topPos() - INSIDE_Y;
        return new Vec2(
                x - Mth.clamp(x, WIDGET_MIDDLE, AdvancementsScreen.WINDOW_INSIDE_WIDTH - WIDGET_MIDDLE),
                y - Mth.clamp(y, WIDGET_MIDDLE, AdvancementsScreen.WINDOW_INSIDE_HEIGHT - WIDGET_MIDDLE));
    }

    private static Vec2 widgetMiddle(Minecraft client, Entry entry) {
        AdvancementsScreenAccessor screen = screen(client);
        AdvancementTabAccessor tab = of(entry.tab());
        return new Vec2(
                screen.minecraftmodconventions$leftPos() + INSIDE_X + Mth.floor(tab.minecraftmodconventions$scrollX())
                        + entry.widget().getX() + WIDGET_MIDDLE,
                screen.minecraftmodconventions$topPos() + INSIDE_Y + Mth.floor(tab.minecraftmodconventions$scrollY())
                        + entry.widget().getY() + WIDGET_MIDDLE);
    }

    private static Vec2 tabMiddle(Minecraft client, AdvancementTab tab) {
        AdvancementsScreenAccessor screen = screen(client);
        return new Vec2(
                screen.minecraftmodconventions$leftPos() + tab.getType().getX(tab.getIndex()) + tab.getType().getWidth() / 2.0F,
                screen.minecraftmodconventions$topPos() + tab.getType().getY(tab.getIndex()) + tab.getType().getHeight() / 2.0F);
    }

    private static AdvancementsScreenAccessor screen(Minecraft client) {
        return (AdvancementsScreenAccessor) client.gui.screen();
    }

    private static AdvancementTabAccessor of(AdvancementTab tab) {
        return (AdvancementTabAccessor) tab;
    }
}
