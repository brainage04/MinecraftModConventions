package io.github.brainage04.minecraftmodconventions;

import java.util.Arrays;

/** The first fault each picture rule found in the open stage. Client thread only. */
final class RecordingFaults {
    enum Rule {
        R8,
        R9,
        R10
    }

    static final Rule[] RULES = Rule.values();

    private static final String[] FIRST = new String[RULES.length];

    private RecordingFaults() {
    }

    static void note(Rule rule, String message) {
        if (message != null && FIRST[rule.ordinal()] == null) {
            FIRST[rule.ordinal()] = rule + " FAIL " + message;
        }
    }

    static boolean isNoted(Rule rule) {
        return FIRST[rule.ordinal()] != null;
    }

    static String take(Rule rule) {
        String message = FIRST[rule.ordinal()];
        FIRST[rule.ordinal()] = null;
        return message;
    }

    static void clear() {
        Arrays.fill(FIRST, null);
    }
}
