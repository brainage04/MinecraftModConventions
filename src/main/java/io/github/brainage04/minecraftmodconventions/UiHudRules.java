package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.UiLayout.Box;
import io.github.brainage04.minecraftmodconventions.UiLayout.Shape;
import io.github.brainage04.minecraftmodconventions.UiLayout.Text;
import io.github.brainage04.minecraftmodconventions.UiLayout.Word;
import io.github.brainage04.minecraftmodconventions.UiRules.Finding;
import io.github.brainage04.minecraftmodconventions.UiRules.Rule;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

/** The layout rules for HUD elements: their lines, their boxes, and their places beside each other and the game's own HUD. */
final class UiHudRules {
    /** Rounding a centre or a scaled text moves an edge by one. */
    private static final int ROUNDING = 1;
    /** A space is 4 wide, or 5 in bold, so a wider gap was put there on purpose. */
    private static final int WIDE_GAP = 6;
    /** Three spaces, less the empty column after a name's last letter: closer than that, a name and its value read as one phrase. */
    private static final int VALUE_GAP = 11;
    /** Hotbar slots are 20 wide and their items 16 (26.3 Hud.java:594), which leaves 2 on each side. */
    private static final int ICON_GAP = 2;
    /** WCAG 2.2, 1.4.3: 4.5 for text, and 3 for large text (https://www.w3.org/TR/WCAG22/#contrast-minimum). */
    private static final double CONTRAST = 4.5;
    private static final double LARGE_CONTRAST = 3;
    /** An outline takes a copy on each of the four sides. */
    private static final int OUTLINE_COPIES = 4;
    /** Capital letters fill 7 rows, and the tail of a g one more (26.3 font/include/default.json: ascent 7, height 8). */
    private static final int LETTER_ROWS = 7;
    private static final int TAIL_ROWS = 8;
    /** The cross covers the middle 9 of its picture of 15 by 15 (26.3 hud/crosshair.png). */
    private static final int CROSSHAIR_EDGE = 3;
    private static final int FRAME_WIDTH = 1;
    /** What is further away than this belongs to nothing there. */
    private static final int TIED = 3 * UiRules.SECTION_GAP;
    private static final int WHITE = 0xFFFFFF;
    private static final int BLACK = 0;

    private UiHudRules() {
    }

    /** One row of an element, from its first letter to its last. */
    private record Line(List<Word> words, List<Text> texts, Box box) {
        int left() {
            return box.x();
        }

        int right() {
            return box.right();
        }

        String name() {
            return "\"" + String.join(" ", words.stream().map(Word::text).toList()) + "\"";
        }

        /** The gaps that are wider than a space. */
        long wideGaps() {
            long wide = 0;
            for (int next = 1; next < words.size(); next++) {
                if (words.get(next).x() - words.get(next - 1).right() >= WIDE_GAP) {
                    wide++;
                }
            }
            return wide;
        }

        /** What stands after a comma goes on with the list before it, so a gap there is only filled up. */
        boolean isNameAndValue() {
            return wideGaps() == 1 && !hasGapAfterComma();
        }

        private boolean hasGapAfterComma() {
            for (int next = 1; next < words.size(); next++) {
                if (words.get(next - 1).text().endsWith(",") && words.get(next).x() - words.get(next - 1).right() >= WIDE_GAP) {
                    return true;
                }
            }
            return false;
        }
    }

    /** {@code box} is the element's own box, or the area it draws on when it has none. */
    record Element(String name, Box box, boolean hasBox, List<Line> lines, List<Text> texts, Set<Text> outlined, List<Shape> shapes) {
        /** Without a box, the empty columns around the letters count as part of the element. */
        int tolerance() {
            return hasBox ? 0 : ROUNDING;
        }

        /** Two labels on tiles of their own are no name and value. */
        private boolean isPair(Line line) {
            return line.isNameAndValue() && line.texts().stream().noneMatch(text -> shapes.stream()
                    .anyMatch(shape -> shape.plain() && !shape.box().equals(box) && !isFrame(shape.box(), this) && shape.box().holdsMiddleOf(text.whole())));
        }

        private boolean touchesLeft(Line line) {
            return line.left() - left() <= ROUNDING;
        }

        private boolean touchesRight(Line line) {
            return right() - line.right() <= ROUNDING;
        }

        private boolean isCentred(Line line) {
            return Math.abs(line.left() - left() - (right() - line.right())) <= 2 * ROUNDING;
        }

        private int left() {
            return lines.stream().mapToInt(Line::left).min().orElseThrow();
        }

        private int right() {
            return lines.stream().mapToInt(Line::right).max().orElseThrow();
        }

