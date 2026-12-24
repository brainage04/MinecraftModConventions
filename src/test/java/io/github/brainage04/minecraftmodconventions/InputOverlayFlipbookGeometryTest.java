package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** The flipbook script finds the keys in the video from its own copy of the layout. */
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
    void theFlipbooksKeysAreTheKeyboardsKeys() throws IOException, InterruptedException {
        JsonObject cells = flipbookCells();
        Map<String, String> names = Map.of("W", "key.keyboard.w", "A", "key.keyboard.a", "S", "key.keyboard.s",
                "D", "key.keyboard.d", "Space", "key.keyboard.space", "LMB", "key.mouse.left", "RMB", "key.mouse.right",
                "SHIFT", "key.keyboard.left.shift", "CTRL", "key.keyboard.left.control");
        int left = VIDEO_WIDTH - InputOverlay.SCREEN_MARGIN * GUI_SCALE - FilmKeyboard.WIDTH;
        int top = VIDEO_HEIGHT - FilmKeyboard.ABOVE_BOTTOM * GUI_SCALE - FilmKeyboard.HEIGHT;
        int mouseLeft = FilmKeyboard.WIDTH - FilmKeyboard.MOUSE_WIDTH;
        int mouseTop = -FilmKeyboard.PANEL_GAP - FilmKeyboard.mouseHeight(false);
        JsonObject video = cells.getAsJsonObject("video");
        for (Map.Entry<String, String> name : names.entrySet()) {
            boolean mouse = name.getValue().startsWith("key.mouse");
            FilmKeyboard.Key key = (mouse ? FilmKeyboard.MOUSE : FilmKeyboard.KEYS).stream()
                    .filter(candidate -> candidate.name().equals(name.getValue())).findFirst().orElseThrow();
            int x = key.x() + (mouse ? mouseLeft : 0);
            int y = key.y() + (mouse ? mouseTop : 0);
            assertEquals(List.of(x, y, key.width(), key.height()), ints(cells.get(name.getKey())), name.getKey());
            assertEquals(List.of(left + x, top + y, key.width(), key.height()),
                    ints(video.get(name.getKey())), name.getKey() + " in a 1920x1080 video");
        }
        assertEquals(List.of(FilmKeyboard.WIDTH, FilmKeyboard.HEIGHT), ints(cells.get("panel")), "panel");
        assertEquals(List.of(InputOverlay.SCREEN_MARGIN, FilmKeyboard.ABOVE_BOTTOM), ints(cells.get("margins")), "margins");
        assertEquals(names.size() + 3, cells.size(), "the keys, the panel, the margins and the video keys");
    }

    private static List<Integer> ints(JsonElement array) {
        return array.getAsJsonArray().asList().stream().map(JsonElement::getAsInt).toList();
    }
}
