package io.github.brainage04.fixture;

import io.github.brainage04.minecraftmodconventions.ClientGameTestServers;
import java.util.Properties;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;

public final class StructuresTest implements FabricClientGameTest {
    @Override
    public void runTest(final ClientGameTestContext context) {
        if (FastTest.isSelected()) {
            return;
        }
        final Properties properties = ClientGameTestServers.flatServerProperties();
        properties.setProperty("generate-structures", "true");
        ClientGameTestServers.withDedicatedServer(context, properties, "Structures", server -> check(server, true));
        ClientGameTestServers.withDedicatedServer(context, "Flat", server -> check(server, false));
    }

    private static void check(final TestDedicatedServerContext server, final boolean expected) {
        final boolean actual = server.computeOnServer(running -> running.getWorldGenSettings().options().generateStructures());
        if (actual != expected) {
            throw new AssertionError("Expected generate-structures=" + expected + " in the running world, got " + actual);
        }
    }
}
