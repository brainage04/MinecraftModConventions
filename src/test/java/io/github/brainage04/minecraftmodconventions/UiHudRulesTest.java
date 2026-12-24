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

/** Faults Thomas named in BrainageHUD on 23 and 24 December 2026, each beside the layout he approved. */
class UiHudRulesTest {
    private static final int WIDTH = 480;
    private static final int HEIGHT = 270;
    private static final int LINE = 10;
    private static final int MARGIN = 4;
    private static final int LETTER = 6;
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

        /** An element in a box that leaves the same space on every side. */
        Drawing element(String hud, int x, int y, String... lines) {
            return wideElement(hud, x, y, 0, lines);
        }

        /** {@code >} pushes the rest of a line to the right edge, and {@code ^} before a line centres it. */
        Drawing wideElement(String hud, int x, int y, int width, String... lines) {
            int widest = Math.max(width, Stream.of(lines).mapToInt(Drawing::width).max().orElseThrow());
            // A line ends with the empty column of its last letter.
            box(hud, x, y, widest - 1 + 2 * MARGIN, lines.length * LINE - 1 + 2 * MARGIN, HALF_DARK);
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
                arguments("half of the lines use both edges",
                        drawing().element("Position", 4, 4, "X:>128.5 [00]", "Y:>-60.0 [04]", "C: 10869/83064", "NW (-X)", "15 sky"),
                        "\"NW (-X)\" and \"15 sky\" stay at the left, while 2 lines use both edges, in Position",
                        drawing().element("Position", 4, 4, "X:>128.5 [00]", "Y:>-60.0 [04]", "C: 10869/83064", "NW>(-X)", ">Plains")),
                arguments("lines on the left of a box in the middle",
                        drawing().wideElement("Fishing", 177, 60, 120, "Bobber in open water", "No fish"),
                        "Fishing is in the middle of the screen, and its lines are not centred",
                        drawing().wideElement("Fishing", 177, 60, 120, "^Bobber in open water", "^No fish")),
                arguments("text on the wrong side",
                        drawing().element("Date", 385, 4, "Thu 24 Dec 2026", "18:07"),
                        "Date is on the right of the screen, and its lines are aligned left",
                        drawing().element("Date", 385, 4, "Thu 24 Dec 2026", ">18:07")),
                arguments("text off the centre of its box",
                        drawing().box("Bar", 4, 4, 100, 17, HALF_DARK).line("Bar", 10, 8, "60 FPS"),
                        "\"60 FPS\" in Bar has 6 on the left and 61 on the right",
                        drawing().box("Bar", 4, 4, 45, 17, HALF_DARK).line("Bar", 10, 8, "60 FPS")),
                arguments("text that leaves its box",
                        drawing().box("Key", 4, 4, 20, 17, HALF_DARK).line("Key", 6, 8, "Shift"),
                        "\"Shift\" in Key reaches 11 out of its box",
                        drawing().box("Key", 4, 4, 37, 17, HALF_DARK).line("Key", 8, 8, "Shift")),
                arguments("text closer to the sides than to the top",
                        drawing().box("Key", 4, 4, 31, 17, HALF_DARK).line("Key", 5, 8, "Shift"),
                        "\"Shift\" in Key has 1 at the side and needs at least 4",
                        drawing().box("Key", 4, 4, 37, 17, HALF_DARK).line("Key", 8, 8, "Shift")),
                arguments("a number that touches its icon",
                        drawing().box("Armour", 4, 4, 60, 40, HALF_DARK).icon("Armour", 10, 10).line("Armour", 10, 26, "105"),
                        "\"105\" in Armour is 0 away from the shape beside it, and needs 2",
                        drawing().box("Armour", 4, 4, 60, 40, HALF_DARK).icon("Armour", 10, 10).line("Armour", 10, 28, "105")),
                arguments("white text on snow",
                        drawing().line("Date", 4, 4, "18:07"),
                        "Date has no outline, and white text on snow has a contrast of 1.0 there: it needs 3.0, which takes a darker backdrop",
                        drawing().element("Date", 4, 4, "18:07")),
                arguments("a dark name on a dark box",
                        drawing().box("Chat", 4, 4, 31, 17, DARK).line("Chat", 8, 8, "Name", 0xFFAA00AA, 1),
                        "\"Name\" in Chat has a contrast of 3.3 at night, and needs 4.5",
                        drawing().box("Chat", 4, 4, 31, 17, DARK).line("Chat", 8, 8, "Name", 0xFFFF55FF, 1)),
                arguments("letters too small to draw whole",
                        drawing().box("Armour", 4, 4, 14, 12, HALF_DARK).line("Armour", 8, 8, "105", WHITE, 0.4F),
                        "\"105\" in Armour is drawn at 40 percent, which leaves less than one pixel for each pixel of the font",
                        drawing().box("Armour", 4, 4, 16, 12, HALF_DARK).line("Armour", 8, 8, "105", WHITE, 0.5F)),
                arguments("boxes with different gaps",
                        drawing().element("One", 4, 4, "One 1").element("Two", 4, 21, "Two 2").element("Three", 4, 41, "Six 3"),
                        "Two and Three are 3 apart, the other elements 0",
                        drawing().element("One", 4, 4, "One 1").element("Two", 4, 21, "Two 2").element("Three", 4, 38, "Six 3")),
                arguments("boxes that overlap",
                        drawing().element("One", 4, 4, "One 1").element("Two", 4, 19, "Two 2"),
                        "the boxes of One and Two overlap by 35 by 2",
                        drawing().element("One", 4, 4, "One 1").element("Two", 4, 21, "Two 2")),
                arguments("an element that stands lower than its neighbour",
                        drawing().element("Date", 300, 4, "18:07").element("Keys", 337, 10, "W S"),
                        "Date and Keys are beside each other, and their top edges are 6 apart",
                        drawing().element("Date", 300, 4, "18:07").element("Keys", 337, 4, "W S")),
                arguments("a boss bar closer than the edge of the screen",
                        drawing().element("Date", 4, 4, "18:07").box(UiLayout.GAME, 43, 3, 182, 5, WHITE),
                        "Date is 2 away from the game's own HUD, and 4 from the edge of the screen",
                        drawing().element("Date", 4, 4, "18:07").box(UiLayout.GAME, 45, 3, 182, 5, WHITE)),
                arguments("text over what the game draws",
                        drawing().element("Date", 4, 4, "18:07").box(UiLayout.GAME, 30, 3, 182, 5, WHITE),
                        "Date covers the game's own HUD by 11 by 4",
                        drawing().element("Date", 4, 4, "18:07").box(UiLayout.GAME, 45, 3, 182, 5, WHITE)));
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
    void namesWhatLeftItsNeighbour() {
        Drawing before = drawing().element("Date", 300, 4, "18:07").element("Keys", 337, 4, "W S").element("Food", 337, 21, "F D");
        Drawing bar = drawing().box(UiLayout.GAME, 337, 3, 30, 20, WHITE);
        Drawing lower = drawing().element("Date", 200, 4, "18:07").element("Keys", 237, 30, "W S").element("Food", 237, 47, "F D");
        Drawing aside = drawing().element("Date", 200, 4, "18:07").element("Keys", 237, 4, "W S").element("Food", 337, 24, "F D");
        bar.layout.shapes().forEach(shape -> List.of(lower, aside).forEach(drawing -> drawing.layout.shapes().add(shape)));
        assertEquals(List.of("Keys is 26 lower than Date, and the two stood level before"),
                UiHudRules.moves(before.layout, lower.layout).stream().map(UiRules.Finding::message).toList());
        assertEquals(List.of("Keys is 100 beside the edge of Food, and the two stood above each other before"),
                UiHudRules.moves(before.layout, aside.layout).stream().map(UiRules.Finding::message).toList());
    }
}
