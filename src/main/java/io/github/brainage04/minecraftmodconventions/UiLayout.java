package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.mixin.GuiTextAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractSelectionList;
import net.minecraft.client.gui.components.AbstractStringWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.ScrollableLayout;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.ColoredRectangleRenderState;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.client.renderer.state.gui.TiledBlitRenderState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** The bounds of what a screen or a HUD element draws, in GUI units, read from the frame the game would render. */
record UiLayout(int width, int height, List<Group> groups, List<Text> texts, List<Shape> shapes) {
    private static final int NO_MOUSE = -1;
    private static final float WHOLE_TICK = 1.0F;
    private static final String VANILLA_PACKAGE = "net.minecraft.";

    record Box(int x, int y, int width, int height) {
        static Box of(ScreenRectangle area) {
            return new Box(area.left(), area.top(), area.width(), area.height());
        }

        int right() {
            return x + width;
        }

        int bottom() {
            return y + height;
        }

        int middleY() {
            return y + height / 2;
        }

        boolean holdsMiddleOf(Box other) {
            int middleX = other.x + other.width / 2;
            return middleX >= x && middleX < right() && other.middleY() >= y && other.middleY() < bottom();
        }

        boolean holds(Box other) {
            return other.x >= x && other.right() <= right() && other.y >= y && other.bottom() <= bottom();
        }

        int sharedWidth(Box other) {
            return Math.min(right(), other.right()) - Math.max(x, other.x);
        }

        int sharedHeight(Box other) {
            return Math.min(bottom(), other.bottom()) - Math.max(y, other.y);
        }

        Box and(Box other) {
            int left = Math.min(x, other.x);
            int top = Math.min(y, other.y);
            return new Box(left, top, Math.max(right(), other.right()) - left, Math.max(bottom(), other.bottom()) - top);
        }
    }

    enum Kind {
        BUTTON, INPUT, TEXT, OTHER
    }

    record Widget(Kind kind, Box box, String label, boolean fromMod) {
    }

    /** Widgets that one container lays out. {@code vanilla} says that the game chose their places. */
    record Group(Box box, boolean scrolls, boolean vanilla, List<Widget> widgets) {
    }

    /** {@code whole} is the text's full size and {@code shown} what the clip area leaves of it. */
    record Text(String text, Box whole, Box shown, int colour, Widget owner, boolean scrolls, boolean fromMod, String hud) {
        boolean isFree() {
            return owner == null || owner.kind() == Kind.TEXT;
        }

        boolean isTyped() {
            return owner != null && owner.kind() == Kind.INPUT;
        }

        boolean isCutAcross() {
            return whole.x() < shown.x() || whole.right() > shown.right();
        }
    }

    /** {@code u} and {@code v} tell one sprite of the atlas from another. */
    record Shape(Box box, int colour, float u, float v) {
        boolean isSameSprite(Shape other) {
            return u == other.u && v == other.v;
        }
    }

    /** @param added the widgets a mod put into one of the game's own screens, or null when the whole screen is the mod's */
    static UiLayout of(Minecraft client, Screen screen, Predicate<AbstractWidget> added) {
        GuiRenderState state = new GuiRenderState();
        screen.extractRenderStateWithTooltipAndSubtitles(
                new GuiGraphicsExtractor(client, state, NO_MOUSE, NO_MOUSE), NO_MOUSE, NO_MOUSE, WHOLE_TICK);
        List<Group> groups = new ArrayList<>();
        Group root = new Group(new Box(0, 0, screen.width, screen.height), false, false, new ArrayList<>());
        groups.add(root);
        collect(screen, root, groups, added);
        return read(screen.width, screen.height, state, groups, added == null, "");
    }

    static UiLayout ofHuds(Minecraft client, Map<String, Consumer<GuiGraphicsExtractor>> huds) {
        int width = client.getWindow().getGuiScaledWidth();
        int height = client.getWindow().getGuiScaledHeight();
        UiLayout all = new UiLayout(width, height, List.of(), new ArrayList<>(), new ArrayList<>());
        huds.forEach((name, hud) -> {
            GuiRenderState state = new GuiRenderState();
            hud.accept(new GuiGraphicsExtractor(client, state, NO_MOUSE, NO_MOUSE));
            UiLayout one = read(width, height, state, List.of(), true, name);
            all.texts.addAll(one.texts);
            all.shapes.addAll(one.shapes);
        });
        return all;
    }

    /** The area everything drawn covers, or null when nothing is drawn. */
    Box drawn() {
        Box area = null;
        for (Text text : texts) {
            area = area == null ? text.whole : area.and(text.whole);
        }
        for (Shape shape : shapes) {
            area = area == null ? shape.box : area.and(shape.box);
        }
        return area;
    }