        private boolean all(Predicate<Line> placed) {
            return lines.stream().allMatch(placed);
        }
    }

    static List<Finding> judge(UiLayout layout, int guiScale) {
        List<Finding> findings = new ArrayList<>();
        List<Element> elements = elements(layout);
        for (Element element : elements) {
            lines(element, layout.width(), findings);
            box(element, findings);
            space(element, findings);
            icons(element, findings);
            contrast(element, guiScale, findings);
        }
        places(elements, pieces(layout), layout, findings);
        return findings;
    }

    static List<Element> elements(UiLayout layout) {
        Set<String> names = new LinkedHashSet<>();
        layout.texts().forEach(text -> names.add(text.hud()));
        layout.shapes().forEach(shape -> names.add(shape.hud()));
        names.remove(UiLayout.GAME);
        List<Element> elements = new ArrayList<>();
        for (String name : names) {
            UiLayout own = layout.onlyHud(name);
            List<Text> texts = withoutOutlines(own.texts());
            Box drawn = own.drawn();
            Box box = own.shapes().stream().map(Shape::box)
                    .filter(shape -> !texts.isEmpty() && texts.stream().allMatch(text -> shape.holdsMiddleOf(text.whole())) && !covers(shape, layout))
                    .max(Comparator.comparingInt(shape -> shape.width() * shape.height())).orElse(null);
            elements.add(new Element(name, box == null ? drawn : box, box != null, lines(texts), texts, outlined(own.texts(), texts), own.shapes()));
        }
        return elements;
    }

    private static boolean covers(Box box, UiLayout layout) {
        return box.width() >= layout.width() && box.height() >= layout.height();
    }

    /** An outline is the same words again around the text, which is drawn last. */
    private static List<Text> withoutOutlines(List<Text> texts) {
        List<Text> kept = new ArrayList<>();
        for (int index = 0; index < texts.size(); index++) {
            Text text = texts.get(index);
            if (texts.subList(index + 1, texts.size()).stream().noneMatch(later -> UiRules.isSameLabel(text, later))) {
                kept.add(text);
            }
        }
        return kept;
    }

    private static Set<Text> outlined(List<Text> drawn, List<Text> kept) {
        Set<Text> outlined = new HashSet<>();
        for (Text text : kept) {
            if (drawn.stream().filter(other -> UiRules.isSameLabel(text, other)).count() > OUTLINE_COPIES) {
                outlined.add(text);
            }
        }
        return outlined;
    }

    private static List<Line> lines(List<Text> texts) {
        List<List<Text>> rows = new ArrayList<>();
        for (Text text : texts.stream().sorted(Comparator.comparingInt((Text text) -> text.whole().y())).toList()) {
            List<Text> last = rows.isEmpty() ? null : rows.getLast();
            if (last == null || text.whole().middleY() >= last.getFirst().whole().bottom()) {
                last = new ArrayList<>();
                rows.add(last);
            }
            last.add(text);
        }
        return rows.stream().map(row -> {
            List<Word> words = row.stream().flatMap(text -> text.words().stream()).sorted(Comparator.comparingInt(Word::x)).toList();
            Box box = row.stream().map(Text::whole).reduce(Box::and).orElseThrow();
            int left = words.getFirst().x();
            int right = words.stream().mapToInt(Word::right).max().orElseThrow();
            return new Line(words, row, new Box(left, box.y(), right - left, box.height()));
        }).toList();
    }

    private static void lines(Element element, int screenWidth, List<Finding> findings) {
        List<Line> lines = element.lines();
        for (Line line : lines) {
            boolean spansBox = element.isPair(line) && (lines.size() > 1 || element.hasBox());
            if (line.texts().stream().anyMatch(text -> wideGaps(text) > 0) && !spansBox) {
                findings.add(finding(Rule.LINES, element, "filled with spaces", line.name() + " is filled up with spaces", line));
                break;
            }
        }
        if (lines.size() < 2) {
            return;
        }
        List<Line> pairs = lines.stream().filter(element::isPair).toList();
        // One line that uses both edges makes a column, and only a heading stays out of it.
        for (Line line : lines) {
            boolean fills = pairs.contains(line) || pairs.size() >= 2 && line != lines.getFirst();
            if (fills && !(element.touchesLeft(line) && element.touchesRight(line))) {
                findings.add(finding(Rule.LINES, element, "line off the edge", "%s starts %d and ends %d away from the edges of the other lines"
                        .formatted(line.name(), line.left() - element.left(), element.right() - line.right()), line));
                break;
            }
        }
        if (pairs.size() >= 2) {
            for (Line line : lines) {
                // A name of one letter stands out without the gap.
                if (line.words().size() > 1) {
                    int end = nameEnd(line);
                    if (end > 0 && line.words().get(end - 1).text().length() + end > 3
                            && line.words().get(end).x() - line.words().get(end - 1).right() < VALUE_GAP * line.texts().getFirst().scale()) {
                        findings.add(finding(Rule.LINES, element, "value gap", "%s has %d between the name and the value, and needs at least %d"
                                .formatted(line.name(), line.words().get(end).x() - line.words().get(end - 1).right(), VALUE_GAP), line));
                        break;
                    }
                }
            }
        }
        side(element, !pairs.isEmpty(), screenWidth, findings);
    }

