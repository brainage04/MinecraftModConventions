package io.github.brainage04.minecraftmodconventions;

import com.google.common.collect.ImmutableMultimap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class GalleryRoster {
    private static final String TEXTURES = "textures";

    private final GameProfile owner;
    private final List<GameProfile> friends;

    private GalleryRoster(GameProfile owner, List<GameProfile> friends) {
        this.owner = owner;
        this.friends = friends;
    }

    public static GalleryRoster load(Path file) {
        try {
            return parse(JsonParser.parseString(Files.readString(file)).getAsJsonObject());
        } catch (IOException exception) {
            throw new UncheckedIOException("Failed to read the gallery roster " + file, exception);
        }
    }

    static GalleryRoster parse(JsonObject root) {
        String ownerName = string(root, "owner");
        GameProfile owner = null;
        List<GameProfile> friends = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("players")) {
            GameProfile profile = profile(element.getAsJsonObject());
            if (profile.name().equals(ownerName)) {
                owner = profile;
            } else {
                friends.add(profile);
            }
        }
        if (owner == null) {
            throw new IllegalArgumentException("The gallery roster has no player named after its owner " + ownerName);
        }
        return new GalleryRoster(owner, List.copyOf(friends));
    }

    public GameProfile owner() {
        return owner;
    }

    public List<GameProfile> friends() {
        return friends;
    }

    public GameProfile friend(String name) {
        return friends.stream()
                .filter(profile -> profile.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("The gallery roster has no friend named " + name));
    }

    private static GameProfile profile(JsonObject player) {
        Property textures = new Property(
                TEXTURES, string(player, "textures_value"), string(player, "textures_signature"));
        return new GameProfile(
                UUID.fromString(string(player, "uuid")),
                string(player, "name"),
                new PropertyMap(ImmutableMultimap.of(TEXTURES, textures)));
    }

    private static String string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || value.getAsString().isBlank()) {
            throw new IllegalArgumentException("The gallery roster needs a non-blank '" + key + "'");
        }
        return value.getAsString();
    }
}
