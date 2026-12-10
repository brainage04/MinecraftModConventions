package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.Window;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;

import java.util.List;
import java.util.Objects;

public final class ClientGameTestRecorder {

    private ClientGameTestRecorder() {
    }

    public static void startRecording(ClientGameTestContext context) {
        Objects.requireNonNull(context, "context");
        context.runOnClient(client -> {
            prepareRecording(client);
            RuntimeChecks.holdProfile(client);
        });
        ClientGameTestRecordingSession.start(context::waitTick, windowRect(context));
    }

    /**
     * Clears the previous run's HUD and overlay state, and begins the runtime checks when this run is a film
     * ({@link GameTestRecorderEnvironment#isFilm}): every client test that uses {@code ClientGameTestServers} gets here,
     * and only a film is judged. {@link #startRecording} then applies the film profile
     * ({@link RuntimeChecks#holdProfile}), which needs the client's options.
     */
    static void prepareRecording(Minecraft client) {
        if (ClientGameTestRecordingSession.isEnabled()
                && client.level != null && !ClientGameTestRecordingSession.isStarted()) {
            throw new IllegalStateException("Start recording before connecting to a world.");
        }
        ClientGameTestRecordingHud.clear();
        InputOverlay.clear();
        if (GameTestRecorderEnvironment.isFilm()) {
            RuntimeChecks.beginFilm();
        }
    }

    /**
     * The client window's position and screen size, which the recorder uses to place its capture on the
     * window. The screen size, not the framebuffer size, is the region x11grab copies.
     */
    private static int[] windowRect(ClientGameTestContext context) {
        return context.computeOnClient(client -> {
            Window window = client.getWindow();
            return new int[] {
                    window.getX(), window.getY(), window.getScreenWidth(), window.getScreenHeight()
            };
        });
    }

    public static void signalReadyToRecord(ClientGameTestContext context) {
        startRecording(context);
    }

    public static void signalReadyToRecord(ClientGameTestContext context, String startSignalEnv, String readySignalEnv) {
        signalReadyToRecord(context, FileClientGameTestRecordingHandshake.fromEnvironment(startSignalEnv, readySignalEnv));
    }

    public static void signalReadyToRecord(ClientGameTestContext context, ClientGameTestRecordingHandshake handshake) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(handshake, "handshake");
        handshake.awaitRecorderReady(context);
    }

    public static void stopRecording(ClientGameTestContext context) {
        Objects.requireNonNull(context, "context");
        try {
            context.runOnClient(client -> RuntimeChecks.endFilm());
        } finally {
            RecordingView.clearClip();
            context.runOnClient(client -> {
                if (ClientGameTestRecordingSession.isEnabled() && client.level != null) {
                    throw new IllegalStateException("Stop recording after disconnecting from the world.");
                }
            });
            ClientGameTestRecordingSession.finish(context::waitTick);
        }
    }

    public static void showStep(ClientGameTestContext context, String id, String title, String subtitle) {
        showStep(context, id, title, subtitle, "");
    }

    /**
     * Shows a step with a third block of text under the subtitle, for numbers that change while the step runs. The
     * panel wraps every block, so none is cut off, and stays in the right half of the screen.
     */
    public static void showStep(
            ClientGameTestContext context, String id, String title, String subtitle, String detail) {
        Objects.requireNonNull(context, "context");
        CaptionWording.requireDescribesTheMod(title);
        CaptionWording.requireDescribesTheMod(subtitle);
        CaptionWording.requireDescribesTheMod(detail);
        String message = "[CLIENT_GAMETEST_RECORDER] " + clean(id) + " | " + clean(title)
                + (clean(subtitle).isBlank() ? "" : " | " + clean(subtitle))
                + (clean(detail).isBlank() ? "" : " | " + clean(detail));
        System.out.println(message);
        context.runOnClient(_ -> ClientGameTestRecordingHud.showStep(id, title, subtitle, detail));
    }

    /**
     * Shows a step and keeps it on screen for its shot: {@link StepPacing}'s hold for the text on screen, or
     * {@code holdTicks} when that is longer. The shot is a declared hold: R3 lets the picture stand still through it
     * ({@link ClientGameTestStages#hold}).
     */
    public static void showStepAndHold(
            ClientGameTestContext context, String id, String title, String subtitle, int holdTicks) {
        Objects.requireNonNull(context, "context");
        if (holdTicks < 0) {
            throw new IllegalArgumentException("holdTicks must not be negative: " + holdTicks);
        }
        showStep(context, id, title, subtitle);
        ClientGameTestStages.holdStep(context, ClientGameTestStages.stepHoldTicks(context, holdTicks));
    }

    public static void log(ClientGameTestContext context, String message) {
        Objects.requireNonNull(context, "context");
        context.runOnClient(_ -> ClientGameTestRecordingHud.log(message));
    }

    /**
     * Moves the performance overlay to {@code placement}, or hides it with {@link PerformanceOverlayPlacement#HIDDEN},
     * from the next frame until the next call. {@link #startRecording} puts it back at
     * {@link PerformanceOverlayPlacement#TOP_RIGHT}, under the caption panel.
     */
    public static void placePerformanceOverlay(ClientGameTestContext context, PerformanceOverlayPlacement placement) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(placement, "placement");
        context.runOnClient(_ -> ClientGameTestRecordingHud.placePerformanceOverlay(placement));
    }

    /**
     * Shows a table panel in the top-left corner of the recording HUD, replacing any earlier table.
     * Does not take a {@link ClientGameTestContext} because callers may update it from the server
     * thread, where no client test context is available.
     *
     * @throws IllegalArgumentException if {@code columns} is empty or any row does not have as many
     *     cells as {@code columns}
     */
    public static void showTable(
            String header,
            List<String> columns,
            List<List<String>> rows,
            String status,
            boolean statusGood) {
        ClientGameTestRecordingHud.showTable(header, columns, rows, status, statusGood);
    }

    /**
     * Removes the table panel from the top-left corner of the recording HUD. Does not take a
     * {@link ClientGameTestContext} because callers may clear it from the server thread, where no
     * client test context is available.
     */
    public static void clearTable() {
        ClientGameTestRecordingHud.clearTable();
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip().replace('\n', ' ');
    }
}
