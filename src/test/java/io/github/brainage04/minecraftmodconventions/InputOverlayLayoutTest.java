package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InputOverlayLayoutTest {
    /** 1920x1080 at GUI scale 3, the overlay standard for every recording. */
    private static final int GUI_WIDTH = 640;
    private static final int GUI_HEIGHT = 360;
    private static final int GUI_SCALE = 3;

    private static List<List<FilmKeyboard.Key>> panels() {
        return List.of(FilmKeyboard.KEYS, FilmKeyboard.MOUSE);
    }

    @Test
    void theKeysStayInsideTheirPanelWithoutOverlapsAndTheirRowsEndAtOneEdge() {
        for (List<FilmKeyboard.Key> keys : panels()) {
            boolean mouse = keys != FilmKeyboard.KEYS;
            int width = mouse ? FilmKeyboard.MOUSE_WIDTH : FilmKeyboard.WIDTH;
            int height = mouse ? FilmKeyboard.MOUSE_HEIGHT : FilmKeyboard.HEIGHT;
            Map<Integer, Integer> rowEnds = new HashMap<>();
            for (FilmKeyboard.Key key : keys) {
                assertTrue(key.y() + key.height() <= height - FilmKeyboard.PADDING, key.name());
                for (int y = key.y(); y < key.y() + key.height(); y++) {
                    rowEnds.merge(y, key.x() + key.width(), Math::max);
                }
                for (FilmKeyboard.Key other : keys) {
                    assertTrue(key == other || key.x() + key.width() <= other.x() || other.x() + other.width() <= key.x()
                            || key.y() + key.height() <= other.y() || other.y() + other.height() <= key.y(),
                            key.name() + " covers " + other.name());
                }
            }
            rowEnds.forEach((y, end) -> assertEquals(width - FilmKeyboard.PADDING, end, "row at " + y));
        }
    }

    @Test
    void theLetterKeysAreSquare() {
        for (FilmKeyboard.Key key : FilmKeyboard.KEYS) {
            if (key.label().length() == 1 && Character.isLetter(key.label().charAt(0))) {
                assertEquals(key.height(), key.width(), key.name());
            }
        }
    }

    @Test
    void everyKeyIsAKeyOfTheGameAndOccursOnce() {
        Set<String> silent = Set.of("key.keyboard.fn", "key.keyboard.a1", "key.keyboard.a2", "key.keyboard.a3",
                "key.keyboard.mode", FilmKeyboard.CPS, FilmKeyboard.WHEEL_UP, FilmKeyboard.WHEEL_DOWN);
        Set<String> names = new HashSet<>();
        for (List<FilmKeyboard.Key> keys : List.of(FilmKeyboard.KEYS, FilmKeyboard.MOUSE)) {
            for (FilmKeyboard.Key key : keys) {
                assertTrue(names.add(key.name()), key.name() + " occurs twice");
            }
        }
        names.removeAll(silent);
        assertEquals(104 - 1 + 9, names.size());
        for (String name : names) {
            InputConstants.Type type = name.startsWith("key.mouse") ? InputConstants.Type.MOUSE : InputConstants.Type.KEYBOARD;
            assertEquals(name, type == InputConstants.Type.MOUSE && name.matches(".*\\d")
                    ? type.getOrCreate(Integer.parseInt(name.substring(name.length() - 1))).getName() : InputConstants.getKey(name).getName());
        }
    }

    @Test
    void everyLegendKeepsAwayFromEachEdgeOfItsKeyEvenInAWideFont() {
        for (int widening : new int[] {2, 3, 6}) {
            ToIntFunction<String> font = label -> widening * GameFont.WIDTH.applyAsInt(label) / 2;
            for (List<FilmKeyboard.Key> keys : panels()) {
                for (FilmKeyboard.Key key : keys) {
                    String label = key.name().equals(FilmKeyboard.CPS) ? InputOverlay.cpsLabel(99, 99) : key.label();
                    if (label.isEmpty()) {
                        continue;
                    }
                    float pixel = KeyArt.pixel(label, key.width(), font);
                    float right = key.width() - KeyArt.inset(label, key.width(), font) - pixel * KeyArt.columns(label, font);
                    float above = (key.height() - pixel * KeyArt.rows(label)) / 2.0F;
                    assertTrue(KeyArt.inset(label, key.width(), font) >= KeyArt.PIXEL, label + " starts outside its key");
                    assertTrue(right >= KeyArt.PIXEL - 0.01F, label + " leaves " + right + " pixels at the right");
                    assertTrue(above >= KeyArt.PIXEL, label + " leaves " + above + " pixels above and below");
                    assertTrue(widening > 2 || pixel == KeyArt.PIXEL, label + " is drawn small");
                }
            }
        }
    }

    @Test
    void theKeyboardIsAsFarFromTheBottomAsFromTheSideAndCoversNothingBesideTheHotbar() {
        // BrainageHUD's film runs at scale 2, every other one at 3.
        for (int scale : new int[] {2, GUI_SCALE}) {
            int guiWidth = 1920 / scale;
            int guiHeight = 1080 / scale;
            int[] hotbar = {guiWidth / 2 - 91, guiHeight - 22, 182, 22};
            int vanilla = HotbarSides.vanillaIndicatorX(guiWidth, true);
            for (boolean onLeft : new boolean[] {false, true}) {
                int[][] video = InputOverlay.videoRects(InputOverlay.corner(guiWidth, guiHeight, scale, onLeft));
                int[] keyboard = InputOverlay.guiRect(video[0], scale);
                int[] mouse = InputOverlay.guiRect(video[1], scale);
                String place = "scale " + scale + ", on the left " + onLeft;
                assertEquals(5 * scale, onLeft ? video[0][0] : 1920 - video[0][0] - video[0][2], place);
                assertEquals(5 * scale, 1080 - video[0][1] - video[0][3], place);
                assertEquals(FilmKeyboard.PANEL_GAP, video[0][1] - video[1][1] - video[1][3], place);
                for (boolean offhandShown : new boolean[] {false, true}) {
                    int x = onLeft ? vanilla : HotbarSides.indicatorX(vanilla, guiWidth, true, offhandShown);
                    String overlap = ClientGameTestRecordingHud.firstOverlap(
                            new String[] {"keyboard", "mouse", "hotbar", "attack indicator", "offhand slot"},
                            keyboard, mouse, hotbar, HotbarSides.indicatorRect(x, guiHeight),
                            offhandShown ? HotbarSides.offhandRect(guiWidth, guiHeight, true) : null);
                    // Only this one has no room. R7 fails a film that shows it.
                    boolean covered = scale == GUI_SCALE && onLeft && offhandShown;
                    assertEquals(covered, overlap != null, place + ", offhand slot " + offhandShown + ": " + overlap);
                }
            }
        }
        assertTrue(InputOverlay.corner(GUI_WIDTH, GUI_HEIGHT, GUI_SCALE, false).left()
                >= (InputOverlay.chatColumnWidth(1.0, 1.0) + 5) * GUI_SCALE);
    }

    @Test
    void aRectangleCoversEveryGuiPixelItTouches() {
        assertArrayEquals(new int[] {244, 3, 90, 2}, InputOverlay.guiRect(new int[] {489, 7, 178, 2}, 2));
    }

    @Test
    void aFilmsIndicatorStandsWhereALeftHandedPlayerSeesIt() {
        int leftHanded = HotbarSides.vanillaIndicatorX(GUI_WIDTH, false);
        assertEquals(leftHanded, HotbarSides.indicatorX(HotbarSides.vanillaIndicatorX(GUI_WIDTH, true), GUI_WIDTH, true, false));
        assertEquals(leftHanded, HotbarSides.indicatorX(leftHanded, GUI_WIDTH, false, true));
    }

    @Test
    void aTypedCharacterLightsTheKeysThatTypeIt() {
        assertEquals(List.of("key.keyboard.slash"), FilmKeyboard.keysFor('/'));
        assertEquals(List.of("key.keyboard.a"), FilmKeyboard.keysFor('a'));
        assertEquals(List.of("key.keyboard.left.shift", "key.keyboard.a"), FilmKeyboard.keysFor('A'));
        assertEquals(List.of("key.keyboard.left.shift", "key.keyboard.minus"), FilmKeyboard.keysFor('_'));
        assertEquals(List.of(), FilmKeyboard.keysFor(0xE9));
    }

    @Test
    void textEnteredAtOnceLightsNoKeyAndLettersOneByOneDo() {
        InputOverlayState state = new InputOverlayState();
        state.typed(List.of("a"), 50L);
        assertTrue(state.typedWithin("a", 100L, InputOverlay.TYPED_MILLIS));
        assertFalse(state.typedWithin("a", 150L, InputOverlay.TYPED_MILLIS));
        state.typed(List.of("a"), 200L);
        state.typed(List.of("b"), 200L);
        state.typed(List.of("a"), 200L);
        assertFalse(state.typedWithin("a", 200L, InputOverlay.TYPED_MILLIS));
        assertFalse(state.typedWithin("b", 200L, InputOverlay.TYPED_MILLIS));
    }

    @Test
    void theChatColumnIsAsWideAsTheChatBackgroundReaches() {
        // getWidth is at most 320 and the background runs 12 pixels wider (ChatComponent.java:160-167).
        assertEquals(332, InputOverlay.chatColumnWidth(1.0, 1.0));
        // A narrower chat is narrower: getWidth(0.5) is floor(0.5 * 280 + 40) = 180, plus 12.
        assertEquals(192, InputOverlay.chatColumnWidth(0.5, 1.0));
        // chatScale is a UnitDouble, so it cannot pass 1 (OptionInstance.java:583-585). The widest
        // reachable column is 333, which a scale just under 1 reaches.
        assertEquals(333, InputOverlay.chatColumnWidth(1.0, 0.99));
        // A small chat at a small scale rounds up: the game's two float steps, not one multiply.
        assertEquals(52, InputOverlay.chatColumnWidth(0.0, 0.85));
    }

    @Test
    void aCapLightsInAHundredMillisecondsAndDimsInTheSameTime() {
        // KeystrokesHud lights a cap over 100 ms (KeystrokesHud.KEY_TRANSITION_DURATION_NANOS and advanceTransition at BrainageHUD edb596e).
        assertEquals(0.5F, InputOverlay.advance(0.0F, true, 50_000_000L), 1.0E-6F);
        assertEquals(1.0F, InputOverlay.advance(0.0F, true, 100_000_000L), 1.0E-6F);
        assertEquals(1.0F, InputOverlay.advance(0.9F, true, 100_000_000L), 1.0E-6F);
        assertEquals(0.5F, InputOverlay.advance(1.0F, false, 50_000_000L), 1.0E-6F);
        assertEquals(0.0F, InputOverlay.advance(0.1F, false, 100_000_000L), 1.0E-6F);
        // A frame that took longer than the transition finishes it rather than overshooting.
        assertEquals(1.0F, InputOverlay.advance(0.0F, true, 5_000_000_000L), 1.0E-6F);
        assertEquals(0.0F, InputOverlay.advance(1.0F, false, 5_000_000_000L), 1.0E-6F);
    }

    private static final double LEAST_TEXT_CONTRAST = 4.5;
    private static final double LEAST_KEY_CONTRAST = 1.5;

    private static double luminance(int colour) {
        double[] weights = {0.2126, 0.7152, 0.0722};
        double sum = 0.0;
        for (int channel = 0; channel < 3; channel++) {
            double value = (colour >> 16 - 8 * channel & 0xFF) / 255.0;
            sum += weights[channel] * (value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4));
        }
        return sum;
    }

    /** WCAG's contrast ratio. */
    private static double contrast(int first, int second) {
        double a = luminance(first) + 0.05;
        double b = luminance(second) + 0.05;
        return Math.max(a, b) / Math.min(a, b);
    }

    private static int over(int colour, int background) {
        double alpha = (colour >>> 24) / 255.0;
        int mixed = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            mixed |= (int) Math.round((colour >> shift & 0xFF) * alpha + (background >> shift & 0xFF) * (1.0 - alpha)) << shift;
        }
        return mixed;
    }

    @Test
    void everyKeyStandsOutFromTheBodyOnBlackWhiteAndGrass() {
        for (int background : new int[] {0x000000, 0xFFFFFF, 0x5B8731}) {
            int body = over(InputOverlay.BODY_COLOUR, background);
            double contrast = contrast(over(InputOverlay.keyColour(0.0F), body), body);
            assertTrue(contrast >= LEAST_KEY_CONTRAST, Integer.toHexString(background) + ": " + contrast);
        }
    }

    @Test
    void aLegendCanBeReadThroughoutTheFade() {
        for (int step = 0; step <= 255; step++) {
            float progress = step / 255.0F;
            double contrast = contrast(InputOverlay.textColour(progress), InputOverlay.keyColour(progress));
            assertTrue(contrast >= LEAST_TEXT_CONTRAST, progress + ": " + contrast);
        }
        assertEquals(InputOverlay.HELD_TEXT_COLOUR, InputOverlay.textColour(1.0F));
    }

    @Test
    void theCursorIsABlackArrowInAWhiteLineOnATransparentCorner() {
        assertEquals(0xFF000000, RecordingCursor.colour(4, 14));
        assertEquals(0xFFFFFFFF, RecordingCursor.colour(-2, 14));
        assertEquals(0, RecordingCursor.colour(20, 2));
    }

    @Test
    void theCursorTextureHoldsTheWholeArrow() {
        int last = RecordingCursor.SIZE - RecordingCursor.MARGIN - 1;
        for (int along = -RecordingCursor.MARGIN; along <= last; along++) {
            assertEquals(0, RecordingCursor.colour(-RecordingCursor.MARGIN, along));
            assertEquals(0, RecordingCursor.colour(last, along));
            assertEquals(0, RecordingCursor.colour(along, -RecordingCursor.MARGIN));
            assertEquals(0, RecordingCursor.colour(along, last));
        }
    }
}