    /** How many words the name before a colon has, or 0 when the line has no name and value. */
    private static int nameEnd(Line line) {
        for (int index = 0; index < line.words().size() - 1; index++) {
            if (line.words().get(index).text().endsWith(":")) {
                return index + 1;
            }
        }
        return 0;
    }

    private static long wideGaps(Text text) {
        long wide = 0;
        for (int next = 1; next < text.words().size(); next++) {
            if (text.words().get(next).x() - text.words().get(next - 1).right() >= WIDE_GAP * text.scale()) {
                wide++;
            }
        }
        return wide;
    }

    /** Text follows its side of the screen: left on the left, right on the right, centred in the middle. */
    private static void side(Element element, boolean usesBothEdges, int screenWidth, List<Finding> findings) {
        boolean left = element.all(element::touchesLeft);
        boolean right = element.all(element::touchesRight);
        boolean centred = element.all(element::isCentred);
        if (left && right || centred) {
            return;
        }
        Box box = element.box();
        int before = box.x();
        int after = screenWidth - box.right();
        String wrong = null;
        if (Math.abs(before - after) <= 2 * ROUNDING) {
            wrong = "is in the middle of the screen, and its lines are not centred";
        } else if (!usesBothEdges && box.x() >= screenWidth / 2 && left) {
            wrong = "is on the right of the screen, and its lines are aligned left";
        } else if (!usesBothEdges && box.right() <= screenWidth / 2 && right) {
            wrong = "is on the left of the screen, and its lines are aligned right";
        }
        if (wrong != null) {
            findings.add(new Finding(Rule.LINES, element.name() + " side", element.name() + " " + wrong, List.of(box)));
        }
    }

    /** A text keeps inside the box it is drawn on, with the same space on both sides when it is alone on a key or a tile. */
    private static void box(Element element, List<Finding> findings) {
        for (Text text : element.texts()) {
            Shape around = element.shapes().stream().filter(shape -> shape.plain() && shape.box().holdsMiddleOf(text.whole()))
                    .min(Comparator.comparingInt(shape -> shape.box().width() * shape.box().height())).orElse(null);
            if (around == null) {
                continue;
            }
            Box box = around.box();
            int before = text.words().getFirst().x() - box.x();
            // The last letter ends with an empty column.
            int after = box.right() - text.words().getLast().right() + 1;
            int above = text.whole().y() - box.y();
            int below = box.bottom() - text.whole().y() - Math.round(LETTER_ROWS * text.scale());
            String words = "\"" + text.text().strip() + "\" in " + element.name();
            boolean isTile = !box.equals(element.box()) && element.texts().stream().filter(other -> box.holdsMiddleOf(other.whole())).count() == 1
                    && element.shapes().stream().noneMatch(shape -> !shape.box().equals(box) && box.holds(shape.box()));
            if (Math.min(before, after) < 0 || above < 0 || below < 0) {
                findings.add(new Finding(Rule.BOX, words + " over", "%s reaches %d out of its box".formatted(words,
                        -Math.min(Math.min(before, after), Math.min(above, below))), List.of(text.whole(), box)));
            } else if (isTile && Math.abs(before - after) > ROUNDING + 1) {
                findings.add(new Finding(Rule.BOX, element.name() + " off centre", "%s has %d on the left and %d on the right"
                        .formatted(words, before, after), List.of(text.whole(), box)));
            } else if (isTile && Math.min(before, after) < Math.min(above, below) - ROUNDING) {
                findings.add(new Finding(Rule.BOX, element.name() + " cramped", "%s has %d at the side and needs at least %d"
                        .formatted(words, Math.min(before, after), Math.min(above, below)), List.of(text.whole(), box)));
            }
        }
    }

