package io.github.brainage04.minecraftmodconventions.gradle.quality;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.util.HashSet;
import java.util.Set;

/**
 * Reads which mixin classes a mixin config loads only on a client: the entries of its {@code "client"} array,
 * and the {@code "mixins"} of a config whose {@code "environment"} is {@code "client"}. Class names in a config
 * are relative to its {@code "package"}.
 */
final class MixinClientClasses {
    private static final String PACKAGE = "package";
    private static final String CLIENT = "client";
    private static final String MIXINS = "mixins";
    private static final String ENVIRONMENT = "environment";

    private MixinClientClasses() {
    }

    /** Fully qualified client mixin class names; empty for JSON that is not a mixin config. */
    static Set<String> read(String json) {
        Set<String> classes = new HashSet<>();
        JsonObject config;
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonObject()) {
                return classes;
            }
            config = root.getAsJsonObject();
        } catch (JsonParseException exception) {
            return classes;
        }
        if (!config.has(PACKAGE) || !config.get(PACKAGE).isJsonPrimitive()) {
            return classes;
        }
        String packageName = config.get(PACKAGE).getAsString();
        addAll(classes, packageName, config.get(CLIENT));
        JsonElement environment = config.get(ENVIRONMENT);
        if (environment != null && environment.isJsonPrimitive()
                && CLIENT.equalsIgnoreCase(environment.getAsString())) {
            addAll(classes, packageName, config.get(MIXINS));
        }
        return classes;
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
