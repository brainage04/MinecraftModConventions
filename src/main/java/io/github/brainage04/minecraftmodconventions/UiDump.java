package io.github.brainage04.minecraftmodconventions;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

final class UiDump {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    static void write(String mod, String place, String view, String state, UiLayout layout) {
        JsonObject line = new JsonObject();
        line.addProperty("place", place);
        line.addProperty("view", view);
        line.addProperty("state", state);
        line.add("layout", GSON.toJsonTree(layout));
        try {
            Path file = FabricLoader.getInstance().getGameDir().resolve("ui-checks").resolve(mod).resolve("dump.jsonl");
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(line) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