    static boolean isVanilla(Object part) {
        return part.getClass().getName().startsWith(VANILLA_PACKAGE);
    }

    private static void collect(ContainerEventHandler parent, Group group, List<Group> groups, Predicate<AbstractWidget> added) {
        for (GuiEventListener child : parent.children()) {
            if (child instanceof AbstractWidget hidden && !hidden.visible) {
                continue;
            }
            if (parent instanceof AbstractSelectionList<?>) {
                if (child instanceof ContainerEventHandler entry) {
                    collect(entry, group, groups, added);
                }
            } else if (child instanceof ContainerEventHandler container) {
                Box box = container instanceof AbstractWidget widget ? boxOf(widget) : group.box;
                boolean gameLaysOut = isVanilla(container) && !container.getClass().getName().startsWith(ScrollableLayout.class.getName());
                Group nested = new Group(box, container instanceof AbstractWidget, gameLaysOut, new ArrayList<>());
                groups.add(nested);
                collect(container, nested, groups, added);
            } else if (child instanceof AbstractWidget widget) {
                Box box = boxOf(widget);
                // A list leaves entries it scrolled away where they were last drawn.
                if (box.width() > 0 && box.height() > 0 && (!group.scrolls || group.box.holds(box))) {
                    group.widgets.add(new Widget(kindOf(widget), box, widget.getMessage().getString(),
                            added == null || added.test(widget)));
                }
            }
        }
    }

    private static Box boxOf(AbstractWidget widget) {
        return new Box(widget.getX(), widget.getY(), widget.getWidth(), widget.getHeight());
    }

    private static Kind kindOf(AbstractWidget widget) {
        return switch (widget) {
            case AbstractButton _ -> Kind.BUTTON;
            case EditBox _, MultiLineEditBox _ -> Kind.INPUT;
            case AbstractStringWidget _ -> Kind.TEXT;
            default -> Kind.OTHER;
        };
    }

    private static UiLayout read(int width, int height, GuiRenderState state, List<Group> groups, boolean allFromMod, String hud) {
        List<Text> texts = new ArrayList<>();
        state.forEachText(drawn -> {
            String text = textOf(drawn);
            ScreenRectangle shown = drawn.bounds();
            ScreenRectangle whole = drawn.ensurePrepared().bounds();
            if (text.isBlank() || shown == null || whole == null) {
                return;
            }
            Box shownBox = Box.of(shown);
            Widget owner = ownerOf(shownBox, groups);
            texts.add(new Text(text, Box.of(whole.transformMaxBounds(drawn.pose)), shownBox, ((GuiTextAccessor) (Object) drawn).minecraftmodconventions$getColor(), owner,
                    groups.stream().anyMatch(group -> group.scrolls && group.box.holds(shownBox)),
                    allFromMod || owner != null && owner.fromMod, hud));
        });
        List<Shape> shapes = new ArrayList<>();
        state.forEachElement(element -> {
            if (element.bounds() == null) {
                return;
            }
            Box box = Box.of(element.bounds());
            Widget owner = ownerOf(box, groups);
            boolean blinksForInput = owner != null && owner.kind == Kind.INPUT;
            if (!blinksForInput && (allFromMod || owner != null && owner.fromMod)) {
                shapes.add(shapeOf(element, box));
            }
        }, GuiRenderState.TraverseRange.ALL);
        if (allFromMod) {
            state.forEachItem(item -> {
                if (item.bounds() != null) {
                    shapes.add(new Shape(Box.of(item.bounds()), 0, 0, 0));
                }
            });
        }
        return new UiLayout(width, height, groups, texts, shapes);
    }

    private static String textOf(GuiTextRenderState drawn) {
        StringBuilder text = new StringBuilder();
        ((GuiTextAccessor) (Object) drawn).minecraftmodconventions$getText().accept((_, _, codePoint) -> {
            text.appendCodePoint(codePoint);
            return true;
        });
        return text.toString();
    }

    private static Shape shapeOf(GuiElementRenderState element, Box box) {
        return switch (element) {
            case BlitRenderState blit -> new Shape(box, blit.color(), blit.u0(), blit.v0());
            case TiledBlitRenderState tiles -> new Shape(box, tiles.color(), tiles.u0(), tiles.v0());
            case ColoredRectangleRenderState rectangle -> new Shape(box, rectangle.col1(), 0, 0);
            default -> new Shape(box, 0, 0, 0);
        };
    }

    private static Widget ownerOf(Box box, List<Group> groups) {
        for (Group group : groups) {
            for (Widget widget : group.widgets) {
                if (widget.box.holdsMiddleOf(box)) {
                    return widget;
                }
            }
        }
        return null;
    }
}
