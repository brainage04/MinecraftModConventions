package io.github.brainage04.minecraftmodconventions.gradle.quality;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.util.HashSet;
import java.util.Set;

final class MixinSides {
    private static final String PACKAGE = "package";
    private static final String CLIENT = "client";
    private static final String SERVER = "server";
    private static final String MIXINS = "mixins";

    private MixinSides() {
    }

    record Registrations(Set<String> client, Set<String> server) {
        static Registrations empty() {
            return new Registrations(new HashSet<>(), new HashSet<>());
        }

        void addAll(Registrations other) {
            client.addAll(other.client);
            server.addAll(other.server);
        }

        Set<String> clientOnly() {
            Set<String> only = new HashSet<>(client);
            only.removeAll(server);
            return only;
        }
    }

    static Registrations read(String json) {
        Registrations registrations = Registrations.empty();
        JsonObject config;
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonObject()) {
                return registrations;
            }
            config = root.getAsJsonObject();
        } catch (JsonParseException exception) {
            return registrations;
        }
        if (!config.has(PACKAGE) || !config.get(PACKAGE).isJsonPrimitive()) {
            return registrations;
        }
        String packageName = config.get(PACKAGE).getAsString();
        addAll(registrations.client, packageName, config.get(CLIENT));
        addAll(registrations.server, packageName, config.get(MIXINS));
        addAll(registrations.server, packageName, config.get(SERVER));
        return registrations;
    }

    private static void addAll(Set<String> classes, String packageName, JsonElement names) {
        if (names == null || !names.isJsonArray()) {
            return;
        }
        JsonArray array = names.getAsJsonArray();
        for (JsonElement name : array) {
            if (name.isJsonPrimitive()) {
                classes.add(packageName + "." + name.getAsString());
            }
        }
    }
}
