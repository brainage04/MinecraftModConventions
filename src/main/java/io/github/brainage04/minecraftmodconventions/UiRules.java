package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.UiLayout.Box;
import io.github.brainage04.minecraftmodconventions.UiLayout.Group;
import io.github.brainage04.minecraftmodconventions.UiLayout.Kind;
import io.github.brainage04.minecraftmodconventions.UiLayout.Shape;
import io.github.brainage04.minecraftmodconventions.UiLayout.Text;
import io.github.brainage04.minecraftmodconventions.UiLayout.Widget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.CommonComponents;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** The layout rules, on bounds alone. Every number in a message is in GUI units. */
final class UiRules {
    /** A gap from this size on separates two blocks, so it need not match the gaps inside a block. */
    static final int SECTION_GAP = 12;
    /** A text's size ends with the space before the next letter or line, which only the shadow reaches into. */
    private static final int SHADOW = 1;
    /** From an outline's copy on one side of a label to the copy on its other side. */
    private static final int OUTLINE = 2;
    /** The most space between two lines of one text. */
    private static final int LINE_GAP = 3;
    private static final Set<Integer> VANILLA_WIDTHS = Set.of(Button.SMALL_WIDTH, Button.DEFAULT_WIDTH, Button.BIG_WIDTH);

    private UiRules() {
    }

    enum Rule {
        ROW_EDGES("rows with different edges"),
        GAPS("uneven gaps"),
        RIGHT_BUTTONS("right-hand buttons of different widths"),
        BUTTON_PADDING("cramped button labels"),
        TEXT("text cut off, overlapping or off the screen"),
        NUMBERS("moves when only its numbers change"),
        MOTION("moves with no setting to turn it off"),
        LINES("lines that do not line up"),
        BOX("text off its box"),
        PLACES("uneven places on the screen"),
        CONTRAST("hard to read");

        final String title;

        Rule(String title) {
            this.title = title;
        }
    }

    /** {@code subject} names what is wrong without any measurement, so that one fault at five GUI scales stays one fault. */
    record Finding(Rule rule, String subject, String message, List<Box> boxes) {
    }

    private record Row(List<Widget> widgets, List<Text> labels) {
        Box box() {
            return widgets.stream().map(Widget::box).reduce(Box::and).orElseThrow();
        }

        int left() {
            return Math.min(box().x(), labels.stream().mapToInt(label -> label.whole().x()).min().orElse(Integer.MAX_VALUE));
        }

        /** A text ends where its words end, so only a widget can miss the right edge. */
        boolean endsInText() {
            return labels.stream().anyMatch(label -> label.whole().right() > box().right());
        }

        boolean hasLabelBetween(Widget left, Widget right) {
            return labels.stream().anyMatch(label -> label.whole().x() >= left.box().x() && label.whole().x() < right.box().x());
        }

        String name() {
            return "\"" + widgets.stream().map(Widget::label).collect(Collectors.joining(" | ")) + "\"";
        }
    }

    /** Lines without a widget that stand in the middle of a screen, such as a tooltip there, are centred. */
    static List<Finding> blocks(UiLayout layout) {
        List<Finding> findings = new ArrayList<>();
        List<Text> free = layout.texts().stream().filter(text -> text.fromMod() && text.owner() == null && !text.scrolls())
                .sorted(Comparator.comparingInt((Text text) -> text.whole().y())).toList();
        List<Text> block = new ArrayList<>();
        for (Text text : free) {
            if (!block.isEmpty() && (text.whole().x() != block.getLast().whole().x()
                    || text.whole().y() - block.getLast().whole().bottom() > LINE_GAP)) {
                block(block, layout, findings);
                block.clear();
            }
            block.add(text);
        }
        block(block, layout, findings);
        return findings;
    }

    private static void block(List<Text> lines, UiLayout layout, List<Finding> findings) {
        if (lines.size() < 2) {
            return;
        }
        Box box = lines.stream().map(Text::whole).reduce(Box::and).orElseThrow();
        boolean ragged = lines.stream().anyMatch(line -> box.right() - line.whole().right() > OUTLINE);
        boolean inTheMiddle = Math.abs(box.x() + box.right() - layout.width()) < SECTION_GAP;
        if (ragged && inTheMiddle) {
            findings.add(new Finding(Rule.LINES, quoted(lines.getFirst()) + " block",
                    "the %d lines from %s are in the middle of the screen, and they are aligned left".formatted(lines.size(), quoted(lines.getFirst())),
                    List.of(box)));
        }
    }

