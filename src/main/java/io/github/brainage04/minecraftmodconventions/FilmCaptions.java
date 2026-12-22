package io.github.brainage04.minecraftmodconventions;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

public final class FilmCaptions {
    private final String resource;
    private final Map<String, Caption> captions;
    private final Timing timing;

    private FilmCaptions(String resource, Map<String, Caption> captions, Timing timing) {
        this.resource = resource;
        this.captions = captions;
        this.timing = timing;
    }

    public static FilmCaptions load(Class<?> owner, String resource, Timing timing) {
        Objects.requireNonNull(timing, "timing");
        try (InputStream stream = owner.getResourceAsStream(resource)) {
            if (stream == null) {
                throw new AssertionError("The recording captions are missing: " + resource);
            }
            JsonObject root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            return new FilmCaptions(resource, parse(root), timing);
        } catch (IOException exception) {
            throw new UncheckedIOException("Failed to read the recording captions " + resource, exception);
        }
    }

    static Map<String, Caption> parse(JsonObject root) {
        Map<String, Caption> captions = new HashMap<>();
        root.entrySet().forEach(entry -> {
            JsonObject text = entry.getValue().getAsJsonObject();
            captions.put(entry.getKey(), new Caption(
                    text.get("title").getAsString(), text.get("subtitle").getAsString()));
        });
        return Map.copyOf(captions);
    }

    public void show(ClientGameTestContext context, String id) {
        Caption caption = captions.get(id);
        if (caption == null) {
            throw new AssertionError("No caption for stage " + id + " in " + resource);
        }
        ClientGameTestRecorder.showStep(context, id, caption.title(), caption.subtitle());
        context.waitTicks(timing.captionLeadTicks());
    }

    public void film(ClientGameTestContext context, String id, Runnable action) {
        show(context, id);
        ClientGameTestStages.markStage(id);
        ClientGameTestWaits.holdFor(context, timing.beforeMillis());
        action.run();
        ClientGameTestWaits.holdFor(context, timing.afterMillis());
        ClientGameTestStages.endStage(context, id, timing.trailTicks());
    }

    public record Caption(String title, String subtitle) {
    }

    public record Timing(int captionLeadTicks, long beforeMillis, long afterMillis, int trailTicks) {
    }
}
