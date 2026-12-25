package io.github.brainage04.fixture;

import io.github.brainage04.minecraftmodconventions.ClientGameTestRecorder;
import io.github.brainage04.minecraftmodconventions.ClientGameTestServers;
import io.github.brainage04.minecraftmodconventions.ClientGameTestWaits;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/**
 * Ends a recording while its server still generates chunks. The server must finish them and stop, or the recording never
 * ends.
 */
public final class RecordedServerStopTest implements FabricClientGameTest {
    static final String ENVIRONMENT = "RECORDED_SERVER_STOP";
    private static final int IDLE_TICKS = 5;
    private static final int LOAD_TICKS = 600;
    private static final int FILM_TICKS = 60;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (System.getenv(ENVIRONMENT) == null) {
            return;
        }
        ClientGameTestServers.withDedicatedServer(context, "Stop", server -> {
            ClientGameTestWaits.waitForWholeView(context, IDLE_TICKS, LOAD_TICKS);
            ClientGameTestRecorder.showStep(context, "stop", "A server that stops", "");
            context.waitTicks(FILM_TICKS);
            server.runCommand("execute in minecraft:the_nether run forceload add 2000 2000 2255 2255");
        });
    }
}
