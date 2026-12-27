package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldBuilder;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.Objects;
import java.util.Properties;
import java.util.function.Consumer;

public final class ClientGameTestServers {
    private static final int DEDICATED_SERVER_JOIN_TIMEOUT_TICKS = SharedConstants.TICKS_PER_MINUTE;

    private ClientGameTestServers() {
    }

    /** Set {@code generate-structures} to {@code true} before calling {@code withDedicatedServer} to keep structures. */
    public static Properties flatServerProperties() {
        Properties serverProperties = new Properties();
        serverProperties.setProperty("server-port", Integer.toString(findAvailablePort()));
        serverProperties.setProperty("simulation-distance", "5");
        serverProperties.setProperty("view-distance", "5");
        serverProperties.setProperty("level-type", "minecraft:flat");
        serverProperties.setProperty("generate-structures", "false");
        serverProperties.setProperty("generator-settings", "{}");
        serverProperties.setProperty("spawn-protection", "0");
        return serverProperties;
    }

    public static int findAvailablePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException exception) {
            throw new AssertionError("Expected to find an available port for the client GameTest server.", exception);
        }
    }

    public static void withDedicatedServer(
            ClientGameTestContext context,
            String serverName,
            Consumer<TestDedicatedServerContext> test
    ) {
        withDedicatedServer(context, flatServerProperties(), serverName, test);
    }

    public static void withDedicatedServer(
            ClientGameTestContext context,
            Properties serverProperties,
            String serverName,
            Consumer<TestDedicatedServerContext> test
    ) {
        withDedicatedServer(context, serverProperties, serverName, _ -> {
        }, test);
    }

    public static void withDedicatedServer(
            ClientGameTestContext context,
            String serverName,
            Consumer<TestDedicatedServerContext> beforeJoin,
            Consumer<TestDedicatedServerContext> test
    ) {
        withDedicatedServer(context, flatServerProperties(), serverName, beforeJoin, test);
    }

    public static void withDedicatedServer(
            ClientGameTestContext context,
            Properties serverProperties,
            String serverName,
            Consumer<TestDedicatedServerContext> beforeJoin,
            Consumer<TestDedicatedServerContext> test
    ) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(serverProperties, "serverProperties");
        Objects.requireNonNull(beforeJoin, "beforeJoin");
        Objects.requireNonNull(test, "test");

        ClientGameTestRecorder.startRecording(context);
        runThenStop(() -> {
            final TestWorldBuilder world = context.worldBuilder();
            // Fabric saves the world before applying server.properties (TestWorldBuilderImpl.java:102-108).
            if (Boolean.parseBoolean(serverProperties.getProperty("generate-structures"))) {
                world.adjustSettings(settings -> settings.setGenerateStructures(true));
            }
            try (TestDedicatedServerContext server = world.createServer(serverProperties)) {
                server.runOnServer(RecordingPerformance::trackServer);
                beforeJoin.accept(server);
                try {
                    connectToDedicatedServer(context, server, serverName);
                    assertClientWorldAndPlayerAvailable(context);
                    test.accept(server);
                } finally {
                    disconnectFromDedicatedServer(context);
                }
            }
        }, () -> {
            RecordingPerformance.untrackServer();
            ClientGameTestRecorder.stopRecording(context);
        });
    }

    static void runThenStop(Runnable film, Runnable stop) {
        try {
            film.run();
        } catch (RuntimeException | Error failure) {
            try {
                stop.run();
            } catch (RuntimeException | Error stopFailure) {
                failure.addSuppressed(stopFailure);
            }
            throw failure;
        }
        stop.run();
    }

    public static void connectToDedicatedServer(ClientGameTestContext context, TestDedicatedServerContext server) {
        connectToDedicatedServer(context, server, "Client GameTest");
    }

    public static void connectToDedicatedServer(ClientGameTestContext context, TestDedicatedServerContext server, String serverName) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(server, "server");
        String address = "localhost:" + server.computeOnServer(minecraftServer -> minecraftServer.getPort());
        String cleanServerName = serverName == null || serverName.isBlank() ? "Client GameTest" : serverName.strip();

        context.runOnClient(client -> {
            ServerData serverData = new ServerData(cleanServerName, address, ServerData.Type.OTHER);
            ConnectScreen.startConnecting(
                    client.gui.screen(),
                    client,
                    ServerAddress.parseString(address),
                    serverData,
                    false,
                    null
            );
        });

        waitForDedicatedServerJoin(context);
    }

    public static void waitForDedicatedServerJoin(ClientGameTestContext context) {
        Objects.requireNonNull(context, "context");
        for (int tick = 0; tick < DEDICATED_SERVER_JOIN_TIMEOUT_TICKS; tick++) {
            acceptServerResourcePackPrompt(context);

            if (context.computeOnClient(client ->
                    client.level != null
                            && client.player != null
                            && !(client.gui.screen() instanceof LevelLoadingScreen))) {
                return;
            }

            context.waitTick();
        }

        String screenName = context.computeOnClient(client -> {
            Screen screen = client.gui.screen();
            return screen == null ? "<none>" : screen.getClass().getName();
        });
        throw new AssertionError("Timed out joining the dedicated server; current screen is " + screenName + ".");
    }

    public static void assertClientWorldAndPlayerAvailable(ClientGameTestContext context) {
        Objects.requireNonNull(context, "context");
        context.runOnClient(client -> {
            if (client.level == null) {
                throw new AssertionError("Expected a client level after joining the dedicated server.");
            }
            if (client.player == null) {
                throw new AssertionError("Expected a local client player after joining the dedicated server.");
            }
        });
    }

    public static void acceptServerResourcePackPrompt(ClientGameTestContext context) {
        Objects.requireNonNull(context, "context");
        if (!context.computeOnClient(client -> isServerResourcePackPrompt(client.gui.screen()))) {
            return;
        }

        if (context.tryClickScreenButton("gui.continue") || context.tryClickScreenButton("gui.yes")) {
            return;
        }

        throw new AssertionError("Detected a server resource-pack prompt, but could not find its accept button.");
    }

    public static void disconnectFromDedicatedServer(ClientGameTestContext context) {
        Objects.requireNonNull(context, "context");
        context.runOnClient(client -> {
            if (client.level == null) {
                return;
            }

            client.level.disconnect(Component.literal("Disconnecting"));
            client.disconnectWithSavingScreen();
        });

        context.waitFor(client -> client.level == null);
        context.waitTicks(2);
        context.setScreen(TitleScreen::new);
    }

    private static boolean isServerResourcePackPrompt(Screen screen) {
        if (!(screen instanceof ConfirmScreen)) {
            return false;
        }

        if (!(screen.getTitle().getContents() instanceof TranslatableContents contents)) {
            return false;
        }

        return "multiplayer.texturePrompt.line1".equals(contents.getKey())
                || "multiplayer.requiredTexturePrompt.line1".equals(contents.getKey());
    }
}