    /**
     * What an element shows has the same space to its box on every side. A line of text may end earlier, so of the left and the
     * right only the nearer side counts, and neither for text in the middle.
     */
    private static void space(Element element, List<Finding> findings) {
        if (!element.hasBox()) {
            return;
        }
        Box box = element.box();
        List<Box> inside = element.shapes().stream().map(Shape::box).filter(shape -> shape.width() > 0 && shape.height() > 0 && !shape.equals(box) && !isFrame(shape, element)).toList();
        int left = Math.min(edge(inside, Box::x), element.left()) - box.x();
        // The last letter ends with an empty column.
        int right = box.right() - Math.max(-edge(inside, shape -> -shape.right()), element.right() - 1);
        int top = Math.min(edge(inside, Box::y), edge(element.texts().stream().map(Text::whole).toList(), Box::y)) - box.y();
        int bottom = space(element, inside, LETTER_ROWS);
        int rounding = roundingOf(element);
        boolean isEven = Math.abs(top - bottom) <= rounding || Math.abs(top - space(element, inside, TAIL_ROWS)) <= rounding;
        boolean isTextInTheMiddle = inside.isEmpty() && Math.abs(left - right) <= 2 * ROUNDING;
        int nearer = Math.min(left, right);
        boolean isWide = !isTextInTheMiddle && nearer > Math.max(top, bottom) + ROUNDING;
        boolean isTight = nearer < Math.min(top, bottom) - ROUNDING;
        if (!isEven || isWide || isTight) {
            findings.add(new Finding(Rule.BOX, element.name() + " space", "%s has %d on the left, %d on the right, %d above and %d below what it shows"
                    .formatted(element.name(), left, right, top, bottom), List.of(box)));
        }
    }

    /** The background inside a border, or a line along an edge of the box. */
    private static boolean isFrame(Box shape, Element element) {
        Box box = element.box();
        boolean isLine = shape.width() <= FRAME_WIDTH && (shape.x() <= box.x() || shape.right() >= box.right())
                || shape.height() <= FRAME_WIDTH && (shape.y() <= box.y() || shape.bottom() >= box.bottom());
        return isLine || shape.x() - box.x() <= FRAME_WIDTH && shape.y() - box.y() <= FRAME_WIDTH
                && box.right() - shape.right() <= FRAME_WIDTH && box.bottom() - shape.bottom() <= FRAME_WIDTH;
    }

    /** What a text draws: the last letter ends with an empty column, and the line height has empty rows. */
    private static Box letters(Text text) {
        int left = text.words().getFirst().x();
        return new Box(left, text.whole().y(), text.words().getLast().right() - 1 - left, Math.round(LETTER_ROWS * text.scale()));
    }

    /** The space below the lowest shape or the lowest row of letters. */
    private static int space(Element element, List<Box> inside, int rows) {
        int lowest = element.texts().stream().mapToInt(text -> text.whole().y() + Math.round(rows * text.scale())).max().orElseThrow();
        return element.box().bottom() - Math.max(lowest, -edge(inside, shape -> -shape.bottom()));
    }

    private static int edge(List<Box> boxes, ToIntFunction<Box> side) {
        return boxes.stream().mapToInt(side).min().orElse(Short.MAX_VALUE);
    }

    /** The picture of an icon can have empty rows at its edges. */
    private static int roundingOf(Element element) {
        return element.shapes().stream().allMatch(Shape::plain) ? 0 : 2 * ROUNDING;
    }

    /** Letters and an icon that touch run into each other. */
    private static void icons(Element element, List<Finding> findings) {
        for (Text text : element.texts()) {
            for (Shape shape : element.shapes()) {
                int apart = distance(letters(text), shape.box());
                if (apart >= 0 && apart < ICON_GAP && shape.box().width() > 0) {
                    findings.add(new Finding(Rule.BOX, element.name() + " icon", "\"%s\" in %s is %d away from the shape beside it, and needs %d"
                            .formatted(text.text().strip(), element.name(), apart, ICON_GAP), List.of(text.whole(), shape.box())));
                    return;
                }
            }
        }
    }

