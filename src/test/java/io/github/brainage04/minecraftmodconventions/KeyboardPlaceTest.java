package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** BrainageHUD's config editor at GUI scale 2, whose lower buttons were under the keyboard. */
class KeyboardPlaceTest {
    private static final int SCALE = 2;
    private static final int WIDTH = 960;
    private static final int HEIGHT = 540;
    private static final KeyboardPlace.Place CORNER = InputOverlay.corner(WIDTH, HEIGHT, SCALE, false);
    private static final int[] ROW_BUTTON = {785, 480, 80, 24};
    private static final int[] SAVE = {483, 513, 200, 20};

    private static KeyboardPlace.Place choose(int[] wanted, List<int[]> inTheWay) {
        return KeyboardPlace.choose(CORNER, WIDTH, HEIGHT, SCALE, false, wanted, wanted, inTheWay);
    }

    @Test
    void theKeyboardGoesToTheMiddleAboveTheButtonsBelowTheList() {
        KeyboardPlace.Place place = choose(ROW_BUTTON, List.of(ROW_BUTTON, SAVE));
        assertEquals(KeyboardPlace.Spot.MIDDLE, place.spot());
        assertEquals((1920 - FilmKeyboard.WIDTH) / 2, place.left());
        assertEquals((SAVE[1] - InputOverlay.SCREEN_MARGIN) * SCALE, place.top() + FilmKeyboard.HEIGHT);
    }

    @Test
    void theKeyboardGoesToTheOtherCornerWhenTheMiddleIsTaken() {
        int[] panel = {380, 100, 200, 420};
        KeyboardPlace.Place place = choose(ROW_BUTTON, List.of(panel));
        assertEquals(KeyboardPlace.Spot.OTHER_CORNER, place.spot());
        assertEquals(InputOverlay.corner(WIDTH, HEIGHT, SCALE, true).left(), place.left());
        assertEquals(CORNER.top(), place.top());
    }

    @Test
    void theKeyboardGoesBackToItsCornerWhenTheMiddleIsWanted() {
        int[] inTheMiddle = {440, 460, 80, 24};
        assertEquals(CORNER, choose(inTheMiddle, List.of(inTheMiddle)));
    }

    @Test
    void neitherCornerMayHideTheNameOfTheRowThatIsClicked() {
        int[] row = {0, ROW_BUTTON[1], WIDTH, ROW_BUTTON[3]};
        for (boolean onLeft : new boolean[] {false, true}) {
            KeyboardPlace.Place corner = InputOverlay.corner(WIDTH, HEIGHT, SCALE, onLeft);
            KeyboardPlace.Place place = KeyboardPlace.choose(
                    corner, WIDTH, HEIGHT, SCALE, false, ROW_BUTTON, row, List.of(ROW_BUTTON, SAVE));
            assertEquals(KeyboardPlace.Spot.MIDDLE, place.spot(), "keyboard on the left " + onLeft);
        }
    }

    @Test
    void theKeyboardOfAnEditorEndsBeforeTheTooltipOfItsButtons() {
        int tooltipLeft = 642;
        KeyboardPlace.Place place = KeyboardPlace.choose(
                CORNER, WIDTH, HEIGHT, SCALE, true, ROW_BUTTON, ROW_BUTTON, List.of(ROW_BUTTON, SAVE));
        assertEquals(KeyboardPlace.Spot.MIDDLE, place.spot());
        assertTrue(place.left() + FilmKeyboard.WIDTH <= (tooltipLeft - InputOverlay.SCREEN_MARGIN) * SCALE);
    }

    @Test
    void whatIsClickedComesBeforeTheOtherButtons() {
        int[] everywhere = {0, 0, WIDTH, HEIGHT};
        KeyboardPlace.Place place = choose(ROW_BUTTON, List.of(everywhere));
        assertEquals(KeyboardPlace.Spot.OTHER_CORNER, place.spot());
        assertTrue(place.left() + FilmKeyboard.WIDTH < ROW_BUTTON[0] * SCALE);
    }
}
