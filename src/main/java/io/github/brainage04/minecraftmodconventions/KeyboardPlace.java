package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.phys.Vec2;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Where the film's keyboard stands. In an open menu it slides aside before the cursor reaches something under it, and it is
 * back in its corner when that menu closes. R27 fails a click or a stop of the cursor that it covers all the same.
 * Client thread only.
 */
final class KeyboardPlace {
    /** The keyboard is out of the way when the shortest glide ends. */
    private static final long SLIDE_NANOS =
            TimeUnit.MILLISECONDS.toNanos((long) CursorPath.FEWEST_TICKS * SharedConstants.MILLIS_PER_TICK);
    /** What the viewer has to see around the cursor, in GUI pixels: the height of a button and the middle of its text. */
    private static final int CLEAR_X = 40;
    private static final int CLEAR_Y = 12;

    enum Spot {
        CORNER("corner"),
        MIDDLE("middle"),
        OTHER_CORNER("other corner");

        private final String id;

        Spot(String id) {
            this.id = id;
        }
    }

    /** The left and top edge of the keyboard, in video pixels. */
    record Place(Spot spot, int left, int top) {
    }

    private static @Nullable Place aside;
    /** The open menu that the keyboard makes room for. */
    private static @Nullable Screen menu;
    private static int slideLeft;
    private static int slideTop;
    private static long slideStart;

    private KeyboardPlace() {
    }

    static void reset() {
        aside = null;
        menu = null;
    }

    private static void backInCorner() {
        reset();
        RecordingEvents.keyboard(Spot.CORNER.id);
    }

    /** Where the keyboard stands, or will once it has slid there. */
    static Place standing(Place corner) {
        // Another menu, or none, changes the whole picture, so the keyboard does not slide back.
        if (aside != null && Minecraft.getInstance().gui.screen() != menu) {
            backInCorner();
        }
        return aside == null ? corner : aside;
    }

    /** The edges of the keyboard in this frame. */
    static Place now(Place corner) {
        Place to = standing(corner);
        if (to == corner) {
            return corner;
        }
        float time = Math.clamp((float) (GameCapture.nanos() - slideStart) / SLIDE_NANOS, 0.0F, 1.0F);
        if (time == 1.0F && to.spot() == Spot.CORNER) {
            backInCorner();
            return corner;
        }
        float share = CameraTurn.ease(time);
        return new Place(to.spot(), Math.round(slideLeft + share * (to.left() - slideLeft)),
                Math.round(slideTop + share * (to.top() - slideTop)));
    }

    /** Runs when the cursor starts towards {@code at}, a point of the open menu in GUI pixels. */
    static void makeRoom(Minecraft client, Vec2 at) {
        Screen screen = client.gui.screen();
        if (!InputOverlay.isShown() || screen == null || screen instanceof ChatScreen) {
            return;
        }
        int guiWidth = client.getWindow().getGuiScaledWidth();
        int guiHeight = client.getWindow().getGuiScaledHeight();
        int[] wanted = {(int) at.x - CLEAR_X, (int) at.y - CLEAR_Y, 2 * CLEAR_X, 2 * CLEAR_Y};
        // A row of a list has its name at one side and its button at the other.
        boolean inList = screen.getChildAt(at.x, at.y).filter(ContainerEventHandler.class::isInstance).isPresent();
        int[] row = inList ? new int[] {0, wanted[1], guiWidth, wanted[3]} : wanted;
        Place corner = InputOverlay.corner(client);
        Place standing = standing(corner);
        int scale = client.getWindow().getGuiScale();
        if (!hides(standing, scale, wanted, row)) {
            return;
        }
        List<int[]> inTheWay = new ArrayList<>();
        addWidgets(screen, new int[] {0, 0, guiWidth, guiHeight}, inTheWay);
        addShown(ClientGameTestRecordingHud.shownBesideTheKeyboard(client), inTheWay);
        addShown(HotbarSides.rects(client), inTheWay);
        Place next = choose(corner, guiWidth, guiHeight, scale, wanted, row, inTheWay);
        if (next == null || next.equals(standing)) {
            return;
        }
        Place shown = now(corner);
        slideLeft = shown.left();
        slideTop = shown.top();
        slideStart = GameCapture.nanos();
        aside = next;
        menu = screen;
        if (next.spot() != Spot.CORNER) {
            RecordingEvents.keyboard(next.spot().id);
        }
    }

