package io.github.brainage04.minecraftmodconventions.gradle.quality;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.util.HashSet;
import java.util.Set;

/**
 * The mixin classes that mixin configs register for a client only, and the ones they register for a server too.
 *
 * <p>A config's {@code "client"} array is applied on a client only, and its {@code "server"} array on a server
 * only; {@code "mixins"} is applied on both (Sponge Mixin 0.8.7, {@code MixinConfig.java:858-866}). Class names
 * are relative to the config's {@code "package"}.
 */
final class MixinSides {
    private static final String PACKAGE = "package";
    private static final String CLIENT = "client";
    private static final String SERVER = "server";
    private static final String MIXINS = "mixins";

    private MixinSides() {
    }

    /** Fully qualified class names a config registers for a client only, and for a server (alone or with a client). */
    record Registrations(Set<String> client, Set<String> server) {
        static Registrations empty() {
            return new Registrations(new HashSet<>(), new HashSet<>());
        }

        void addAll(Registrations other) {
            client.addAll(other.client);
            server.addAll(other.server);
        }

        /** Classes that no config registers where a server loads them. */
        Set<String> clientOnly() {
            Set<String> only = new HashSet<>(client);
            only.removeAll(server);
            return only;
        }
    }

    /** Empty for JSON that is not a mixin config. */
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
