package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Thomas's keyboard, and the mouse above it, in video pixels. */
final class FilmKeyboard {
    static final String CPS = "cps";
    static final String WHEEL_UP = "wheel.up";
    static final String WHEEL_DOWN = "wheel.down";
    /** From one key's left edge to the next one's. */
    private static final int UNIT = 29;
    private static final double UNITS = 22.5;
    private static final int KEY_GAP = 2;
    static final int PADDING = ShowcaseStandard.SHOWCASE_GUI_SCALE;
    static final int WIDTH = (int) Math.ceil(UNITS * UNIT) - KEY_GAP + 2 * PADDING;
    /** In GUI pixels, above the hotbar and its attack indicator (Hud.java:612 in 26.3). */
    static final int ABOVE_BOTTOM = 24;
    /** Between the keyboard and the mouse. */
    static final int PANEL_GAP = 6;

    // A key is label:name[:units[:rows]] and "|:units" leaves a gap. An empty name is the label in lower case, and a label
    // that starts with @ is a symbol of KeyArt. The game gets nothing from Fn, A1 to A3 and Mode.
    private static final String[] ROWS = {
        "Esc:escape:1.75 |:.25 F1: F2: F3: F4: |:.5 F5: F6: F7: F8: |:.5 F9: 10:f10 11:f11 12:f12 |:.25"
                + " @print:print.screen @pause:pause @scroll:scroll.lock |:.25 A1: A2: A3: @mode:mode",
        "`:grave.accent 1: 2: 3: 4: 5: 6: 7: 8: 9: 0: -:minus =:equal @back:backspace:2 |:.25"
                + " @insert:insert @home:home @pageup:page.up |:.25"
                + " @num:num.lock /:keypad.divide *:keypad.multiply -:keypad.subtract",
        "@tab:tab:1.5 Q: W: E: R: T: Y: U: I: O: P: [:left.bracket ]:right.bracket \\:backslash:1.5 |:.25"
                + " @delete:delete @end:end @pagedown:page.down |:.25 7:keypad.7 8:keypad.8 9:keypad.9 +:keypad.add:1:2",
        "@caps:caps.lock:1.75 A: S: D: F: G: H: J: K: L: ;:semicolon ':apostrophe @enter:enter:2.25 |:3.5"
                + " 4:keypad.4 5:keypad.5 6:keypad.6",
        "@shift:left.shift:2.25 Z: X: C: V: B: N: M: ,:comma .:period /:slash @shift:right.shift:2.75 |:1.25"
                + " @up:up |:1.25 1:keypad.1 2:keypad.2 3:keypad.3 @enter:keypad.enter:1:2",
        "Ctrl:left.control:1.75 @win:left.win Alt:left.alt:1.5 _____:space:5.5 Alt:right.alt:1.5 @menu:application"
                + " Fn: Ctrl:right.control:1.75 |:.25 @left:left @down:down @right:right |:.25"
                + " 0:keypad.0:2 .:keypad.period",
    };

    static final int HEIGHT = ROWS.length * UNIT - KEY_GAP + 2 * PADDING;
    static final int MOUSE_WIDTH = 6 * UNIT;
    private static final int MOUSE_INNER = MOUSE_WIDTH - 2 * PADDING;

    /** A key's place from the top left corner of its panel. */
    record Key(String name, String label, int x, int y, int width, int height) {
    }

    static final List<Key> KEYS = keys();
    static final List<Key> MOUSE = mouse(false);
    /** With a first row for the side buttons and the wheel. */
    static final List<Key> MOUSE_WITH_SIDES = mouse(true);

    private static final Map<Integer, List<String>> TYPED = typed();

    private FilmKeyboard() {
    }

