package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Splits a line at its numbers, so that each number keeps its own column and no label moves when a digit changes. */
final class FixedNumbers {
    // ">9999" is a reading too wide for its column.
    private static final Pattern NUMBER = Pattern.compile(">?\\d+(?:\\.\\d+)?");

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

    /** The line with every number masked. Two lines with equal labels differ only in their numbers. */
    static String labels(String text) {
        return NUMBER.matcher(text).replaceAll("#");
    }
}
