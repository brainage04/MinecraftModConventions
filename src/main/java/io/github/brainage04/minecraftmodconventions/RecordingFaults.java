package io.github.brainage04.minecraftmodconventions;

import java.util.Arrays;

/** The first fault each picture rule found in the open stage, or for R13 since the last one. Client thread only. */
final class RecordingFaults {
    enum Rule {
        R8,
        R9,
        R10,
        R13,
        R15,
        R20,
        R21,
        R22,
        R26,
        R27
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

    /** Keeps a fault of R13, which also watches the time between stages. */
    static void beginStage() {
        String betweenStages = FIRST[Rule.R13.ordinal()];
        clear();
        FIRST[Rule.R13.ordinal()] = betweenStages;
    }

    static void clear() {
        Arrays.fill(FIRST, null);
    }
}
