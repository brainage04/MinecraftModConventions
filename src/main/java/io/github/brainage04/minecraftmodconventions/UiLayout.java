package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.mixin.GuiTextAccessor;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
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
import net.minecraft.client.renderer.state.gui.TiledBlitRenderState;
import net.minecraft.util.ARGB;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** The bounds of what a screen or a HUD element draws, in GUI units, read from the frame the game would render. */
record UiLayout(int width, int height, boolean blursHud, List<Group> groups, List<Text> texts, List<Shape> shapes) {
    private static final int NO_MOUSE = -1;
    private static final float WHOLE_TICK = 1.0F;
    private static final int OPAQUE = 255;
    static final String GAME = "the game's HUD";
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
        BUTTON, INPUT, TEXT, CUSTOM, OTHER
    }

    record Widget(Kind kind, Box box, String label, boolean fromMod) {
    }

    /** Widgets that one container lays out. {@code vanilla} says that the game chose their places. */
    record Group(Box box, boolean scrolls, boolean vanilla, List<Widget> widgets) {
    }

    /** Letters without a space between them, from {@code x} to {@code right} on the screen. */
    record Word(String text, int x, int right) {
    }

    /**
     * {@code whole} is the text's full size and {@code shown} what the clip area leaves of it. {@code scale} is its size
     * beside the game's own text, and {@code edged} says that a shadow is drawn with it.
     */
    record Text(String text, List<Word> words, Box whole, Box shown, int colour, float scale, boolean edged, Widget owner,
                boolean scrolls, boolean fromMod, String hud) {
        boolean isFree() {
            return owner == null || owner.kind() == Kind.TEXT;
        }

        boolean isTyped() {
            return owner != null && owner.kind() == Kind.INPUT;
        }

        /** The clock may go on between two readings of one frame. */
        boolean isSameLine(Text other) {
            return whole.y() == other.whole.y() && whole.sharedWidth(other.whole) > 0
                    && FixedNumbers.labels(text).equals(FixedNumbers.labels(other.text));
        }

        boolean isCutAcross() {
            return whole.x() < shown.x() || whole.right() > shown.right();
        }
    }

    /** {@code u} and {@code v} tell one sprite of the atlas from another, and only a plain fill counts as {@code opaque}. */
    record Shape(Box box, int colour, float u, float v, boolean opaque, boolean plain, String hud) {
        boolean isSameSprite(Shape other) {
            return u == other.u && v == other.v;
        }
    }

    /** @param added the widgets a mod put into one of the game's own screens, or null when the whole screen is the mod's */
    static UiLayout of(Minecraft client, Screen screen, Predicate<AbstractWidget> added) {
        return of(client, screen, added, NO_MOUSE, NO_MOUSE);
    }

    static UiLayout of(Minecraft client, Screen screen, Predicate<AbstractWidget> added, int mouseX, int mouseY) {
        GuiRenderState state = new GuiRenderState();
        UiTrace.Frame frame = UiTrace.read(() -> screen.extractRenderStateWithTooltipAndSubtitles(
                new GuiGraphicsExtractor(client, state, mouseX, mouseY), mouseX, mouseY, WHOLE_TICK));
        List<Group> groups = new ArrayList<>();
        Group root = new Group(new Box(0, 0, screen.width, screen.height), false, false, new ArrayList<>());
        groups.add(root);
        Map<AbstractWidget, Widget> known = new IdentityHashMap<>();
        collect(screen, root, groups, added, known);
        UiLayout layout = new UiLayout(screen.width, screen.height, frame.blurs(), groups, new ArrayList<>(), new ArrayList<>());
        layout.read(client.font, state, added == null, "", part -> {
            AbstractWidget drawer = frame.drawnBy().get(part);
            // What a list or a scroll area draws itself belongs to no single widget.
            return drawer == null || drawer instanceof ContainerEventHandler ? null
                    : known.computeIfAbsent(drawer, widget -> widgetOf(widget, added));
        });
        return layout;
    }

    static List<AbstractWidget> widgets(Screen screen) {
        return screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast).toList();
    }

    static UiLayout ofHuds(Minecraft client, Map<String, Consumer<GuiGraphicsExtractor>> huds) {
        UiLayout layout = new UiLayout(client.getWindow().getGuiScaledWidth(), client.getWindow().getGuiScaledHeight(),
                false, List.of(), new ArrayList<>(), new ArrayList<>());
        huds.forEach((name, hud) -> {
            GuiRenderState state = new GuiRenderState();
            hud.accept(new GuiGraphicsExtractor(client, state, NO_MOUSE, NO_MOUSE));
            layout.read(client.font, state, true, name, _ -> null);
        });
        return layout;
    }

    /** What the game itself draws in the same frame, as one more HUD element with the name {@link #GAME}. */
    UiLayout withGameHud(Minecraft client) {
        UiLayout all = gameFrame(client);
        // The frame holds the registered elements too.
        List<Text> gameTexts = all.texts.stream()
                .filter(text -> texts.stream().noneMatch(own -> own.isSameLine(text)))
                .map(text -> new Text(text.text, text.words, text.whole, text.shown, text.colour, text.scale, text.edged, null, false, false, GAME))
                .toList();
        List<Shape> gameShapes = all.shapes.stream()
                .filter(shape -> shapes.stream().noneMatch(own -> own.box.equals(shape.box) && own.isSameSprite(shape))).toList();
        UiLayout both = new UiLayout(width, height, blursHud, groups, new ArrayList<>(texts), new ArrayList<>(shapes));
        both.texts.addAll(gameTexts);
        both.shapes.addAll(gameShapes);
        return both;
    }

    /** Only the HUD elements that the game draws in this frame, which leaves none when the mod hides them behind a screen. */
    UiLayout shownNow(Minecraft client) {
        UiLayout frame = gameFrame(client);
        return new UiLayout(width, height, blursHud, groups,
                texts.stream().filter(own -> frame.texts.stream().anyMatch(own::isSameLine)).toList(), List.of());
    }

    private UiLayout gameFrame(Minecraft client) {
        GuiRenderState state = new GuiRenderState();
        UiLayout frame = new UiLayout(width, height, false, List.of(), new ArrayList<>(), new ArrayList<>());
        if (client.level == null) {
            return frame;
        }
        client.gui.hud.extractRenderState(new GuiGraphicsExtractor(client, state, NO_MOUSE, NO_MOUSE), DeltaTracker.ONE);
        frame.read(client.font, state, true, GAME, _ -> null);
        return frame;
    }

    UiLayout onlyHud(String name) {
        return new UiLayout(width, height, blursHud, groups, texts.stream().filter(text -> text.hud.equals(name)).toList(),
                shapes.stream().filter(shape -> shape.hud.equals(name)).toList());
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

    private static void collect(ContainerEventHandler parent, Group group, List<Group> groups, Predicate<AbstractWidget> added,
                                Map<AbstractWidget, Widget> known) {
        for (GuiEventListener child : parent.children()) {
            if (child instanceof AbstractWidget hidden && !hidden.visible) {
                continue;
            }
            if (parent instanceof AbstractSelectionList<?>) {
                if (child instanceof ContainerEventHandler entry) {
                    collect(entry, group, groups, added, known);
                }
            } else if (child instanceof ContainerEventHandler container) {
                Box box = container instanceof AbstractWidget widget ? boxOf(widget) : group.box;
                boolean gameLaysOut = isVanilla(container) && !container.getClass().getName().startsWith(ScrollableLayout.class.getName());
                Group nested = new Group(box, container instanceof AbstractWidget, gameLaysOut, new ArrayList<>());
                groups.add(nested);
                collect(container, nested, groups, added, known);
            } else if (child instanceof AbstractWidget widget) {
                Box box = boxOf(widget);
                // A list leaves entries it scrolled away where they were last drawn.
                if (box.width() > 0 && box.height() > 0 && (!group.scrolls || group.box.holds(box))) {
                    Widget seen = widgetOf(widget, added);
                    known.put(widget, seen);
                    group.widgets.add(seen);
                }
            }
        }
    }

    private static Widget widgetOf(AbstractWidget widget, Predicate<AbstractWidget> added) {
        return new Widget(kindOf(widget), boxOf(widget), widget.getMessage().getString(), added == null || added.test(widget));
    }

    private static Box boxOf(AbstractWidget widget) {
        return new Box(widget.getX(), widget.getY(), widget.getWidth(), widget.getHeight());
    }

    private static Kind kindOf(AbstractWidget widget) {
        return switch (widget) {
            case AbstractButton _ -> Kind.BUTTON;
            case EditBox _, MultiLineEditBox _ -> Kind.INPUT;
            case AbstractStringWidget _ -> Kind.TEXT;
            default -> isVanilla(widget) ? Kind.OTHER : Kind.CUSTOM;
        };
    }

    private void read(Font font, GuiRenderState state, boolean allFromMod, String hud, Function<Object, Widget> drawer) {
        state.forEachText(drawn -> {
            GuiTextAccessor fields = (GuiTextAccessor) (Object) drawn;
            String text = textOf(fields.minecraftmodconventions$getText());
            // GuiTextRenderState.bounds() measures the glyphs' texture quads, which reach past the letters.
            ScreenRectangle whole = new ScreenRectangle(fields.minecraftmodconventions$getX(), fields.minecraftmodconventions$getY(),
                    font.width(fields.minecraftmodconventions$getText()), font.lineHeight).transformMaxBounds(drawn.pose);
            ScreenRectangle shown = drawn.scissor == null ? whole : drawn.scissor.intersection(whole);
            if (text.isBlank() || shown == null) {
                return;
            }
            Box shownBox = Box.of(shown);
            Widget owner = drawer.apply(drawn);
            float scale = drawn.pose.m00();
            texts.add(new Text(text, wordsOf(font, fields.minecraftmodconventions$getText(), Box.of(whole).x(), scale), Box.of(whole), shownBox,
                    fields.minecraftmodconventions$getColor(), scale, fields.minecraftmodconventions$hasShadow(), owner,
                    groups.stream().anyMatch(group -> group.scrolls && group.box.holds(shownBox)),
                    allFromMod || owner != null && owner.fromMod, hud));
        });
        state.forEachElement(element -> {
            Widget owner = drawer.apply(element);
            boolean blinksForInput = owner != null && owner.kind == Kind.INPUT;
            if (element.bounds() != null && !blinksForInput && (allFromMod || owner != null && owner.fromMod)) {
                shapes.add(shapeOf(element, Box.of(element.bounds()), hud));
            }
        }, GuiRenderState.TraverseRange.ALL);
        if (allFromMod) {
            state.forEachItem(item -> {
                if (item.bounds() != null) {
                    shapes.add(new Shape(Box.of(item.bounds()), 0, 0, 0, false, false, hud));
                }
            });
        }
    }

    private static String textOf(FormattedCharSequence letters) {
        StringBuilder text = new StringBuilder();
        letters.accept((_, _, codePoint) -> {
            text.appendCodePoint(codePoint);
            return true;
        });
        return text.toString();
    }

    private static List<Word> wordsOf(Font font, FormattedCharSequence letters, int left, float scale) {
        List<Word> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        int[] at = {0, 0};
        letters.accept((_, style, codePoint) -> {
            boolean space = Character.isSpaceChar(codePoint);
            if (space) {
                endWord(words, word, left, at, scale);
            } else if (word.isEmpty()) {
                at[1] = at[0];
            }
            if (!space) {
                word.appendCodePoint(codePoint);
            }
            at[0] += font.width(FormattedCharSequence.codepoint(codePoint, style));
            return true;
        });
        endWord(words, word, left, at, scale);
        return words;
    }

    /** {@code at} holds where the next letter goes and where the word began. */
    private static void endWord(List<Word> words, StringBuilder word, int left, int[] at, float scale) {
        if (!word.isEmpty()) {
            words.add(new Word(word.toString(), left + Math.round(at[1] * scale), left + Math.round(at[0] * scale)));
            word.setLength(0);
        }
    }

    private static Shape shapeOf(GuiElementRenderState element, Box box, String hud) {
        return switch (element) {
            case BlitRenderState blit -> new Shape(box, blit.color(), blit.u0(), blit.v0(), false, false, hud);
            case TiledBlitRenderState tiles -> new Shape(box, tiles.color(), tiles.u0(), tiles.v0(), false, false, hud);
            case ColoredRectangleRenderState rectangle -> new Shape(box, rectangle.col1(), 0, 0,
                    ARGB.alpha(rectangle.col1()) == OPAQUE && ARGB.alpha(rectangle.col2()) == OPAQUE, true, hud);
            default -> new Shape(box, 0, 0, 0, false, false, hud);
        };
    }
}
