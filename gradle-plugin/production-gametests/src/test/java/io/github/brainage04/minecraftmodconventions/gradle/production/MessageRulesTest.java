package io.github.brainage04.minecraftmodconventions.gradle.production;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Set;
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
            chat       | [MapTool] Use /maptool give whenever minecraft:stone falls | RAW_ID
            chat       | [MapTool] config.maptool.gone                             | RAW_ID
            chat       | [MapTool] Use /maptool give when minecraft:stone appears  | RAW_ID
            chat       | [MapTool] Use /maptool give and minecraft:stone appears   | RAW_ID
            chat       | [MapTool] Selected minecraft:11                           | RAW_ID
            chat       | [MapTool] Selected songs:11_remix                         | RAW_ID
            chat       | [MapTool] Selected songs:11                               | RAW_ID
            chat       | [MapTool] Selected minecraft:1234                         | RAW_ID
            chat       | [MapTool] Selected songs.pack:11                          | RAW_ID
            chat       | [MapTool] Selected c:11                                   | RAW_ID
            chat       | [MapTool] Joined mc.example.com:25565                     |
            chat       | [MapTool] Marked x:12 z:-4                                |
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
            chat       | [MapTool] Use /maptool to change maximumHomes              | SETTING_KEY
            chat       | [MapTool] Use /maptool help. Then change maximumHomes     | SETTING_KEY
            chat       | [MapTool] Created map 'base_1'.                           |
            chat       | [MapTool] The log says why: config/map_tool.json          |
            chat       | [MapTool] Saved vanilla_items_8x8.webp                    |
            chat       | [MapTool] 1 entries                                       | PLURAL
            chat       | [MapTool] all 1 map chunks received                       | PLURAL
            chat       | [MapTool] 11 entries, level 1 is next                     |
            chat       | [MapTool] Use /maptool to list 1 entries                  | PLURAL
            chat       | [MapTool] 1 bonus, 1 status, 1 axis, 1 series, 1 of 4 maps |
            chat       | [MapTool] 1 grass block                                   |
            chat       | minecraft:stone                                           | RAW_ID LABEL_MISSING
            chat       | HUD hidden.                                               | LABEL_MISSING
            action bar | HUD hidden.                                               |
            title      | 1 slots                                                   | PLURAL
            chat       | [MapTool] MapTool: exploring                              | LABEL_REPEATED
            chat       | [MapTool] MapTools found                                  |
            chat       | [MapTool] One\\n[MapTool] Two                            | LABEL_REPEATED
            """)
    void findsTextThatIsNotFitForPlayers(String kind, String text, String rule) {
        assertEquals(rule == null ? List.of() : List.of(rule.split(" ")), rules(List.of(kind + "\t0\t" + text)));
    }

    @Test
    void oneAnswerCarriesTheLabelOnce() {
        assertEquals(List.of("LABEL_REPEATED"), rules(List.of("chat\t7\t[MapTool] One", "chat\t7\t[MapTool] Two")));
        assertEquals(List.of(), rules(List.of("chat\t7\t[MapTool] One", "chat\t8\t[MapTool] Two")));
        assertEquals(List.of(), rules(List.of("chat\t7\t[MapTool] One", "chat\t7\tTwo")));
        assertEquals(List.of("LABEL_MISSING"), rules(List.of("chat\t0\t[MapTool] One", "chat\t0\tTwo")));
        assertEquals(List.of(), rules(List.of("chat\t-7\t[MapTool] One", "chat\t-7\tTwo", "chat\t-7\t[MapTool] Three")));
        assertEquals(List.of("LABEL_REPEATED"), rules(List.of("chat\t7\t[MapTool] One", "chat\t7\t[MapTool] One")));
        assertEquals(List.of("LABEL_MISSING"), rules(List.of("action bar\t7\t[MapTool] One", "chat\t7\tTwo")));
        assertEquals(List.of(), rules(List.of("action bar\t7\t[MapTool] One", "chat\t7\t[MapTool] Two")));
    }

    @Test
    void anExceptionNeedsARuleAndAReason() {
        List<String> message = List.of("chat\t0\tviewer: 1 entries");
        assertEquals(List.of("SETTING_KEY", "PLURAL"),
                rules(message, "LABEL_MISSING | ^viewer: | a viewer wrote it"));
        assertThrows(IllegalArgumentException.class, () -> rules(message, "LABEL_MISSING | ^viewer: | "));
        assertThrows(IllegalArgumentException.class, () -> rules(message, "LABEL_MISSING |  | a viewer wrote it"));
        assertThrows(IllegalArgumentException.class, () -> rules(message, "LABEL | ^viewer: | a viewer wrote it"));
    }

    private static List<String> rules(List<String> lines, String... exceptions) {
        return new MessageRules("MapTool", Set.of("config.maptool.gap"), MessageRules.Allowed.parse(List.of(exceptions)))
                .findings(lines.stream().map(MessageRules.Message::parse).toList()).stream()
                .map(finding -> finding.substring(1, finding.indexOf(']'))).toList();
    }
}