    private static List<Key> keys() {
        List<Key> keys = new ArrayList<>();
        for (int row = 0; row < ROWS.length; row++) {
            double at = 0.0;
            for (String spec : ROWS[row].split(" ")) {
                String[] parts = spec.split(":", -1);
                boolean gap = parts[0].equals("|");
                double wide = gap ? Double.parseDouble(parts[1]) : parts.length > 2 ? Double.parseDouble(parts[2]) : 1.0;
                int x = (int) Math.round(PADDING + at * UNIT);
                at += wide;
                if (!gap) {
                    int rows = parts.length > 3 ? Integer.parseInt(parts[3]) : 1;
                    String name = parts[1].isEmpty() ? parts[0].toLowerCase(Locale.ROOT) : parts[1];
                    keys.add(new Key("key.keyboard." + name, parts[0], x, PADDING + row * UNIT,
                            (int) Math.round(PADDING + at * UNIT) - KEY_GAP - x, rows * UNIT - KEY_GAP));
                }
            }
        }
        return List.copyOf(keys);
    }

    private static List<Key> mouse(boolean sides) {
        List<Key> keys = new ArrayList<>();
        int y = PADDING;
        int height = UNIT - KEY_GAP;
        if (sides) {
            String[][] names = {{"key.mouse.4", "M4"}, {WHEEL_UP, "@up"}, {WHEEL_DOWN, "@down"}, {"key.mouse.5", "M5"}};
            for (int index = 0; index < names.length; index++) {
                int x = PADDING + index * (MOUSE_INNER + KEY_GAP) / names.length;
                int end = PADDING + (index + 1) * (MOUSE_INNER + KEY_GAP) / names.length - KEY_GAP;
                keys.add(new Key(names[index][0], names[index][1], x, y, end - x, height));
            }
            y += UNIT;
        }
        int side = (int) Math.round((MOUSE_INNER - 2 * KEY_GAP) * 0.36);
        int middle = MOUSE_INNER - 2 * KEY_GAP - 2 * side;
        keys.add(new Key("key.mouse.left", "LMB", PADDING, y, side, height));
        keys.add(new Key("key.mouse.middle", "MMB", PADDING + side + KEY_GAP, y, middle, height));
        keys.add(new Key("key.mouse.right", "RMB", PADDING + side + middle + 2 * KEY_GAP, y, side, height));
        keys.add(new Key(CPS, "", PADDING, y + UNIT, MOUSE_INNER, height));
        return List.copyOf(keys);
    }

    static int mouseHeight(boolean sides) {
        return (sides ? 3 : 2) * UNIT - KEY_GAP + 2 * PADDING;
    }

    static int height(boolean sides) {
        return HEIGHT + PANEL_GAP + mouseHeight(sides);
    }

    static boolean isSide(String name) {
        return MOUSE_WITH_SIDES.stream().anyMatch(key -> key.name().equals(name))
                && MOUSE.stream().noneMatch(key -> key.name().equals(name));
    }

    static boolean has(String name) {
        return KEYS.stream().anyMatch(key -> key.name().equals(name))
                || MOUSE_WITH_SIDES.stream().anyMatch(key -> key.name().equals(name));
    }

    private static Map<Integer, List<String>> typed() {
        String shift = "key.keyboard.left.shift";
        Map<Integer, List<String>> typed = new HashMap<>();
        for (Key key : KEYS) {
            if (key.label().length() == 1 && !key.name().contains("keypad")) {
                int plain = key.label().charAt(0);
                if (Character.isLetter(plain)) {
                    typed.put(plain, List.of(shift, key.name()));
                    plain = Character.toLowerCase(plain);
                }
                typed.put(plain, List.of(key.name()));
            }
        }
        typed.put((int) ' ', List.of("key.keyboard.space"));
        String plain = "`1234567890-=[]\\;',./";
        String shifted = "~!@#$%^&*()_+{}|:\"<>?";
        for (int index = 0; index < plain.length(); index++) {
            typed.put((int) shifted.charAt(index),
                    List.of(shift, typed.get((int) plain.charAt(index)).getFirst()));
        }
        return Map.copyOf(typed);
    }

    /** The keys that type this character on a US keyboard, or none. */
    static List<String> keysFor(int character) {
        return Objects.requireNonNullElse(TYPED.get(character), List.of());
    }
}
