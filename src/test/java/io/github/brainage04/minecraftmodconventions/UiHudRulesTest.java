package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.UiLayout.Box;
import io.github.brainage04.minecraftmodconventions.UiLayout.Shape;
import io.github.brainage04.minecraftmodconventions.UiLayout.Text;
import io.github.brainage04.minecraftmodconventions.UiLayout.Word;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/** Faults Thomas named in his HUDs from 23 to 25 December 2026, each beside a layout without it. */
class UiHudRulesTest {
    private static final int WIDTH = 480;
    private static final int HEIGHT = 270;
    private static final int LINE = 10;
    private static final int MARGIN = 4;
    private static final int LETTER = 6;
    private static final int LETTER_ROWS = 7;
    private static final int SPACE = 4;
    private static final int GUI_SCALE = 2;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int HALF_DARK = 0x80000000;
    private static final int DARK = 0xE0000000;

    /** Draws HUD elements on a screen of 480 by 270. In a line, {@code {8}} is a gap of 8 and a space is one of 4. */
    private static final class Drawing {
        private static final Pattern PART = Pattern.compile("\\{(\\d+)}| |[^ {]+");
        private final UiLayout layout = new UiLayout(WIDTH, HEIGHT, false, List.of(), new ArrayList<>(), new ArrayList<>());

        Drawing box(String hud, int x, int y, int width, int height, int colour) {
            layout.shapes().add(new Shape(new Box(x, y, width, height), colour, 0, 0, false, true, hud));
            return this;
        }

        Drawing icon(String hud, int x, int y) {
            layout.shapes().add(new Shape(new Box(x, y, 16, 16), 0, 0, 0, false, false, hud));
            return this;
        }

        Drawing line(String hud, int x, int y, String line) {
            return line(hud, x, y, line, WHITE, 1);
        }

        Drawing line(String hud, int x, int y, String line, int colour, float scale) {
            List<Word> words = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            float at = x;
            Matcher parts = PART.matcher(line);
            while (parts.find()) {
                if (parts.group(1) != null) {
                    at += Integer.parseInt(parts.group(1));
                    text.append(' ');
                } else if (parts.group().equals(" ")) {
                    at += SPACE * scale;
                    text.append(' ');
                } else {
                    int start = Math.round(at);
                    at += parts.group().length() * LETTER * scale;
                    words.add(new Word(parts.group(), start, Math.round(at)));
                    text.append(parts.group());
                }
            }
            Box whole = new Box(x, y, Math.round(at) - x, Math.round(9 * scale));
            layout.texts().add(new Text(text.toString(), words, whole, whole, colour, scale, true, null, false,
                    !hud.equals(UiLayout.GAME), hud));
            return this;
        }

        Drawing crosshair() {
            return box(UiLayout.GAME, 232, 127, 15, 15, WHITE);
        }

        /** Text without a box, readable by the copies around it. */
        Drawing outlined(String hud, int x, int y, String line) {
            for (int copy = 0; copy <= 4; copy++) {
                line(hud, x, y, line);
            }
            return this;
        }

        /** An element in a box that leaves the same space around its letters on every side. */
        Drawing element(String hud, int x, int y, String... lines) {
            return wideElement(hud, x, y, 0, lines);
        }

        /** {@code >} pushes the rest of a line to the right edge, and {@code ^} before a line centres it. */
        Drawing wideElement(String hud, int x, int y, int width, String... lines) {
            int widest = Math.max(width, Stream.of(lines).mapToInt(Drawing::width).max().orElseThrow());
            // A line ends with the empty column of its last letter.
            box(hud, x, y, widest - 1 + 2 * MARGIN, (lines.length - 1) * LINE + LETTER_ROWS + 2 * MARGIN, HALF_DARK);
            for (int index = 0; index < lines.length; index++) {
                int rest = widest - width(lines[index]);
                String line = lines[index].replace(">", "{" + rest + "}").replace("^", "{" + rest / 2 + "}");
                line(hud, x + MARGIN, y + MARGIN + index * LINE, line);
            }
            return this;
        }

