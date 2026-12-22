package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import java.util.List;
import org.junit.jupiter.api.Test;

final class GalleryRosterTest {
    private static final String PLAYER = """
            {"name": "%s", "uuid": "00000000-0000-0000-0000-00000000000%d",
             "textures_value": "skin-%s", "textures_signature": "%s"}""";

    @Test
    void separatesTheOwnerFromTheFriendsInListOrder() {
        GalleryRoster roster = roster("Owner", player("Alex", 1), player("Owner", 2), player("Steve", 3));
        assertEquals("Owner", roster.owner().name());
        assertEquals(List.of("Alex", "Steve"), roster.friends().stream().map(GameProfile::name).toList());
        Property skin = roster.friend("Steve").properties().get("textures").iterator().next();
        assertEquals("skin-Steve", skin.value());
        assertEquals("signed", skin.signature());
    }

    @Test
    void namesWhatIsMissing() {
        assertMessage("no player named after its owner Owner", () -> roster("Owner", player("Alex", 1)));
        assertMessage("no friend named Owner", () -> roster("Owner", player("Owner", 1)).friend("Owner"));
        assertMessage("textures_signature", () -> roster("Owner", PLAYER.formatted("Owner", 1, "Owner", " ")));
    }

    private static void assertMessage(String part, Runnable action) {
        String message = assertThrows(IllegalArgumentException.class, action::run).getMessage();
        assertTrue(message.contains(part), message);
    }

    private static String player(String name, int id) {
        return PLAYER.formatted(name, id, name, "signed");
    }

    private static GalleryRoster roster(String owner, String... players) {
        return GalleryRoster.parse(JsonParser.parseString(
                "{\"owner\": \"" + owner + "\", \"players\": [" + String.join(",", players) + "]}").getAsJsonObject());
    }
}
