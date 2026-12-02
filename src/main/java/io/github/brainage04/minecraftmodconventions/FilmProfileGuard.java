package io.github.brainage04.minecraftmodconventions;

import java.util.Arrays;

/**
 * The decision behind R6, with no game state: it is fed the value of every {@link FilmProfile} setting each client
 * tick ({@link #check}) and says which to put back, and it keeps what a stage and a take have to answer for.
 *
 * <p>A setting that differs from its held value is put back at once. It is also a violation, reported once per stage
 * with the value first seen, unless the film opted out of it for the stage ({@link #allow} with {@code forTake}
 * false) or for the whole take. A stage's opt-out ends with the stage and the value is then put back without a
 * violation. Drift while no stage is open is kept for {@link #outsideFailure}.
 *
 * <p>{@link #check} writes into arrays sized once and allocates nothing.
 */
final class FilmProfileGuard {
    private final long[] held = new long[FilmProfile.COUNT];
    private final boolean[] allowedInStage = new boolean[FilmProfile.COUNT];
    private final boolean[] allowedForTake = new boolean[FilmProfile.COUNT];
    private final boolean[] leftover = new boolean[FilmProfile.COUNT];
    private final long[] leftoverValue = new long[FilmProfile.COUNT];
    private boolean begun;

    private final Violations inStage = new Violations();
    private final Violations outside = new Violations();

    /** The settings that drifted in one scope, each once, in the order they drifted. */
    private static final class Violations {
        private final boolean[] reported = new boolean[FilmProfile.COUNT];
        private final long[] seen = new long[FilmProfile.COUNT];
        private final int[] order = new int[FilmProfile.COUNT];
        private int count;

        void add(int setting, long value) {
            if (!reported[setting]) {
                reported[setting] = true;
                seen[setting] = value;
                order[count++] = setting;
            }
        }

        void clear() {
            Arrays.fill(reported, false);
            count = 0;
        }
    }

    /**
     * Starts holding the profile: a setting held from launch takes its value from {@code launch}, a fixed one keeps
     * the profile's. Returns the mask, one bit per {@link FilmProfile#ordinal()}, of the settings whose value in
     * {@code launch} differs from what is now held, which the caller writes. Forgets every earlier violation and
     * opt-out.
     */
    long begin(long[] launch) {
        long mask = 0;
        for (FilmProfile setting : FilmProfile.ALL) {
            int index = setting.ordinal();
            held[index] = setting.heldFromLaunch() ? launch[index] : setting.value();
            if (launch[index] != held[index]) {
                mask |= 1L << index;
            }
        }
        Arrays.fill(allowedInStage, false);
        Arrays.fill(allowedForTake, false);
        Arrays.fill(leftover, false);
        inStage.clear();
        outside.clear();
        begun = true;
        return mask;
    }

    /** The value {@code setting} is held at. */
    long held(int setting) {
        return held[setting];
    }

    /** Lets the film change {@code setting} until the open stage ends, or until the take ends when {@code forTake}. */
    void allow(FilmProfile setting, boolean forTake) {
        (forTake ? allowedForTake : allowedInStage)[setting.ordinal()] = true;
    }

    /** A stage starts: no opt-out of an earlier stage and none of its violations carry over. */
    void openStage() {
        Arrays.fill(allowedInStage, false);
        inStage.clear();
    }

    /**
     * The stage ends. Returns its R6 failure, one line for each setting that drifted, or null. A setting the stage
     * opted out of and left at a value {@link #check} saw is put back without a violation at the first comparison
     * after, even when the next stage has opened by then; any other value is a new change and is reported.
     */
    String closeStage(String stageId) {
        String failure = null;
        if (inStage.count > 0) {
            StringBuilder text = new StringBuilder();
            for (int index = 0; index < inStage.count; index++) {
                FilmProfile setting = FilmProfile.ALL[inStage.order[index]];
                text.append(index == 0 ? "" : "\n").append("R6 FAIL stage ").append(stageId).append(": ")
                        .append(describe(setting, inStage.seen[setting.ordinal()]))
                        .append(" (opt out with ClientGameTestStages.allowSetting(context, \"")
                        .append(setting.id()).append("\", reason))");
            }
            failure = text.toString();
        }
        Arrays.fill(allowedInStage, false);
        inStage.clear();
        return failure;
    }

    /**
     * One client tick's comparison: {@code current} holds every setting's value by {@link FilmProfile#ordinal()}.
     * Returns the mask of the settings the caller puts back to {@link #held}. Does nothing before {@link #begin}.
     */
    long check(long[] current, boolean stageOpen) {
        if (!begun) {
            return 0;
        }
        long mask = 0;
        for (int setting = 0; setting < FilmProfile.COUNT; setting++) {
            long value = current[setting];
            if (allowedInStage[setting]) {
                leftover[setting] = value != held[setting];
                leftoverValue[setting] = value;
                continue;
            }
            boolean authorized = leftover[setting] && value == leftoverValue[setting];
            leftover[setting] = false;
            if (value == held[setting] || allowedForTake[setting]) {
                continue;
            }
            mask |= 1L << setting;
            if (!authorized) {
                (stageOpen ? inStage : outside).add(setting, value);
            }
        }
        return mask;
    }

    long finish(long[] current, boolean stageOpen) {
        long mask = check(current, stageOpen);
        if (begun) {
            for (int setting = 0; setting < FilmProfile.COUNT; setting++) {
                if (current[setting] != held[setting]) {
                    mask |= 1L << setting;
                }
            }
        }
        return mask;
    }

    /** The R6 failure of the settings that drifted while no stage was open, or null. Called at the take's end. */
    String outsideFailure() {
        if (outside.count == 0) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        for (int index = 0; index < outside.count; index++) {
            FilmProfile setting = FilmProfile.ALL[outside.order[index]];
            text.append(index == 0 ? "" : "\n").append("R6 FAIL outside any stage: ")
                    .append(describe(setting, outside.seen[setting.ordinal()]))
                    .append(" (opt out for the whole take with ClientGameTestStages.allowSettingForTake(context, \"")
                    .append(setting.id()).append("\", reason))");
        }
        outside.clear();
        return text.toString();
    }

    private String describe(FilmProfile setting, long seen) {
        return setting.id() + " was " + setting.format(seen) + ", the film profile holds "
                + setting.format(held[setting.ordinal()]);
    }
}