    static List<Finding> judge(UiLayout layout) {
        List<Finding> findings = new ArrayList<>();
        for (Group group : layout.groups()) {
            if (!group.vanilla()) {
                List<Row> rows = rows(group, layout);
                edges(rows, layout.width(), findings);
                gaps(rows, layout, findings);
                rightButtons(rows, findings);
            }
        }
        texts(layout, findings);
        return findings;
    }

    private static List<Row> rows(Group group, UiLayout layout) {
        List<Row> rows = new ArrayList<>();
        group.widgets().stream()
                .filter(widget -> widget.fromMod() && widget.kind() != Kind.TEXT)
                .sorted(Comparator.comparingInt((Widget widget) -> widget.box().y()).thenComparingInt(widget -> widget.box().x()))
                .forEach(widget -> {
                    Row last = rows.isEmpty() ? null : rows.getLast();
                    if (last == null || widget.box().middleY() >= last.box().bottom()) {
                        last = new Row(new ArrayList<>(), new ArrayList<>());
                        rows.add(last);
                    }
                    last.widgets().add(widget);
                });
        for (Row row : rows) {
            row.widgets().sort(Comparator.comparingInt(widget -> widget.box().x()));
            for (Text text : layout.texts()) {
                int middle = text.whole().middleY();
                if (text.fromMod() && text.isFree() && middle >= row.box().y() && middle < row.box().bottom()
                        && group.box().holdsMiddleOf(text.shown())) {
                    row.labels().add(text);
                }
            }
        }
        return rows;
    }

    private static void edges(List<Row> allRows, int screenWidth, List<Finding> findings) {
        List<Row> rows = allRows.stream().filter(row -> !isVanillaCentred(row, screenWidth)).toList();
        if (rows.size() < 2) {
            return;
        }
        int left = mostCommon(rows.stream().map(Row::left).toList(), Comparator.reverseOrder());
        List<Integer> ends = rows.stream().filter(row -> !row.endsInText()).map(row -> row.box().right()).toList();
        int right = ends.isEmpty() ? 0 : mostCommon(ends, Comparator.naturalOrder());
        for (Row row : rows) {
            int off = row.left() - left;
            int offRight = row.endsInText() ? 0 : row.box().right() - right;
            if (off != 0 || offRight != 0) {
                findings.add(new Finding(Rule.ROW_EDGES, row.name(), "row %s spans x %d to %d, the other rows %d to %d (off by %d and %d)"
                        .formatted(row.name(), row.left(), row.box().right(), left, right, off, offRight), List.of(row.box())));
            }
        }
    }

    /** The game centres buttons of its standard widths, and rows of square icon buttons, under a column of any width. */
    private static boolean isVanillaCentred(Row row, int screenWidth) {
        Box box = row.box();
        return Math.abs(box.x() + box.right() - screenWidth) <= 1 && row.labels().isEmpty()
                && row.widgets().stream().allMatch(widget -> widget.kind() == Kind.BUTTON
                        && (VANILLA_WIDTHS.contains(widget.box().width()) || widget.box().width() == widget.box().height()));
    }

    private record Gap(int size, String between, Box box) {
    }

    private static void gaps(List<Row> rows, UiLayout layout, List<Finding> findings) {
        List<Gap> down = new ArrayList<>();
        List<Gap> across = new ArrayList<>();
        for (int index = 0; index < rows.size(); index++) {
            Row row = rows.get(index);
            boolean centred = isVanillaCentred(row, layout.width());
            List<Gap> rowGaps = centred ? new ArrayList<>() : across;
            for (int next = 1; next < row.widgets().size(); next++) {
                Widget left = row.widgets().get(next - 1);
                Widget right = row.widgets().get(next);
                if (!row.hasLabelBetween(left, right)) {
                    rowGaps.add(new Gap(right.box().x() - left.box().right(),
                            "\"%s\" and \"%s\"".formatted(left.label(), right.label()), left.box().and(right.box())));
                }
            }
            if (centred) {
                uneven("side by side", rowGaps, findings);
            }
            // The game pins the last buttons to the bottom of the screen, however far the rows above reach.
            boolean pinned = index == rows.size() - 1 && centred;
            if (index > 0 && !pinned) {
                Row above = rows.get(index - 1);
                int top = above.box().bottom();
                int bottom = row.box().y();
                boolean textBetween = layout.texts().stream()
                        .anyMatch(text -> text.isFree() && text.whole().middleY() >= top && text.whole().middleY() < bottom);
                if (!textBetween) {
                    down.add(new Gap(bottom - top, above.name() + " and " + row.name(), above.box().and(row.box())));
                }
            }
        }
        uneven("side by side", across, findings);
        uneven("above each other", down, findings);
    }

