package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** The flipbook script places the overlay's caps in the video from its own copy of the layout. */
class InputOverlayFlipbookGeometryTest {
    private static final long TIMEOUT_SECONDS = 30;
    private static final int VIDEO_WIDTH = 1920;
    private static final int VIDEO_HEIGHT = 1080;
    private static final int GUI_SCALE = 3;
    private static final String PRINT_CELLS =
            "import json, sys; sys.path.insert(0, 'scripts'); import flipbook; "
                    + "print(json.dumps(flipbook.overlay_cells()))";

    private static JsonObject flipbookCells() throws IOException, InterruptedException {
        Process process = new ProcessBuilder("python3", "-c", PRINT_CELLS).start();
        process.getOutputStream().close();
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("scripts/flipbook.py overlay_cells ran over " + TIMEOUT_SECONDS + " s");
        }
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        String errors = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        assertEquals(0, process.exitValue(), "scripts/flipbook.py overlay_cells failed: " + errors);
        return JsonParser.parseString(output).getAsJsonObject();
    }

    @Test
    void theFlipbooksCapsAreTheJavaLayoutsCapsAtTheDefaultFont() throws IOException, InterruptedException {
        JsonObject cells = flipbookCells();
        List<InputOverlay.Cap> caps = InputOverlay.caps(InputOverlayLayoutTest.FONT_WIDTH);

        int[] origin = InputOverlay.panelOrigin(
                VIDEO_WIDTH / GUI_SCALE,
                VIDEO_HEIGHT / GUI_SCALE,
                InputOverlay.panelWidth(caps),
                InputOverlay.panelHeight(caps),
                Integer.MIN_VALUE,
                0);
        JsonObject video = cells.getAsJsonObject("video");
        for (InputOverlay.Cap cap : caps) {
            if (cap.id().equals(InputOverlay.CPS_ID)) {
                continue;
            }
            JsonArray cell = cells.getAsJsonArray(cap.label());
            assertNotNull(cell, "scripts/flipbook.py has no cap " + cap.label());
            assertEquals(4, cell.size(), cap.label() + " cell");
            JsonArray rect = video.getAsJsonArray(cap.label());
            assertEquals(
                    List.of(
                            (origin[0] + cap.x()) * GUI_SCALE,
                            (origin[1] + cap.y()) * GUI_SCALE,
                            cap.width() * GUI_SCALE,
                            cap.height() * GUI_SCALE),
                    List.of(rect.get(0).getAsInt(), rect.get(1).getAsInt(), rect.get(2).getAsInt(), rect.get(3).getAsInt()),
                    cap.label() + " in a 1920x1080 video at GUI scale 3");
            assertEquals(
                    List.of(cap.x(), cap.y(), cap.width(), cap.height()),
                    List.of(cell.get(0).getAsInt(), cell.get(1).getAsInt(), cell.get(2).getAsInt(), cell.get(3).getAsInt()),
                    cap.label() + " as (x, y, width, height)");
        }
        JsonArray panel = cells.getAsJsonArray("panel");
        assertNotNull(panel, "panel");
        assertEquals(2, panel.size(), "panel");
        assertEquals(InputOverlay.panelWidth(caps), panel.get(0).getAsInt(), "panel width");
        assertEquals(InputOverlay.panelHeight(caps), panel.get(1).getAsInt(), "panel height");
        JsonArray margins = cells.getAsJsonArray("margins");
        assertNotNull(margins, "margins");
        assertEquals(InputOverlay.SCREEN_MARGIN, margins.get(0).getAsInt(), "screen margin");
        assertEquals(InputOverlay.HOTBAR_HEIGHT, margins.get(1).getAsInt(), "hotbar height");
        assertEquals(caps.size() + 2, cells.size(), "every cap but the clicks row, the panel, the margins and the video caps");
    }
}
