package io.github.brainage04.minecraftmodconventions;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.locale.Language;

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

    private static String settingId(final String modId, final String key) {
        return "config." + modId + "." + key;
    }

    public static String setting(final String modId, final String key) {
        final String id = settingId(modId, key);
        final String name = Language.getInstance().getOrDefault(id, "");
        if (name.isBlank()) {
            throw new AssertionError("Missing setting name: " + id);
        }
        return name;
    }

    static String commandFailure(final String command, final String caption) {
        final String[] words = ClientGameTestCommands.trimmedCommand(command).split("\\s+");
        if (words.length < 3 || !words[1].equals("config") || words[2].equals("reload")) {
            return null;
        }
        final String modId = FilmVersion.recordedModId();
        if (!words[0].equals(modId) && !words[0].equals(modId.replace("_", ""))) {
            return null;
        }
        String key = words[2];
        String matched = null;
        final Language language = Language.getInstance();
        for (int index = 2; index < words.length; index++) {
            if (index > 2) {
                key += "_" + words[index];
            }
            if (language.has(settingId(modId, key))) {
                matched = key;
            }
        }
        if (matched == null || language.getOrDefault(settingId(modId, matched)).isBlank()) {
            return "Missing setting name: " + settingId(modId, matched == null ? words[2] : matched);
        }
        final String name = setting(modId, matched);
        return caption.contains(name) ? null : "the caption must include \"" + name + "\"";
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