    private static void uneven(String direction, List<Gap> all, List<Finding> findings) {
        List<Gap> gaps = all.stream().filter(gap -> gap.size() < SECTION_GAP).toList();
        if (gaps.size() < 2) {
            return;
        }
        int usual = mostCommon(gaps.stream().map(Gap::size).toList(), Comparator.reverseOrder());
        for (Gap gap : gaps) {
            if (gap.size() != usual) {
                findings.add(new Finding(Rule.GAPS, gap.between(), "the gap between %s is %d, the other gaps %s are %d"
                        .formatted(gap.between(), gap.size(), direction, usual), List.of(gap.box())));
            }
        }
    }

    private static void rightButtons(List<Row> rows, List<Finding> findings) {
        Map<Integer, List<Widget>> byWidth = new TreeMap<>();
        for (Row row : rows) {
            Widget last = row.widgets().getLast();
            Widget before = row.widgets().size() > 1 ? row.widgets().get(row.widgets().size() - 2) : null;
            boolean afterStepper = before != null && last.box().width() != last.box().height()
                    && before.box().width() == before.box().height()
                    && row.widgets().stream().anyMatch(widget -> widget.kind() == Kind.INPUT);
            boolean besideInput = before != null && (before.kind() != Kind.BUTTON || afterStepper);
            boolean standsApart = besideInput || before == null
                    ? besideInput || row.labels().stream().anyMatch(label -> label.whole().x() < last.box().x())
                    : row.hasLabelBetween(before, last) || last.box().x() - before.box().right() >= SECTION_GAP;
            if (last.kind() == Kind.BUTTON && standsApart && !row.endsInText()) {
                byWidth.computeIfAbsent(last.box().width(), _ -> new ArrayList<>()).add(last);
            }
        }
        if (byWidth.size() > 1) {
            String widths = byWidth.entrySet().stream()
                    .map(entry -> "%d (%s)".formatted(entry.getKey(), names(entry.getValue())))
                    .collect(Collectors.joining(", "));
            List<Widget> buttons = byWidth.values().stream().flatMap(List::stream).toList();
            findings.add(new Finding(Rule.RIGHT_BUTTONS, names(buttons), "the right-hand buttons have the widths " + widths,
                    buttons.stream().map(Widget::box).toList()));
        }
    }

    private static String names(List<Widget> widgets) {
        return widgets.stream().map(widget -> "\"" + widget.label() + "\"").distinct().collect(Collectors.joining(", "));
    }

    private static void texts(UiLayout layout, List<Finding> findings) {
        Box screen = new Box(0, 0, layout.width(), layout.height());
        Map<Widget, List<Text>> labels = new LinkedHashMap<>();
        for (Text text : layout.texts()) {
            if (text.fromMod() && !text.isTyped()) {
                String fault = fault(text, screen);
                if (fault != null) {
                    String name = quoted(text);
                    String subject = text.hud().isEmpty() ? name : text.hud() + " line " + lineOf(text, layout);
                    findings.add(new Finding(Rule.TEXT, subject + " " + fault.replaceAll("\\d+", "#"), name + " " + fault, List.of(text.shown())));
                } else if (text.owner() != null && (text.owner().kind() == Kind.BUTTON || text.owner().kind() == Kind.CUSTOM)) {
                    labels.computeIfAbsent(text.owner(), _ -> new ArrayList<>()).add(text);
                }
            }
        }
        labels.forEach((widget, lines) -> buttonPadding(widget, lines, findings));
        overlaps(layout, findings);
    }

    private static void buttonPadding(Widget widget, List<Text> lines, List<Finding> findings) {
        Box button = widget.box();
        Box label = lines.stream().map(Text::whole).reduce(Box::and).orElseThrow();
        int above = label.y() - button.y();
        int below = button.bottom() - label.bottom();
        if (widget.kind() == Kind.CUSTOM && Math.abs(above - below) > 1) {
            return;
        }
        int vertical = Math.min(above, below);
        int side = Math.min(label.x() - button.x(), button.right() - label.right());
        if (side < vertical) {
            String name = quoted(lines.getFirst());
            findings.add(new Finding(Rule.BUTTON_PADDING, name,
                    "%s has %d at the side and needs at least %d".formatted(name, side, vertical),
                    List.of(button, label)));
        }
    }