    /** The world behind a HUD can be snow or night. */
    private static void contrast(Element element, int guiScale, List<Finding> findings) {
        boolean faint = false;
        boolean dark = false;
        boolean small = false;
        for (Text text : element.texts()) {
            // White is the lightest text, so a backdrop that carries it on snow carries every light colour.
            int onSnow = behind(element, text, WHITE);
            double snow = Math.max(contrast(WHITE, onSnow), contrast(text.colour(), onSnow));
            double night = contrast(text.colour(), behind(element, text, BLACK));
            if (snow < LARGE_CONTRAST && !element.outlined().contains(text) && !faint) {
                faint = true;
                findings.add(new Finding(Rule.CONTRAST, element.name() + " snow",
                        "%s has no outline, and white text on snow has a contrast of %.1f there: it needs %.1f, which takes a darker backdrop"
                                .formatted(element.name(), snow, LARGE_CONTRAST), List.of(text.whole())));
            }
            if (night < CONTRAST && !dark) {
                dark = true;
                findings.add(new Finding(Rule.CONTRAST, element.name() + " night", "\"%s\" in %s has a contrast of %.1f at night, and needs %.1f"
                        .formatted(text.text().strip(), element.name(), night, CONTRAST), List.of(text.whole())));
            }
            if (text.scale() * guiScale < 1 && !small) {
                small = true;
                findings.add(new Finding(Rule.CONTRAST, element.name() + " small",
                        "\"%s\" in %s is drawn at %.0f percent, which leaves less than one pixel for each pixel of the font"
                                .formatted(text.text().strip(), element.name(), text.scale() * 100), List.of(text.whole())));
            }
        }
    }

    private static int behind(Element element, Text text, int world) {
        int colour = world;
        for (Shape shape : element.shapes()) {
            if (shape.plain() && shape.box().holdsMiddleOf(text.whole())) {
                colour = blend(shape.colour(), colour);
            }
        }
        return colour;
    }

    private static int blend(int over, int under) {
        int alpha = over >>> 24;
        int red = (((over >> 16) & 0xFF) * alpha + ((under >> 16) & 0xFF) * (255 - alpha)) / 255;
        int green = (((over >> 8) & 0xFF) * alpha + ((under >> 8) & 0xFF) * (255 - alpha)) / 255;
        int blue = ((over & 0xFF) * alpha + (under & 0xFF) * (255 - alpha)) / 255;
        return red << 16 | green << 8 | blue;
    }

    private static double contrast(int one, int other) {
        double light = Math.max(luminance(one), luminance(other));
        double dark = Math.min(luminance(one), luminance(other));
        return (light + 0.05) / (dark + 0.05);
    }

    /** https://www.w3.org/TR/WCAG22/#dfn-relative-luminance */
    private static double luminance(int colour) {
        return 0.2126 * linear(colour >> 16 & 0xFF) + 0.7152 * linear(colour >> 8 & 0xFF) + 0.0722 * linear(colour & 0xFF);
    }