    /** R27, for a click and for the point at which the cursor stops. */
    static void checkSeen(Minecraft client, double x, double y) {
        if (!InputOverlay.isShown() || client.gui.screen() == null) {
            return;
        }
        if (covers(now(InputOverlay.corner(client)), client.getWindow().getGuiScale(), new int[] {(int) x, (int) y, 1, 1})) {
            RecordingFaults.note(RecordingFaults.Rule.R27, String.format(Locale.ROOT, "the film's keyboard covers the cursor at %.0f, %.0f"
                    + " (GUI pixels) in %s. Move the cursor with ClientGameTestMouse, which makes room for it, or scroll the menu",
                    x, y, client.gui.screen().getClass().getSimpleName()));
        }
    }

    /**
     * The first spot that hides neither what is wanted nor another part, else the first that hides at least not the wanted one.
     * A corner may not hide the wanted part's {@code row} either.
     */
    static @Nullable Place choose(
            Place corner, int guiWidth, int guiHeight, int scale, int[] wanted, int[] row, List<int[]> inTheWay) {
        int middle = (guiWidth * scale - FilmKeyboard.WIDTH) / 2;
        int other = guiWidth * scale - FilmKeyboard.WIDTH - corner.left();
        List<int[]> all = new ArrayList<>(inTheWay);
        all.add(wanted);
        List<Place> places = new ArrayList<>(List.of(corner));
        Place raised = raised(new Place(Spot.MIDDLE, middle, corner.top()), guiHeight * scale / 2, scale, all);
        if (raised != null) {
            places.add(raised);
        }
        places.add(new Place(Spot.OTHER_CORNER, other, corner.top()));
        Place second = null;
        for (Place place : places) {
            if (!covers(place, scale, wanted)) {
                if (!hides(place, scale, wanted, row) && inTheWay.stream().noneMatch(part -> covers(place, scale, part))) {
                    return place;
                }
                second = second == null ? place : second;
            }
        }
        return second;
    }

    private static boolean hides(Place place, int scale, int[] wanted, int[] row) {
        return covers(place, scale, place.spot() == Spot.MIDDLE ? wanted : row);
    }

    /** The place moved up over whatever it covers, or null when it would reach the upper half. */
    private static @Nullable Place raised(Place from, int highest, int scale, List<int[]> parts) {
        Place place = from;
        while (place.top() >= highest) {
            int top = place.top();
            for (int[] part : parts) {
                if (covers(place, scale, part)) {
                    top = Math.min(top, (part[1] - InputOverlay.SCREEN_MARGIN) * scale - FilmKeyboard.HEIGHT);
                }
            }
            if (top == place.top()) {
                return place;
            }
            place = new Place(from.spot(), from.left(), top);
        }
        return null;
    }

    private static boolean covers(Place place, int scale, int[] part) {
        for (int[] video : InputOverlay.videoRects(place)) {
            int[] rect = InputOverlay.guiRect(video, scale);
            if (overlap(rect, part)) {
                return true;
            }
        }
        return false;
    }

    private static boolean overlap(int[] one, int[] other) {
        return one[0] < other[0] + other[2] && other[0] < one[0] + one[2]
                && one[1] < other[1] + other[3] && other[1] < one[1] + one[3];
    }

    private static void addShown(int[][] rects, List<int[]> parts) {
        for (int[] rect : rects) {
            if (rect != null) {
                parts.add(rect);
            }
        }
    }

    /**
     * A list places the buttons of an entry only while it draws them (KeyBindsList.java:135-138 in 26.3), so those that it
     * scrolled away stay where they were. Only what lies in {@code area} counts.
     */
    private static void addWidgets(ContainerEventHandler parent, int[] area, List<int[]> parts) {
        for (GuiEventListener child : parent.children()) {
            int[] box = area;
            if (child instanceof AbstractWidget widget) {
                box = new int[] {widget.getX(), widget.getY(), widget.getWidth(), widget.getHeight()};
                if (!widget.visible || !overlap(box, area)) {
                    continue;
                }
            }
            if (child instanceof ContainerEventHandler container) {
                addWidgets(container, box, parts);
            } else if (child instanceof AbstractWidget) {
                parts.add(box);
            }
        }
    }
}
