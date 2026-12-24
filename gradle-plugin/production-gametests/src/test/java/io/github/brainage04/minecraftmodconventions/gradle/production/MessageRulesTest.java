package io.github.brainage04.minecraftmodconventions.gradle.production;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

class MessageRulesTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            chat       | [MapTool] Map explored: 1 chunk received.                 |
            chat       | [MapTool] minecraft:iron_ore is allowed                   | RAW_ID
            chat       | [MapTool] Allowed: Iron Ore (minecraft:iron_ore)          |
            chat       | [MapTool] Allowed: Winter Party (winter_party)            |
            chat       | [MapTool] Allowed: #c:ores/iron                           | RAW_ID
            chat       | [MapTool] block.minecraft.iron_ore is allowed             | RAW_ID
            chat       | [MapTool] Failed (minecraft:iron_ore)                     | RAW_ID
            chat       | [MapTool] Gold Ore (minecraft:iron_ore)                   | RAW_ID
            chat       | [MapTool] Use /maptool give when minecraft:stone appears  | RAW_ID
            chat       | [MapTool] Use /maptool give and minecraft:stone appears   | RAW_ID
            chat       | [MapTool] Joined localhost:25565, see https://example.com |
            chat       | [MapTool] gap: 4                                          | SETTING_KEY
            chat       | [MapTool] Gap: 4\\nhud: enabled                          | SETTING_KEY
            chat       | [MapTool] gap                                             | SETTING_KEY
            chat       | [MapTool] Settings:\\ngap                               | SETTING_KEY
            action bar | enabled                                                   |
            chat       | [MapTool] showDate: true                                  | SETTING_KEY
            chat       | [MapTool] The limit is maximumHomes                       | SETTING_KEY
            chat       | [MapTool] The value of never_arrived is 8                 | SETTING_KEY
            chat       | [MapTool] Use /maptool config never_arrived 8 to change it |
            chat       | [MapTool] The log says why: config/map_tool.json          |
            chat       | [MapTool] 1 entries                                       | PLURAL
            chat       | [MapTool] all 1 map chunks received                       | PLURAL
            chat       | [MapTool] 11 entries, level 1 is next                     |
            chat       | [MapTool] Use /maptool to list 1 entries                  | PLURAL
            chat       | [MapTool] 1 bonus, 1 status, 1 series and 1 of 4 maps     |
            chat       | [MapTool] 1 grass block                                   |
            chat       | HUD hidden.                                               | LABEL_MISSING
            action bar | HUD hidden.                                               |
            title      | 1 slots                                                   | PLURAL
            chat       | [MapTool] MapTool: exploring                              | LABEL_REPEATED
            chat       | [MapTool] MapTools found                                  |
            chat       | [MapTool] One\\n[MapTool] Two                            | LABEL_REPEATED
            """)
    void findsTextThatIsNotFitForPlayers(String kind, String text, String rule) {
        assertEquals(rule == null ? List.of() : List.of(rule), rules(List.of(kind + "\t0\t\t" + text)));
    }

    @Test
    void oneAnswerCarriesTheLabelOnce() {
        assertEquals(List.of("LABEL_REPEATED"), rules(List.of("chat\t7\t\t[MapTool] One", "chat\t7\t\t[MapTool] Two")));
        assertEquals(List.of(), rules(List.of("chat\t7\t\t[MapTool] One", "chat\t8\t\t[MapTool] Two")));
        assertEquals(List.of(), rules(List.of("chat\t7\t\t[MapTool] One", "chat\t7\t\tTwo")));
        assertEquals(List.of("LABEL_MISSING"), rules(List.of("chat\t0\t\t[MapTool] One", "chat\t0\t\tTwo")));
        // The server sends a message and the client of the same test shows it.
        assertEquals(List.of(), rules(List.of("chat\t7\t\t[MapTool] One", "chat\t7\t\t[MapTool] One")));
    }

    @Test
    void readsTranslationsAsThePlayerDoes() {
        assertEquals(List.of("LABEL_MISSING"), rules(List.of("chat\t0\tmaptool.hidden\tHUD hidden.")));
        assertEquals(List.of("RAW_ID"), rules(List.of("chat\t0\tconfig.maptool.gone\t[MapTool] config.maptool.gone")));
        assertEquals(List.of("PLURAL"), rules(List.of("chat\t0\tmaptool.count\tmaptool.count\t1")));
        assertEquals(List.of("RAW_ID"), rules(List.of("chat\t0\tmaptool.item\tmaptool.item\t4\tminecraft:stone")));
        assertEquals(List.of("RAW_ID", "LABEL_MISSING"), rules(List.of("chat\t0\tmaptool.missing\tminecraft:stone")));
    }

    @Test
    void anExceptionNeedsARuleAndAReason() {
        List<String> message = List.of("chat\t0\t\tviewer: 1 entries");
        assertEquals(List.of("SETTING_KEY", "PLURAL"),
                rules(message, "LABEL_MISSING | ^viewer: | a viewer wrote it"));
        assertThrows(IllegalArgumentException.class, () -> rules(message, "LABEL_MISSING | ^viewer: | "));
        assertThrows(IllegalArgumentException.class, () -> rules(message, "LABEL | ^viewer: | a viewer wrote it"));
    }

    private static List<String> rules(List<String> lines, String... exceptions) {
        return new MessageRules("MapTool", Map.of("maptool.hidden", "HUD hidden.", "maptool.count", "[MapTool] %s maps",
                "maptool.item", "[MapTool] 100%% of %2$s", "config.maptool.gap", "Gap"), MessageRules.Allowed.parse(List.of(exceptions)))
                .findings(lines.stream().map(MessageRules.Message::parse).toList()).stream()
                .map(finding -> finding.substring(1, finding.indexOf(']'))).toList();
    }
}
