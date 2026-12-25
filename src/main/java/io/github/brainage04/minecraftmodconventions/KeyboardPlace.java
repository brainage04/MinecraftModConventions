package io.github.brainage04.minecraftmodconventions;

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

/**
 * Where the film's keyboard stands. In an open menu it slides aside before the cursor reaches something under it, and it is
 * back in its corner when that menu closes. R27 fails a click or a stop of the cursor that it covers all the same.
 * Client thread only.
 */
final class KeyboardPlace {
    private static final long SLIDE_NANOS = 200_000_000L;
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
    private static int slideLeft;
    private static int slideTop;
    private static long slideStart;

    private KeyboardPlace() {
    }

    static void reset() {
        aside = null;
    }

    /** A menu that opens or closes changes the whole picture, so the keyboard does not slide back. */
    static void screenChanged() {
        if (aside != null) {
            aside = null;
            RecordingEvents.keyboard(Spot.CORNER.id);
        }
    }

    /** Where the keyboard stands, or will once it has slid there. */
    static Place standing(Place corner) {
        return aside == null ? corner : aside;
    }

    /** The edges of the keyboard in this frame. */
    static Place now(Place corner) {
        if (aside == null) {
            return corner;
        }
        float share = CameraTurn.ease(Math.clamp((float) (GameCapture.nanos() - slideStart) / SLIDE_NANOS, 0.0F, 1.0F));
        return new Place(aside.spot(), Math.round(slideLeft + share * (aside.left() - slideLeft)),
                Math.round(slideTop + share * (aside.top() - slideTop)));
    }

    /** Runs when the cursor starts towards {@code at}, a point of the open menu in GUI pixels. */
    static void makeRoom(Minecraft client, Vec2 at) {
        Screen screen = client.gui.screen();
        if (!InputOverlay.isShown() || screen == null || screen instanceof ChatScreen) {
            return;
        }
        int[] wanted = {(int) at.x - CLEAR_X, (int) at.y - CLEAR_Y, 2 * CLEAR_X, 2 * CLEAR_Y};
        Place corner = InputOverlay.corner(client);
        int scale = client.getWindow().getGuiScale();
        if (!covers(standing(corner), scale, wanted)) {
            return;
        }
        List<int[]> inTheWay = new ArrayList<>();
        addWidgets(screen, inTheWay);
        addShown(ClientGameTestRecordingHud.chatRect(client), inTheWay);
        for (int[] side : HotbarSides.rects(client)) {
            addShown(side, inTheWay);
        }
        Place next = choose(corner, client.getWindow().getGuiScaledWidth(), client.getWindow().getGuiScaledHeight(), scale, wanted, inTheWay);
        if (next == null) {
            return;
        }
        Place shown = now(corner);
        slideLeft = shown.left();
        slideTop = shown.top();
        slideStart = GameCapture.nanos();
        aside = next;
        RecordingEvents.keyboard(next.spot().id);
    }

    /** R27, for a click and for the point at which the cursor stops. */
    static void checkSeen(Minecraft client, double x, double y) {
        if (!InputOverlay.isShown() || client.gui.screen() == null) {
            return;
        }
        if (covers(standing(InputOverlay.corner(client)), client.getWindow().getGuiScale(), new int[] {(int) x, (int) y, 1, 1})) {
            RecordingFaults.note(RecordingFaults.Rule.R27, String.format(Locale.ROOT, "the film's keyboard covers the cursor at %.0f, %.0f"
                    + " (GUI pixels) in %s. Move the cursor with ClientGameTestMouse, which makes room for it, or scroll the menu",
                    x, y, client.gui.screen().getClass().getSimpleName()));
        }
    }

    /** The first spot that hides neither the wanted part nor another one, else the first that hides at least not the wanted one. */
    static @Nullable Place choose(Place corner, int guiWidth, int guiHeight, int scale, int[] wanted, List<int[]> inTheWay) {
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
                if (inTheWay.stream().noneMatch(part -> covers(place, scale, part))) {
                    return place;
                }
                second = second == null ? place : second;
            }
        }
        return second;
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
            if (part[0] < rect[0] + rect[2] && rect[0] < part[0] + part[2]
                    && part[1] < rect[1] + rect[3] && rect[1] < part[1] + part[3]) {
                return true;
            }
        }
        return false;
    }

    private static void addShown(int @Nullable [] rect, List<int[]> parts) {
        if (rect != null) {
            parts.add(rect);
        }
    }

    private static void addWidgets(ContainerEventHandler parent, List<int[]> parts) {
        for (GuiEventListener child : parent.children()) {
            if (child instanceof ContainerEventHandler container) {
                addWidgets(container, parts);
            } else if (child instanceof AbstractWidget widget && widget.visible) {
                parts.add(new int[] {widget.getX(), widget.getY(), widget.getWidth(), widget.getHeight()});
            }
        }
    }
}
