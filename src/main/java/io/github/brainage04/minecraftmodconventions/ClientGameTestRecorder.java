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

    static void prepareRecording(Minecraft client) {
        if (ClientGameTestRecordingSession.isEnabled()
                && client.level != null && !ClientGameTestRecordingSession.isStarted()) {
            throw new IllegalStateException("Start recording before connecting to a world.");
        }
        if (GameTestRecorderEnvironment.isFilm() && RuntimeChecks.isFilmActive()) {
            return;
        }
        ClientGameTestRecordingHud.clear();
        InputOverlay.clear();
        if (GameTestRecorderEnvironment.isFilm()) {
            RuntimeChecks.beginFilm();
        }
    }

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

    public static void setScenicView(ClientGameTestContext context, boolean enabled) {
        context.runOnClient(client -> ClientGameTestRecordingHud.scenicView(client, enabled));
    }

    public static void stopRecording(ClientGameTestContext context) {
        Objects.requireNonNull(context, "context");
        try {
            context.runOnClient(client -> RuntimeChecks.endFilm());
        } finally {
            RecordingView.clearClip();
            context.runOnClient(client -> {
                ClientGameTestRecordingHud.scenicView(client, false);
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
        ClientGameTestStages.holdStartOfScenario(context);
    }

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

    /** The bottom edge of the performance overlay in GUI pixels as last drawn, or 0 while there is none. */
    public static int performanceOverlayBottom(ClientGameTestContext context) {
        return context.computeOnClient(_ -> ClientGameTestRecordingHud.performanceBottom());
    }

    /**
     * Keeps the caption panel at least this many GUI pixels from the top, for a scene that shows the F3 text there. It
     * moves below the status effect icons by itself. 0 puts it back.
     */
    public static void keepCaptionBelow(ClientGameTestContext context, int top) {
        Objects.requireNonNull(context, "context");
        context.runOnClient(_ -> ClientGameTestRecordingHud.captionTop(top));
    }

    public static void placePerformanceOverlay(ClientGameTestContext context, PerformanceOverlayPlacement placement) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(placement, "placement");
        context.runOnClient(_ -> ClientGameTestRecordingHud.placePerformanceOverlay(placement));
    }

    public static void showTable(
            String header,
            List<String> columns,
            List<List<String>> rows,
            String status,
            boolean statusGood) {
        ClientGameTestRecordingHud.showTable(header, columns, rows, status, statusGood);
    }

    public static void clearTable() {
        ClientGameTestRecordingHud.clearTable();
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip().replace('\n', ' ');
    }
}