    private static String fault(Text text, Box screen) {
        Box whole = text.whole();
        Box shown = text.shown();
        Widget owner = text.owner();
        if (text.isCutAcross()) {
            return "is cut off: it needs %d and has %d".formatted(whole.width(), shown.width());
        }
        if (!text.scrolls() && shown.height() < whole.height()) {
            return "is cut off: it is %d high and %d shows".formatted(whole.height(), shown.height());
        }
        if (!text.scrolls() && !screen.holds(whole)) {
            return "leaves the screen: it spans %d,%d to %d,%d on a screen of %d by %d".formatted(
                    whole.x(), whole.y(), whole.right(), whole.bottom(), screen.width(), screen.height());
        }
        String ellipsis = CommonComponents.ELLIPSIS.getString();
        if (owner != null && text.text().endsWith(ellipsis) && !owner.label().endsWith(ellipsis)
                && owner.label().startsWith(text.text().substring(0, text.text().length() - ellipsis.length()).strip())) {
            return "is cut off: the whole text is \"" + owner.label() + "\"";
        }
        if (owner != null && !text.isFree()) {
            int over = Math.max(owner.box().x() - whole.x(), whole.right() - SHADOW - owner.box().right());
            if (over > 0) {
                return "is %d wider than its widget, which is %d wide".formatted(over, owner.box().width());
            }
        }
        return null;
    }

    /** Its place among the texts of its HUD element, because the text itself may hold a number that changes. */
    private static long lineOf(Text text, UiLayout layout) {
        return layout.texts().stream().filter(other -> other.hud().equals(text.hud())).takeWhile(other -> other != text).count() + 1;
    }

    private static void overlaps(UiLayout layout, List<Finding> findings) {
        List<Text> texts = layout.texts();
        Set<Set<String>> hudPairs = new HashSet<>();
        for (int index = 0; index < texts.size(); index++) {
            Text text = texts.get(index);
            for (Text other : texts.subList(index + 1, texts.size())) {
                if ((text.fromMod() || other.fromMod()) && !isSameLabel(text, other) && overlap(text.shown(), other.shown(), SHADOW)
                        && (text.hud().equals(other.hud()) || hudPairs.add(Set.of(text.hud(), other.hud())))) {
                    String fault = quoted(text) + " overlaps " + quoted(other);
                    findings.add(overlap(text.hud().equals(other.hud()) && text.hud().isEmpty() ? fault : hudPair(text.hud(), other.hud()),
                            fault, text.shown(), other.shown()));
                }
            }
            for (Shape shape : layout.shapes()) {
                if (!isBackdrop(shape, layout) && !shape.hud().equals(text.hud()) && overlap(text.shown(), shape.box(), SHADOW)
                        && hudPairs.add(Set.of(text.hud(), shape.hud()))) {
                    findings.add(overlap(hudPair(text.hud(), shape.hud()), quoted(text) + " overlaps " + shape.hud(),
                            text.shown(), shape.box()));
                }
            }
            layout.groups().stream().flatMap(group -> group.widgets().stream())
                    .filter(widget -> widget != text.owner() && widget.kind() != Kind.TEXT
                            && (text.fromMod() || widget.fromMod()) && overlap(text.shown(), widget.box(), SHADOW))
                    .forEach(widget -> {
                        String fault = quoted(text) + " overlaps the widget \"" + widget.label() + "\"";
                        findings.add(overlap(fault, fault, text.shown(), widget.box()));
                    });
        }
    }

    /** A screen that switches the blur off leaves the HUD readable behind its own text, unless a panel or an opaque background covers it. */
    static List<Finding> overHud(UiLayout screen, UiLayout hud) {
        List<Finding> findings = new ArrayList<>();
        Set<String> found = new HashSet<>();
        for (Text text : screen.texts()) {
            boolean onPanel = screen.shapes().stream().anyMatch(shape -> (shape.opaque() || !isBackdrop(shape, screen)) && shape.box().holds(text.shown()));
            for (Text behind : hud.texts()) {
                if (!onPanel && overlap(text.shown(), behind.shown(), SHADOW) && found.add(behind.hud())) {
                    findings.add(overlap("over " + behind.hud(), quoted(text) + " overlaps " + quoted(behind) + ", which still shows behind the screen",
                            text.shown(), behind.shown()));
                }
            }
        }
        return findings;
    }

    private static boolean isBackdrop(Shape shape, UiLayout layout) {
        return shape.box().width() >= layout.width() && shape.box().height() >= layout.height();
    }

    private static String hudPair(String one, String other) {
        return one.compareTo(other) < 0 ? one + " and " + other : other + " and " + one;
    }

