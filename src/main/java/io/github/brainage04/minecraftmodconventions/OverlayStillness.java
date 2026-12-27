package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** R15: an overlay's box and its labels may not move while only its numbers change. */
final class OverlayStillness {
    private static final Map<String, Frame> LAST = new HashMap<>();

    private OverlayStillness() {
    }

    /** What one frame of an overlay shows. The anchor names whatever may move the overlay as a whole. */
    static final class Frame {
        private final String overlay;
        private final StringBuilder shown;
        private final int[] box;
        private final List<String> labels = new ArrayList<>();
        private final List<Integer> places = new ArrayList<>();

        Frame(String overlay, Object anchor, int x, int y, int width, int height) {
            this.overlay = overlay;
            this.shown = new StringBuilder(String.valueOf(anchor));
            this.box = new int[] {x, y, width, height};
        }

        /** A label without numbers of its own, such as a key's legend. */
        void label(String text, int x, int y) {
            shown.append('\n').append(text);
            labels.add(text);
            places.add(x);
            places.add(y);
        }

        void line(List<FixedNumbers.Part> parts, int x, int y) {
            line('\n', parts, x, y);
        }

        /** A space joins the lines as it joined them before they were wrapped, so a number that wraps is a movement. */
        void wrappedLine(final List<FixedNumbers.Part> parts, final int x, final int y) {
            line(' ', parts, x, y);
        }

        private void line(final char separator, final List<FixedNumbers.Part> parts, final int x, final int y) {
            shown.append(separator);
            for (FixedNumbers.Part part : parts) {
                shown.append(part.number() ? "#" : part.text());
                if (!part.number()) {
                    labels.add(part.text().strip());
                    places.add(x + part.x());
                    places.add(y);
                }
            }
        }
    }

    static void drawn(Frame frame) {
        Frame before = LAST.put(frame.overlay, frame);
        if (before != null) {
            RecordingFaults.note(RecordingFaults.Rule.R15, movement(before, frame));
        }
    }

    /** What moved between two frames that differ in nothing but numbers, or null. */
    static String movement(Frame before, Frame after) {
        if (before.shown.compareTo(after.shown) != 0) {
            return null;
        }
        if (!Arrays.equals(before.box, after.box)) {
            return String.format(Locale.ROOT, "the box of the %s went from %s to %s (x, y, width, height) while only its"
                    + " numbers changed", after.overlay, Arrays.toString(before.box), Arrays.toString(after.box));
        }
        if (!before.labels.equals(after.labels)) {
            return null;
        }
        for (int label = 0; label < after.labels.size(); label++) {
            int by = after.places.get(2 * label) - before.places.get(2 * label);
            if (by != 0 || !after.places.get(2 * label + 1).equals(before.places.get(2 * label + 1))) {
                return String.format(Locale.ROOT, "\"%s\" in the %s moved %d pixels while only the numbers changed",
                        after.labels.get(label), after.overlay, by);
            }
        }
        return null;
    }

    static void reset() {
        LAST.clear();
    }
}
