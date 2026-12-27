package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Splits a line at its numbers, so that each number keeps its own column and no label moves when a digit changes. */
final class FixedNumbers {
    // ">9999" is a reading too wide for its column.
    // A minus after a letter, a digit or a bracket is a dash.
    private static final Pattern NUMBER = Pattern.compile("(?:(?<![\\w)])-)?>?\\d+(?:\\.\\d+)?");

    private FixedNumbers() {
    }

    record Part(String text, int x, boolean number) {
    }

    /** The line's parts where the font alone puts them. */
    static List<Part> parts(String text, ToIntFunction<String> width) {
        List<Part> parts = new ArrayList<>();
        Matcher numbers = NUMBER.matcher(text);
        int end = 0;
        while (numbers.find()) {
            add(parts, text, end, numbers.start(), false, width);
            add(parts, text, numbers.start(), numbers.end(), true, width);
            end = numbers.end();
        }
        add(parts, text, end, text.length(), false, width);
        return parts;
    }

    private static void add(List<Part> parts, String text, int from, int to, boolean number, ToIntFunction<String> width) {
        if (from < to) {
            parts.add(new Part(text.substring(from, to), width.applyAsInt(text.substring(0, from)), number));
        }
    }

    /** The line's parts with every number right-aligned in the column that the same number has in {@code widest}. */
    static List<Part> placed(String text, String widest, ToIntFunction<String> width) {
        List<Part> columns = parts(widest, width);
        List<Part> parts = parts(text, width);
        if (!labels(text).equals(labels(widest))) {
            throw new IllegalArgumentException("\"" + widest + "\" has other labels than \"" + text + "\"");
        }
        List<Part> placed = new ArrayList<>(parts.size());
        for (int index = 0; index < parts.size(); index++) {
            Part part = parts.get(index);
            Part column = columns.get(index);
            int spare = part.number() ? width.applyAsInt(column.text()) - width.applyAsInt(part.text()) : 0;
            placed.add(new Part(part.text(), column.x() + spare, part.number()));
        }
        return placed;
    }

    /** A panel's line of this width with its name at the left edge and its value at the right edge. */
    static List<Part> placed(RecordingPerformanceStats.OverlayLine line, int lineWidth, ToIntFunction<String> width) {
        int left = lineWidth - width.applyAsInt(line.widest());
        List<Part> parts = new ArrayList<>();
        parts.add(new Part(line.name(), 0, false));
        for (Part part : placed(line.value(), line.widest(), width)) {
            parts.add(new Part(part.text(), left + part.x(), part.number()));
        }
        return parts;
    }

    /** Each line with the widest numbers it has shown, or the lines themselves once their words change. */
    static List<String> widest(List<String> before, List<String> lines, ToIntFunction<String> width) {
        if (!before.stream().map(FixedNumbers::labels).toList().equals(lines.stream().map(FixedNumbers::labels).toList())) {
            return lines;
        }
        List<String> widest = new ArrayList<>(lines.size());
        for (int line = 0; line < lines.size(); line++) {
            List<Part> old = parts(before.get(line), width);
            StringBuilder text = new StringBuilder();
            int index = 0;
            for (Part part : parts(lines.get(line), width)) {
                String shown = old.get(index++).text();
                text.append(width.applyAsInt(shown) > width.applyAsInt(part.text()) ? shown : part.text());
            }
            widest.add(text.toString());
        }
        return widest;
    }

    /** The wrapped lines of a text, with the numbers of {@code text} in the place of their own. */
    static List<String> withNumbersOf(final String text, final List<String> wrapped) {
        final Matcher numbers = NUMBER.matcher(text);
        return wrapped.stream().map(line -> NUMBER.matcher(line).replaceAll(_ -> {
            numbers.find();
            return numbers.group();
        })).toList();
    }

    /** The line with every number masked. Two lines with equal labels differ only in their numbers. */
    static String labels(String text) {
        return NUMBER.matcher(text).replaceAll("#");
    }
}