    /** One label's outline is the same words again beside it, and an input draws its caret as a text of its own. */
    static boolean isSameLabel(Text text, Text other) {
        if (!text.hud().equals(other.hud()) || text.owner() != other.owner()) {
            return false;
        }
        return text.isTyped() || text.text().equals(other.text())
                && Math.abs(text.whole().x() - other.whole().x()) <= OUTLINE && Math.abs(text.whole().y() - other.whole().y()) <= OUTLINE;
    }

    private static boolean overlap(Box one, Box other, int allowed) {
        return one.sharedWidth(other) > allowed && one.sharedHeight(other) > allowed;
    }

    private static Finding overlap(String subject, String fault, Box one, Box other) {
        return new Finding(Rule.TEXT, subject, "%s by %d by %d".formatted(fault, one.sharedWidth(other), one.sharedHeight(other)),
                List.of(one, other));
    }

    private static String quoted(Text text) {
        return "\"" + text.text().strip() + "\"" + (text.hud().isEmpty() ? "" : " in " + text.hud());
    }

    /** The first thing that is somewhere else or has another colour in {@code after}, or null. */
    static Finding movement(UiLayout before, UiLayout after) {
        List<Widget> widgets = widgets(before);
        List<Widget> widgetsAfter = widgets(after);
        if (widgets.size() == widgetsAfter.size()) {
            for (int index = 0; index < widgets.size(); index++) {
                Widget from = widgets.get(index);
                Widget to = widgetsAfter.get(index);
                if (from.label().equals(to.label()) && !from.box().equals(to.box())) {
                    return moved("\"" + to.label() + "\"", from.box(), to.box());
                }
            }
        }
        if (before.texts().size() == after.texts().size()) {
            for (int index = 0; index < before.texts().size(); index++) {
                Text from = before.texts().get(index);
                Text to = after.texts().get(index);
                // The game scrolls a label that does not fit, which is a finding of the text rule.
                if (to.fromMod() && !to.isTyped() && !to.isCutAcross() && from.text().equals(to.text())) {
                    if (!from.whole().equals(to.whole())) {
                        return moved(quoted(to), from.whole(), to.whole());
                    }
                    if (from.colour() != to.colour()) {
                        return faded(quoted(to), from.colour(), to.colour(), to.whole());
                    }
                }
            }
        }
        if (before.shapes().size() == after.shapes().size()) {
            for (int index = 0; index < before.shapes().size(); index++) {
                Shape from = before.shapes().get(index);
                Shape to = after.shapes().get(index);
                if (!from.isSameSprite(to)) {
                    continue;
                }
                if (!from.box().equals(to.box())) {
                    return moved("a drawn shape", from.box(), to.box());
                }
                if (from.colour() != to.colour()) {
                    return faded("a drawn shape", from.colour(), to.colour(), to.box());
                }
            }
        }
        return null;
    }

    /** The places that show another sprite in {@code after}, each once. */
    static Set<Box> changedSprites(UiLayout before, UiLayout after) {
        Set<Box> changed = new HashSet<>();
        if (before.shapes().size() == after.shapes().size()) {
            for (int index = 0; index < before.shapes().size(); index++) {
                Shape from = before.shapes().get(index);
                Shape to = after.shapes().get(index);
                if (from.box().equals(to.box()) && !from.isSameSprite(to)) {
                    changed.add(to.box());
                }
            }
        }
        return changed;
    }

    static Finding animatedSprite(Box box) {
        return new Finding(Rule.MOTION, "a sprite", "the sprite at " + place(box) + " keeps changing", List.of(box));
    }

    private static List<Widget> widgets(UiLayout layout) {
        return layout.groups().stream().flatMap(group -> group.widgets().stream()).filter(Widget::fromMod).toList();
    }

    private static Finding moved(String what, Box from, Box to) {
        return new Finding(Rule.MOTION, what, "%s goes from %s to %s".formatted(what, place(from), place(to)), List.of(from, to));
    }

    private static Finding faded(String what, int from, int to, Box box) {
        return new Finding(Rule.MOTION, what, "%s changes colour from %08X to %08X".formatted(what, from, to), List.of(box));
    }

    private static String place(Box box) {
        return "%d,%d (%d by %d)".formatted(box.x(), box.y(), box.width(), box.height());
    }

    static <T extends Comparable<T>> T mostCommon(List<T> values, Comparator<T> tieBreak) {
        Map<T, Long> counts = values.stream().collect(Collectors.groupingBy(value -> value, LinkedHashMap::new, Collectors.counting()));
        return counts.entrySet().stream()
                .max(Map.Entry.<T, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey(tieBreak)))
                .orElseThrow().getKey();
    }
}