    private static double linear(int channel) {
        double value = channel / 255.0;
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    /** What the game draws itself, without what covers the whole screen. */
    static List<Box> pieces(UiLayout layout) {
        UiLayout game = layout.onlyHud(UiLayout.GAME);
        List<Box> pieces = new ArrayList<>();
        game.texts().forEach(text -> pieces.add(text.whole()));
        Box middle = new Box(layout.width() / 2, layout.height() / 2, 1, 1);
        game.shapes().stream().map(Shape::box).filter(box -> !covers(box, layout)).map(box -> box.holds(middle)
                ? new Box(box.x() + CROSSHAIR_EDGE, box.y() + CROSSHAIR_EDGE, box.width() - 2 * CROSSHAIR_EDGE, box.height() - 2 * CROSSHAIR_EDGE)
                : box).forEach(pieces::add);
        return pieces;
    }

    private record Neighbours(Element first, Element second, boolean above, int gap) {
        int tolerance() {
            return Math.max(first.tolerance(), second.tolerance());
        }

        /** Two stacks that grow towards each other may leave any gap where they meet. */
        boolean isOneStack(UiLayout layout) {
            Box one = first.box();
            Box other = second.box();
            return side(one, layout.width()) == side(other, layout.width()) && side(one, layout.width()) != 0
                    && (!above || layout.height() - other.bottom() >= UiRules.SECTION_GAP);
        }

        /** -1 on the left of the screen, 1 on the right and 0 in the middle. */
        private static int side(Box box, int width) {
            int off = box.x() + box.right() - width;
            return Math.abs(off) <= 2 * ROUNDING ? 0 : Integer.signum(off);
        }
    }

    private static void places(List<Element> elements, List<Box> pieces, UiLayout layout, List<Finding> findings) {
        List<Neighbours> neighbours = new ArrayList<>();
        for (Element first : elements) {
            for (Element second : elements) {
                if (first == second) {
                    continue;
                }
                int sharedWidth = first.box().sharedWidth(second.box());
                int sharedHeight = first.box().sharedHeight(second.box());
                if (sharedWidth > 0 && sharedHeight > 0) {
                    if (first.name().compareTo(second.name()) < 0 && first.hasBox() && second.hasBox()) {
                        findings.add(new Finding(Rule.PLACES, first.name() + " and " + second.name(), "the boxes of %s and %s overlap by %d by %d"
                                .formatted(first.name(), second.name(), sharedWidth, sharedHeight), List.of(first.box(), second.box())));
                    }
                } else if (sharedWidth > 0 && second.box().y() >= first.box().bottom() && -sharedHeight < UiRules.SECTION_GAP
                        && isNothingBetween(first, second, elements)) {
                    neighbours.add(new Neighbours(first, second, true, -sharedHeight));
                } else if (sharedHeight > 0 && second.box().x() >= first.box().right() && -sharedWidth < UiRules.SECTION_GAP
                        && isNothingBetween(first, second, elements)) {
                    neighbours.add(new Neighbours(first, second, false, -sharedWidth));
                }
            }
        }
        if (neighbours.size() >= 2) {
            int usual = UiRules.mostCommon(neighbours.stream().map(Neighbours::gap).toList(), Comparator.reverseOrder());
            for (Neighbours pair : neighbours) {
                if (Math.abs(pair.gap() - usual) > pair.tolerance() && (pair.gap() < usual || pair.isOneStack(layout))) {
                    findings.add(new Finding(Rule.PLACES, "gap " + pair.first().name() + " and " + pair.second().name(),
                            "%s and %s are %d apart, the other elements %d".formatted(pair.first().name(), pair.second().name(), pair.gap(), usual),
                            List.of(pair.first().box(), pair.second().box())));
                }
            }
        }
        for (Neighbours pair : neighbours) {
            if (!pair.isOneStack(layout)) {
                continue;
            }
            Box one = pair.first().box();
            Box other = pair.second().box();
            boolean isRight = one.x() >= layout.width() / 2;
            boolean isLeft = one.right() <= layout.width() / 2;
            int off = pair.above() ? isRight ? other.right() - one.right() : isLeft ? other.x() - one.x() : 0 : other.y() - one.y();
            if (Math.abs(off) > pair.tolerance() && Math.abs(off) < UiRules.SECTION_GAP) {
                findings.add(new Finding(Rule.PLACES, "edge " + pair.first().name() + " and " + pair.second().name(),
                        "%s and %s are %s each other, and their %s edges are %d apart".formatted(pair.first().name(), pair.second().name(),
                                pair.above() ? "above" : "beside", pair.above() ? isRight ? "right" : "left" : "top", Math.abs(off)), List.of(one, other)));
            }
        }
        margins(elements, pieces, layout, findings);
    }

    private static boolean isNothingBetween(Element first, Element second, List<Element> elements) {
        boolean isAbove = first.box().sharedWidth(second.box()) > 0;
        return elements.stream().filter(other -> other != first && other != second).map(Element::box).noneMatch(other -> isAbove
                ? other.y() >= first.box().bottom() && other.bottom() <= second.box().y()
                        && other.sharedWidth(first.box()) > 0 && other.sharedWidth(second.box()) > 0
                : other.x() >= first.box().right() && other.right() <= second.box().x()
                        && other.sharedHeight(first.box()) > 0 && other.sharedHeight(second.box()) > 0);
    }

    private static void margins(List<Element> elements, List<Box> pieces, UiLayout layout, List<Finding> findings) {
        Map<String, Integer> margins = new LinkedHashMap<>();
        Map<String, Element> owners = new LinkedHashMap<>();
        for (Element element : elements) {
            Box box = element.box();
            Map<String, Integer> sides = new LinkedHashMap<>();
            sides.put("left", box.x());
            sides.put("top", box.y());
            sides.put("right", layout.width() - box.right());
            sides.put("bottom", layout.height() - box.bottom());
            // An element beside the hotbar or the hearts lines up with them.
            boolean isLevel = pieces.stream().anyMatch(piece -> piece.bottom() == box.bottom());
            sides.forEach((side, distance) -> {
                if (distance >= 0 && distance < UiRules.SECTION_GAP && !(side.equals("bottom") && isLevel)) {
                    margins.put(element.name() + " at the " + side, distance);
                    owners.put(element.name() + " at the " + side, element);
                }
            });
        }
        int usual = margins.isEmpty() ? 0 : UiRules.mostCommon(new ArrayList<>(margins.values()), Comparator.reverseOrder());
        margins.forEach((place, distance) -> {
            if (Math.abs(distance - usual) > owners.get(place).tolerance()) {
                findings.add(new Finding(Rule.PLACES, "margin " + place, "%s is %d away from the edge of the screen, the other elements %d"
                        .formatted(place, distance, usual), List.of(owners.get(place).box())));
            }
        });
        for (Element element : elements) {
            // The one that it covers comes before the ones that it only stands close to.
            Box piece = pieces.stream().min(Comparator.comparingInt(other -> distance(element.box(), other))).orElse(null);
            int apart = piece == null ? Integer.MAX_VALUE : distance(element.box(), piece);
            if (apart < 0) {
                findings.add(new Finding(Rule.PLACES, "covers " + element.name(), "%s covers the game's own HUD by %d by %d".formatted(
                        element.name(), element.box().sharedWidth(piece), element.box().sharedHeight(piece)), List.of(element.box(), piece)));
            } else if (apart < usual - element.tolerance()) {
                findings.add(new Finding(Rule.PLACES, "close " + element.name(), "%s is %d away from the game's own HUD, and %d from the edge of the screen"
                        .formatted(element.name(), apart, usual), List.of(element.box(), piece)));
            }
        }
        if (!margins.isEmpty()) {
            ties(elements, pieces, layout, usual, findings);
        }
    }

    /** Elements that stand together belong to what is nearest beside them, and to what is nearest above or below, and keep the usual space there. */
    private static void ties(List<Element> elements, List<Box> pieces, UiLayout layout, int usual, List<Finding> findings) {
        for (List<Element> stack : stacks(elements)) {
            Box box = stack.stream().map(Element::box).reduce(Box::and).orElseThrow();
            // Beside the hotbar, the game keeps room for the off-hand slot and the attack indicator.
            if (pieces.stream().anyMatch(piece -> piece.bottom() == box.bottom() && -box.sharedWidth(piece) < TIED)) {
                continue;
            }
            int tolerance = stack.stream().mapToInt(Element::tolerance).max().orElseThrow();
            String names = String.join(", ", stack.stream().map(Element::name).sorted().toList());
            for (boolean upright : new boolean[] {false, true}) {
                ToIntFunction<Box> apart = piece -> upright ? -box.sharedHeight(piece) : -box.sharedWidth(piece);
                int toEdge = upright ? Math.min(box.y(), layout.height() - box.bottom()) : Math.min(box.x(), layout.width() - box.right());
                Box piece = pieces.stream().filter(other -> (upright ? box.sharedWidth(other) : box.sharedHeight(other)) > 0)
                        .min(Comparator.comparingInt(apart)).orElse(null);
                boolean isNearPiece = piece != null && apart.applyAsInt(piece) < toEdge;
                int nearest = isNearPiece ? apart.applyAsInt(piece) : toEdge;
                if (nearest > usual + tolerance && nearest < TIED) {
                    findings.add(new Finding(Rule.PLACES, "far " + names + upright, "%s is %d away from %s, and the usual space is %d".formatted(
                            names, nearest, isNearPiece ? "the game's own HUD" : "the edge of the screen", usual), isNearPiece ? List.of(box, piece) : List.of(box)));
                }
            }
        }
    }

    /** How far two boxes are apart, or less than 1 when they touch or overlap. */
    private static int distance(Box one, Box other) {
        return Math.max(-one.sharedWidth(other), -one.sharedHeight(other));
    }

    /** What moved from {@code before} to {@code after} although its old place is free, or away from its neighbours. */
    static List<Finding> moves(UiLayout before, UiLayout after) {
        List<Finding> findings = new ArrayList<>();
        Map<String, Element> now = new LinkedHashMap<>();
        elements(after).forEach(element -> now.put(element.name(), element));
        List<Box> pieces = pieces(after);
        int margin = margin(before);
        for (List<Element> stack : stacks(elements(before))) {
            List<Element> moved = stack.stream().filter(old -> now.containsKey(old.name())
                    && (now.get(old.name()).box().x() != old.box().x() || now.get(old.name()).box().y() != old.box().y())).toList();
            // An element that comes, goes or changes its size moves the others of its stack.
            boolean sameSizes = stack.stream().allMatch(old -> now.containsKey(old.name())
                    && now.get(old.name()).box().width() == old.box().width() && now.get(old.name()).box().height() == old.box().height());
            if (!moved.isEmpty() && sameSizes && moved.stream().allMatch(old -> isFree(old.box(), stack, now.values(), pieces, margin))) {
                String names = String.join(", ", moved.stream().map(Element::name).toList());
                Box from = moved.getFirst().box();
                Box to = now.get(moved.getFirst().name()).box();
                findings.add(new Finding(Rule.PLACES, "moved " + names, "%s moved by %d,%d, and nothing is in the way at the old place"
                        .formatted(names, to.x() - from.x(), to.y() - from.y()), List.of(from, to)));
            }
        }
        neighbours(elements(before), now, pieces, before, findings);
        return findings;
    }

    /** Elements that touch, or nearly do, move together. */
    private static List<List<Element>> stacks(List<Element> elements) {
        List<List<Element>> stacks = new ArrayList<>();
        for (Element element : elements) {
            List<Element> joined = new ArrayList<>(List.of(element));
            stacks.removeIf(stack -> {
                boolean joins = stack.stream().anyMatch(other -> distance(other.box(), element.box()) < UiRules.SECTION_GAP);
                if (joins) {
                    joined.addAll(stack);
                }
                return joins;
            });
            stacks.add(joined);
        }
        return stacks;
    }

    private static boolean isFree(Box place, List<Element> stack, Collection<Element> now, List<Box> pieces, int margin) {
        return pieces.stream().allMatch(piece -> distance(place, piece) >= margin)
                && now.stream().filter(other -> stack.stream().noneMatch(member -> member.name().equals(other.name())))
                        .allMatch(other -> distance(place, other.box()) >= 0);
    }

    /** Elements above each other keep their shared outer edge, and elements beside each other stay level where they have room. */
    private static void neighbours(List<Element> old, Map<String, Element> now, List<Box> pieces, UiLayout layout, List<Finding> findings) {
        for (Element from : old) {
            Element moved = now.get(from.name());
            for (Element other : old) {
                Element stayed = now.get(other.name());
                if (from == other || moved == null || stayed == null || distance(from.box(), other.box()) < 0
                        || distance(from.box(), other.box()) >= UiRules.SECTION_GAP) {
                    continue;
                }
                boolean isRight = from.box().x() >= layout.width() / 2;
                boolean isAbove = from.box().sharedWidth(other.box()) > 0;
                int before = isAbove ? edge(from, isRight) - edge(other, isRight) : from.box().y() - other.box().y();
                int after = isAbove ? edge(moved, isRight) - edge(stayed, isRight) : moved.box().y() - stayed.box().y();
                boolean hasLeft = isAbove ? Math.abs(edge(moved, isRight) - edge(from, isRight)) > UiRules.SECTION_GAP
                        : after > 0 && !keepsLevel(from, old, now) && isFree(new Box(moved.box().x(), stayed.box().y() + before, moved.box().width(), moved.box().height()),
                                List.of(from), now.values(), pieces, spaceAround(stayed, pieces, margin(layout)));
                if (Math.abs(before) <= 2 * ROUNDING && Math.abs(after) > 2 * ROUNDING && hasLeft) {
                    findings.add(new Finding(Rule.PLACES, "left " + moved.name() + " and " + stayed.name(),
                            "%s is %d %s %s, and the two stood %s before".formatted(moved.name(), Math.abs(after),
                                    isAbove ? "beside the edge of" : "lower than", stayed.name(), isAbove ? "above each other" : "level"),
                            List.of(moved.box(), stayed.box())));
                }
            }
        }
    }

    /** Whether the element still stands level with one that it was level with, which it then follows. */
    private static boolean keepsLevel(Element from, List<Element> old, Map<String, Element> now) {
        Element moved = now.get(from.name());
        return old.stream().filter(other -> other != from && now.containsKey(other.name()) && from.box().sharedWidth(other.box()) <= 0
                        && distance(from.box(), other.box()) < UiRules.SECTION_GAP && Math.abs(from.box().y() - other.box().y()) <= 2 * ROUNDING)
                .anyMatch(other -> Math.abs(moved.box().y() - now.get(other.name()).box().y()) <= 2 * ROUNDING);
    }

    /** The space that an element keeps from the game's own HUD, up to {@code most}. */
    private static int spaceAround(Element element, List<Box> pieces, int most) {
        return Math.clamp(pieces.stream().mapToInt(piece -> distance(element.box(), piece)).min().orElse(most), 0, most);
    }

    private static int edge(Element element, boolean isRight) {
        return isRight ? element.box().right() : element.box().x();
    }

    /** The usual space between an element and the edge of the screen. */
    private static int margin(UiLayout layout) {
        List<Integer> margins = elements(layout).stream().map(Element::box)
                .flatMap(box -> Stream.of(box.x(), box.y(), layout.width() - box.right(), layout.height() - box.bottom()))
                .filter(distance -> distance >= 0 && distance < UiRules.SECTION_GAP).toList();
        return margins.isEmpty() ? 0 : UiRules.mostCommon(margins, Comparator.reverseOrder());
    }

    private static Finding finding(Rule rule, Element element, String kind, String message, Line... lines) {
        return new Finding(rule, element.name() + " " + kind, message + ", in " + element.name(), List.of(lines).stream().map(Line::box).toList());
    }
}
