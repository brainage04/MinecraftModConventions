package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The flipbook script places the overlay's caps in the video from its own copy of the layout. */
class InputOverlayFlipbookGeometryTest {
    private static final String PRINT_CELLS =
            "import json, sys; sys.path.insert(0, 'scripts'); import flipbook; "
                    + "print(json.dumps(flipbook.overlay_cells()))";

    private static JsonObject flipbookCells() throws IOException, InterruptedException {
        Process process = new ProcessBuilder("python3", "-c", PRINT_CELLS).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        assertEquals(0, process.waitFor(), "scripts/flipbook.py overlay_cells failed: " + output);
        return JsonParser.parseString(output).getAsJsonObject();
    }

    @Test
    void theFlipbooksCapsAreTheJavaLayoutsCapsAtTheDefaultFont() throws IOException, InterruptedException {
        JsonObject cells = flipbookCells();
        List<InputOverlay.Cap> caps = InputOverlay.caps(InputOverlayLayoutTest.FONT_WIDTH);

        for (InputOverlay.Cap cap : caps) {
            if (cap.id().equals(InputOverlay.CPS_ID)) {
                continue;
            }
            JsonArray cell = cells.getAsJsonArray(cap.label());
            assertNotNull(cell, "scripts/flipbook.py has no cap " + cap.label());
            assertEquals(
                    List.of(cap.x(), cap.y(), cap.width(), cap.height()),
                    List.of(cell.get(0).getAsInt(), cell.get(1).getAsInt(), cell.get(2).getAsInt(), cell.get(3).getAsInt()),
                    cap.label() + " as (x, y, width, height)");
        }
        JsonArray panel = cells.getAsJsonArray("panel");
        assertEquals(InputOverlay.panelWidth(caps), panel.get(0).getAsInt(), "panel width");
        assertEquals(InputOverlay.panelHeight(caps), panel.get(1).getAsInt(), "panel height");
        assertEquals(caps.size(), cells.size(), "every cap but the clicks row, and the panel");
    }
}
