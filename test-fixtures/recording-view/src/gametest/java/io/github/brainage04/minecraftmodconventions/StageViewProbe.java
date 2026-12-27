package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

public final class StageViewProbe {
    private StageViewProbe() {
    }

    public static void waitDuringStage(final ClientGameTestContext context, final int idleTicks, final int timeoutTicks) {
        RuntimeChecks.beginFilm();
        try {
            RuntimeChecks.open("view", StageOptions.DEFAULT);
            ClientGameTestWaits.waitForWholeView(context, idleTicks, timeoutTicks);
        } finally {
            RuntimeChecks.reset();
        }
    }
}
