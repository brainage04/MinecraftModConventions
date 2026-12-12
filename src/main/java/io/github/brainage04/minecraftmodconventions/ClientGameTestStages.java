package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

import java.util.Objects;

public final class ClientGameTestStages {
    static final String START_MARKER = "STAGE_START";
    static final String END_MARKER = "STAGE_END";

    private ClientGameTestStages() {
    }

    public static void markStage(String id) {
        System.out.println(markerLine(START_MARKER, System.currentTimeMillis(), id));
    }

    public static void endStage(String id) {
        System.out.println(markerLine(END_MARKER, System.currentTimeMillis(), id));
    }

    public static void endStage(ClientGameTestContext context, String id, int holdAfterTicks) {
        Objects.requireNonNull(context, "context");
        if (holdAfterTicks < 0) {
            throw new IllegalArgumentException("holdAfterTicks must not be negative: " + holdAfterTicks);
        }
        endStage(id);
        context.waitTicks(holdAfterTicks);
    }

    static String markerLine(String marker, long millis, String id) {
        Objects.requireNonNull(marker, "marker");
        Objects.requireNonNull(id, "id");
        String stage = id.strip();
        if (stage.isEmpty() || stage.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException(
                    "A stage id is one non-blank token, because the trim scripts split the marker line on spaces: \""
                            + id + "\"");
        }
        return marker + " " + millis + " " + stage;
    }
}