        private static int width(String line) {
            int width = 0;
            Matcher parts = PART.matcher(line.replaceAll("[>^]", ""));
            while (parts.find()) {
                width += parts.group(1) != null ? Integer.parseInt(parts.group(1))
                        : parts.group().equals(" ") ? SPACE : parts.group().length() * LETTER;
            }
            return width;
        }
    }

    private static Drawing drawing() {
        return new Drawing();
    }

    private static List<String> judge(Drawing drawing) {
        return UiHudRules.judge(drawing.layout, GUI_SCALE).stream().map(UiRules.Finding::message).toList();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("faults")
    void findsTheFaultAndPassesTheApprovedLayout(String name, Drawing fault, String message, Drawing approved) {
        assertTrue(judge(fault).contains(message), () -> "the fault gives " + judge(fault));
        assertEquals(List.of(), judge(approved), "the approved layout");
    }

    static Stream<Arguments> faults() {
        return Stream.of(
                arguments("spaces that hold a place for longer numbers",
                        drawing().element("Reach", 4, 4, "Block:{12}8,{12}64,{12}8"),
                        "\"Block: 8, 64, 8\" is filled up with spaces, in Reach",
                        drawing().element("Reach", 4, 4, "Block: 8, 64, 8")),
                arguments("a heading that sticks out",
                        drawing().element("Entities", 4, 4, "Entities:{70}>3", "{12}Creatures:{12}>1", "{12}Monsters:>0"),
                        "\"Creatures: 1\" starts 12 and ends 0 away from the edges of the other lines, in Entities",
                        drawing().element("Entities", 4, 4, "Entities:", "Creatures:{60}1", "Monsters:>0")),
                arguments("a value close to its name",
                        drawing().element("Entities", 4, 4, "Creatures:>1", "Water Creatures: 0", "Monsters:>0"),
                        "\"Water Creatures: 0\" has 4 between the name and the value, and needs at least 11, in Entities",
                        drawing().element("Entities", 4, 4, "Creatures:>1", "Water Creatures:{12}0", "Monsters:>0")),
                arguments("names and values drawn as two texts",
                        drawing().box("Speed", 4, 4, 107, 25, HALF_DARK).line("Speed", 8, 8, "Speed:").line("Speed", 78, 8, "12345")
                                .line("Speed", 8, 18, "FPS:").line("Speed", 71, 18, "144"),
                        "\"FPS: 144\" starts 0 and ends 19 away from the edges of the other lines, in Speed",
                        drawing().box("Speed", 4, 4, 107, 25, HALF_DARK).line("Speed", 8, 8, "Speed:").line("Speed", 78, 8, "12345")
                                .line("Speed", 8, 18, "FPS:").line("Speed", 90, 18, "144")),
                arguments("names and values as two texts in a box with a border",
                        drawing().box("Speed", 3, 3, 109, 27, WHITE).box("Speed", 4, 4, 107, 25, DARK).line("Speed", 8, 8, "Speed:")
                                .line("Speed", 78, 8, "12345").line("Speed", 8, 18, "FPS:").line("Speed", 71, 18, "144"),
                        "\"FPS: 144\" starts 0 and ends 19 away from the edges of the other lines, in Speed",
                        drawing().box("Speed", 3, 3, 109, 27, WHITE).box("Speed", 4, 4, 107, 25, DARK).line("Speed", 8, 8, "Speed:")
                                .line("Speed", 78, 8, "12345").line("Speed", 8, 18, "FPS:").line("Speed", 90, 18, "144")),
                arguments("half of the lines use both edges",
                        drawing().element("Position", 4, 4, "X:>128.5 [00]", "Y:>-60.0 [04]", "C: 10869/83064", "NW (-X)", "15 sky"),
                        "\"NW (-X)\" starts 0 and ends 42 away from the edges of the other lines, in Position",
                        drawing().element("Position", 4, 4, "X:>128.5 [00]", "Y:>-60.0 [04]", "C: 10869/83064", "NW>(-X)", "Biome:>Grove")),
                arguments("a value whose name is left out",
                        drawing().element("Position", 4, 4, "X:>128.5 [00]", "Y:>-60.0 [04]", "C: 10869/83064", ">Cherry Grove"),
                        "\"Cherry Grove\" starts 12 and ends 0 away from the edges of the other lines, in Position",
                        drawing().element("Position", 4, 4, "X:>128.5 [00]", "Y:>-60.0 [04]", "C: 10869/83064", "Biome:>Grove")),
                arguments("lines on the left of a box in the middle",
                        drawing().wideElement("Fishing", 177, 60, 120, "Bobber in open water", "No fish"),
                        "Fishing is in the middle of the screen, and its lines are not centred",
                        drawing().wideElement("Fishing", 177, 60, 120, "^Bobber in open water", "^No fish")),
                arguments("text on the wrong side",
                        drawing().element("Date", 385, 4, "Thu 24 Dec 2026", "18:07"),
                        "Date is on the right of the screen, and its lines are aligned left",
                        drawing().element("Date", 385, 4, "Thu 24 Dec 2026", ">18:07")),
                arguments("text off the centre of its tile",
                        drawing().box("Bar", 4, 4, 108, 23, HALF_DARK).box("Bar", 8, 8, 100, 15, HALF_DARK).line("Bar", 14, 12, "60 FPS"),
                        "\"60 FPS\" in Bar has 6 on the left and 61 on the right",
                        drawing().box("Bar", 4, 4, 53, 23, HALF_DARK).box("Bar", 8, 8, 45, 15, HALF_DARK).line("Bar", 14, 12, "60 FPS")),
                arguments("text that leaves its box",
                        drawing().box("Key", 4, 4, 20, 15, HALF_DARK).line("Key", 6, 8, "Shift"),
                        "\"Shift\" in Key reaches 11 out of its box",
                        drawing().box("Key", 4, 4, 37, 15, HALF_DARK).line("Key", 8, 8, "Shift")),
                arguments("text closer to the sides than to the top",
                        drawing().box("Key", 4, 4, 39, 23, HALF_DARK).box("Key", 8, 8, 31, 15, HALF_DARK).line("Key", 9, 12, "Shift"),
                        "\"Shift\" in Key has 1 at the side and needs at least 4",
                        drawing().box("Key", 4, 4, 45, 23, HALF_DARK).box("Key", 8, 8, 37, 15, HALF_DARK).line("Key", 12, 12, "Shift")),
                arguments("a number that touches its icon",
                        drawing().box("Armour", 4, 4, 60, 40, HALF_DARK).icon("Armour", 10, 10).line("Armour", 10, 26, "105"),
                        "\"105\" in Armour is 0 away from the shape beside it, and needs 2",
                        drawing().box("Armour", 4, 4, 60, 37, HALF_DARK).icon("Armour", 10, 10).line("Armour", 10, 28, "105")),
                arguments("an empty row below the letters",
                        drawing().box("Walk", 4, 4, 31, 17, HALF_DARK).line("Walk", 8, 8, "Walk"),
                        "Walk has 4 on the left, 4 on the right, 4 above and 6 below what it shows",
                        drawing().box("Walk", 4, 4, 31, 15, HALF_DARK).line("Walk", 8, 8, "Walk")),
                arguments("keys in a box that is stretched to the width of its neighbours",
                        drawing().box("Keys", 4, 4, 80, 25, HALF_DARK).box("Keys", 34, 8, 20, 17, HALF_DARK).line("Keys", 41, 13, "W"),
                        "Keys has 30 on the left, 30 on the right, 4 above and 4 below what it shows",
                        drawing().box("Keys", 4, 4, 28, 25, HALF_DARK).box("Keys", 8, 8, 20, 17, HALF_DARK).line("Keys", 15, 13, "W")),
                arguments("an empty row below the letters of a box with a border",
                        drawing().box("Walk", 4, 4, 31, 17, HALF_DARK).box("Walk", 4, 4, 31, 1, WHITE).line("Walk", 8, 8, "Walk"),
                        "Walk has 4 on the left, 4 on the right, 4 above and 6 below what it shows",
                        drawing().box("Walk", 4, 4, 31, 15, HALF_DARK).box("Walk", 4, 4, 31, 1, WHITE).line("Walk", 8, 8, "Walk")),
                arguments("white text on snow",
                        drawing().line("Date", 4, 4, "18:07"),
                        "Date has no outline, and white text on snow has a contrast of 1.0 there: it needs 3.0, which takes a darker backdrop",
                        drawing().element("Date", 4, 4, "18:07")),
                arguments("white text on a white box",
                        drawing().box("Key", 4, 4, 31, 15, WHITE).line("Key", 8, 8, "Name"),
                        "Key has no outline, and white text on snow has a contrast of 1.0 there: it needs 3.0, which takes a darker backdrop",
                        drawing().element("Key", 4, 4, "Name")),
                arguments("a dark name on a dark box",
                        drawing().box("Chat", 4, 4, 31, 15, DARK).line("Chat", 8, 8, "Name", 0xFFAA00AA, 1),
                        "\"Name\" in Chat has a contrast of 3.3 at night, and needs 4.5",
                        drawing().box("Chat", 4, 4, 31, 15, DARK).line("Chat", 8, 8, "Name", 0xFFFF55FF, 1)),
                arguments("letters too small to draw whole",
                        drawing().box("Armour", 4, 4, 14, 12, HALF_DARK).line("Armour", 8, 8, "105", WHITE, 0.4F),
                        "\"105\" in Armour is drawn at 40 percent, which leaves less than one pixel for each pixel of the font",
                        drawing().box("Armour", 4, 4, 16, 12, HALF_DARK).line("Armour", 8, 8, "105", WHITE, 0.5F)),
                arguments("boxes with different gaps",
                        drawing().element("One", 4, 4, "One 1").element("Two", 4, 19, "Two 2").element("Three", 4, 37, "Six 3"),
                        "Two and Three are 3 apart, the other elements 0",
                        drawing().element("One", 4, 4, "One 1").element("Two", 4, 19, "Two 2").element("Three", 4, 34, "Six 3")),
                arguments("low elements without a box, one further down",
                        drawing().outlined("One", 4, 4, "One 1").outlined("Two", 4, 14, "Two 2").outlined("Three", 4, 28, "Six 3"),
                        "Two and Three are 5 apart, the other elements 1",
                        drawing().outlined("One", 4, 4, "One 1").outlined("Two", 4, 14, "A much wider line").outlined("Three", 4, 24, "Six 3")),
                arguments("boxes that overlap",
                        drawing().element("One", 4, 4, "One 1").element("Two", 4, 17, "Two 2"),
                        "the boxes of One and Two overlap by 35 by 2",
                        drawing().element("One", 4, 4, "One 1").element("Two", 4, 19, "Two 2")),
                arguments("an element that stands lower than its neighbour",
                        drawing().element("Date", 300, 4, "18:07").element("Keys", 337, 10, "W S"),
                        "Date and Keys are beside each other, and their top edges are 6 apart",
                        drawing().element("Date", 300, 4, "18:07").element("Keys", 337, 4, "W S")),
                arguments("a boss bar closer than the edge of the screen",
                        drawing().element("Date", 4, 4, "18:07").box(UiLayout.GAME, 43, 3, 182, 5, WHITE),
                        "Date is 2 away from the game's own HUD, and 4 from the edge of the screen",
                        drawing().element("Date", 4, 4, "18:07").box(UiLayout.GAME, 45, 3, 182, 5, WHITE)),
                arguments("a box that touches a boss bar",
                        drawing().element("Date", 4, 4, "18:07").box(UiLayout.GAME, 41, 3, 182, 5, WHITE),
                        "Date is 0 away from the game's own HUD, and 4 from the edge of the screen",
                        drawing().element("Date", 4, 4, "18:07").box(UiLayout.GAME, 45, 3, 182, 5, WHITE)),
                arguments("text over what the game draws",
                        drawing().element("Date", 4, 4, "18:07").box(UiLayout.GAME, 30, 3, 182, 5, WHITE),
                        "Date covers the game's own HUD by 11 by 4",
                        drawing().element("Date", 4, 4, "18:07").box(UiLayout.GAME, 45, 3, 182, 5, WHITE)),
                arguments("a box over the last row of the crosshair",
                        drawing().crosshair().element("Reach", 221, 138, "Block").element("Date", 4, 4, "18:07"),
                        "Reach covers the game's own HUD by 9 by 1",
                        drawing().crosshair().element("Reach", 221, 143, "Block").element("Date", 4, 4, "18:07")),
                arguments("a box far below the crosshair",
                        drawing().crosshair().element("Reach", 221, 165, "Block").element("Date", 4, 4, "18:07"),
                        "Reach is 26 away from the game's own HUD, and the usual space is 4",
                        drawing().crosshair().element("Reach", 221, 143, "Block").element("Date", 4, 4, "18:07")),
                arguments("a corner with two margins",
                        drawing().element("Keys", 442, 231, "W S D"),
                        "Keys is 24 away from the edge of the screen, and the usual space is 5",
                        drawing().element("Keys", 442, 250, "W S D")));
    }

    @Test
    void namesWhatMovedWithoutAReason() {
        Drawing before = drawing().element("Date", 4, 4, "18:07").element("Speed", 4, 200, "Speed 1");
        Drawing hidden = drawing().element("Date", 4, 30, "18:07").element("Speed", 4, 200, "Speed 1");
        Drawing inTheWay = drawing().element("Date", 4, 30, "18:07").box(UiLayout.GAME, 20, 1, 24, 24, WHITE);
        assertEquals(List.of("Date moved by 0,26, and nothing is in the way at the old place"),
                UiHudRules.moves(before.layout, hidden.layout).stream().map(UiRules.Finding::message).toList());
        assertEquals(List.of(), UiHudRules.moves(before.layout, inTheWay.layout));
    }

    @Test
    void namesWhatMovedInTheBottomRight() {
        Drawing before = drawing().crosshair().element("Keys", 442, 250, "W S D");
        Drawing after = drawing().crosshair().element("Keys", 442, 200, "W S D");
        assertEquals(List.of("Keys moved by 0,-50, and nothing is in the way at the old place"),
                UiHudRules.moves(before.layout, after.layout).stream().map(UiRules.Finding::message).toList());
        // Beside the scoreboard, the old place has less than the usual space, also when something stands at the very edge.
        Drawing full = drawing().element("Keys", 442, 200, "W S D").element("Date", 5, 5, "18:07").box("Armour", 300, 250, 40, 20, HALF_DARK);
        Drawing aside = drawing().element("Keys", 370, 200, "W S D").element("Date", 5, 5, "18:07").box("Armour", 300, 250, 40, 20, HALF_DARK)
                .box(UiLayout.GAME, 410, 216, 67, 40, WHITE);
        assertEquals(List.of(), UiHudRules.moves(full.layout, aside.layout));
    }

    @Test
    void namesWhatLeftItsNeighbour() {
        Drawing before = drawing().element("Date", 300, 4, "18:07").element("Keys", 337, 4, "W S").element("Food", 337, 19, "F D");
        Drawing bar = drawing().box(UiLayout.GAME, 337, 3, 30, 20, WHITE);
        Drawing lower = drawing().element("Date", 200, 4, "18:07").element("Keys", 237, 30, "W S").element("Food", 237, 45, "F D");
        Drawing aside = drawing().element("Date", 200, 4, "18:07").element("Keys", 237, 4, "W S").element("Food", 337, 24, "F D");
        bar.layout.shapes().forEach(shape -> List.of(lower, aside).forEach(drawing -> drawing.layout.shapes().add(shape)));
        assertEquals(List.of("Keys is 26 lower than Date, and the two stood level before"),
                UiHudRules.moves(before.layout, lower.layout).stream().map(UiRules.Finding::message).toList());
        assertEquals(List.of("Keys is 100 beside the edge of Food, and the two stood above each other before"),
                UiHudRules.moves(before.layout, aside.layout).stream().map(UiRules.Finding::message).toList());
    }
}
