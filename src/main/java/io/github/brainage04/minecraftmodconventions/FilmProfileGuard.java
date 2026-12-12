package io.github.brainage04.minecraftmodconventions;

import java.util.Arrays;

final class FilmProfileGuard {
    private final long[] held = new long[FilmProfile.COUNT];
    private final boolean[] allowedInStage = new boolean[FilmProfile.COUNT];
    private final boolean[] allowedForTake = new boolean[FilmProfile.COUNT];
    private final boolean[] leftover = new boolean[FilmProfile.COUNT];
    private final long[] leftoverValue = new long[FilmProfile.COUNT];
    private boolean begun;

    private final Violations inStage = new Violations();
    private final Violations outside = new Violations();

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

    long held(int setting) {
        return held[setting];
    }

    void allow(FilmProfile setting, boolean forTake) {
        (forTake ? allowedForTake : allowedInStage)[setting.ordinal()] = true;
    }

    void openStage() {
        Arrays.fill(allowedInStage, false);
        inStage.clear();
    }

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
