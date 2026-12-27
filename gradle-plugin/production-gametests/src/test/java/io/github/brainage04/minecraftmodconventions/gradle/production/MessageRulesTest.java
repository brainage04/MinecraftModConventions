package io.github.brainage04.minecraftmodconventions.gradle.production;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

class MessageRulesTest {
    private static final Set<String> COLOUR_RULES = Set.of("YELLOW", "COLORS");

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
            chat       | [MapTool] One\\n  Two                                     | INDENTED
            action bar | One\\n  Two                                               |
            """)
    void findsTextThatIsNotFitForPlayers(String kind, String text, String rule) {
        assertEquals(rule == null ? List.of() : List.of(rule.split(" ")), rules(List.of(kind + "\t0\t" + text)));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            §7[MapTool] §fNo map is open.                                       |
            §7[MapTool] Nothing has a colour.                                   |
            §7[MapTool] §eNo map is open.                                       | YELLOW
            §7[MapTool] §eCreated map §bOne                                     | YELLOW
            §7[MapTool] §fSaved.\\n§ePick the next one.                        | YELLOW
            §7[MapTool] §6No map is open.                                       | YELLOW
            §7[MapTool] §f64 §e[Enchanted Book]                                 | YELLOW
            §7[MapTool] §f64 §*[Enchanted Book]                                 |
            §7[MapTool] Items:\\n- §f64 §*[Enchanted Book]\\n[Clock]            |
            §7[MapTool] Items:\\n- Clock                                        | COLORS
            §7[MapTool] Items:\\n- §fClock enabled                              | COLORS
            §7[MapTool] Items:\\n§a- Clock                                      | COLORS
            §7[MapTool] Items:\\n§c[Remove]                                    | COLORS
            §7[MapTool] §a/maptool next - opens the next map                    | COLORS
            §7[MapTool] Items:\\n- §c[Remove]                                  | COLORS
            §7[MapTool] Items:\\n- §fClock §7with grey text                    | COLORS
            §7[MapTool] Items:\\n- §aClock                                     | COLORS
            §7[MapTool] Items:\\n- §fClock §a(minecraft:clock)                 | COLORS
            §7[MapTool] Items:\\n- §fClock §7(minecraft:clock) §b[Remove]      |
            §7[MapTool] Items:\\n- §fClock: One\\n§7- Gap: §f4                |
            §7[MapTool] Items:\\n- §fPanel: On                                 | COLORS
            §7[MapTool] Items:\\n- §fThe panel is Off.                         | COLORS
            §7[MapTool] Items:\\n- §fThe panel is §cOff§f.                     |
            §7[MapTool] Panel: §fON                                             | COLORS
            §7[MapTool] §fThe panel is OFF                                      | COLORS
            §7[MapTool] §fPanel Disabled                                        | COLORS
            §7[MapTool] §aSaved 3 maps.                                         |
            §7[MapTool] §cUnknown map: One                                      |
            [MapTool] §aSaved 3 maps.                                           | COLORS
            §7[MapTool] Gap: §f4                                                |
            §7[MapTool] Gap: §f4   §7Panel: §aOn   §7Sound: §cOff §f(muted)     |
            §7[MapTool] Gap: §f4   Panel: §aOn                                  | COLORS
            §7[MapTool] Gap: 4                                                  | COLORS
            §7[MapTool] §fGap: 4                                                | COLORS
            §7[MapTool] §aMax. Gap: 4                                           | COLORS
            §7[MapTool] Panel: §cOn                                             | COLORS
            §7[MapTool] Panel: §fenabled                                        | COLORS
            §7[MapTool] Best Trade: §*Mending                                   |
            §7[MapTool] Next: §b/maptool next                                   |
            §7[MapTool] Next: §f/maptool next                                   | COLORS
            §7[MapTool] §fThe panel is Off.                                     | COLORS
            §7[MapTool] §fThe panel is now §cOff§f.                             |
            §7[MapTool] §fThe panel is now enabled.                             | COLORS
            §7[MapTool] Maps:\\n- §fOne §b[Open] [Delete]\\n§b[New map]        |
            §7[MapTool] Guide: §bhttps://example.com                             |
            §7[MapTool] §aThe panel is now enabled.                             | COLORS
            §7[MapTool] §fPanel disabled                                        | COLORS
            §7[MapTool] §cThe map is disabled.                                  |
            §7[MapTool] §aThe panel is now Off.                                 | COLORS
            §7[MapTool] §aThe panel is now §cOff§a.                             |
            §7[MapTool] §aThe panel is ON.                                      | COLORS
            §7[MapTool] §cThe panel is now On.                                  | COLORS
            §7[MapTool] §cThe limit is 10.                                      |
            §7[MapTool] §aMaps:                                                 | COLORS
            §7[MapTool] §cThese maps are locked:\\n§7- §fOne                    |
            §7[MapTool] About §*Fortune§7:                                      |
            §7[MapTool] About §fFortune§7:                                      |
            §7[MapTool] About §aFortune§7:                                      | COLORS
            §7[MapTool] Best Trade: Mending                                     | COLORS
            §7[MapTool] §9No map is open.                                       | COLORS
            §7[MapTool] §bNo map is open.                                       | COLORS
            §7[MapTool] §2Saved One.\\n§2Saved Two.                            | COLORS
            §7[MapTool] §fOpen it with §b/maptool next§f.                       |
            §7[MapTool] §fMaps:                                                 | COLORS
            §7[MapTool] Maps:\\n§f- One                                        | COLORS
            §7[MapTool] Maps:\\n- §fOne [Open]                                 | COLORS
            §7[MapTool] Maps:\\n- §fOne\\n[New map]                           | COLORS
            §7[MapTool] §b/maptool next§f - opens the next map                  |
            §7[MapTool] §f/maptool next - opens the next map                    | COLORS
            §7[MapTool] §b/maptool next - opens the next map                    | COLORS
            §7[MapTool] §aSaved One.\\nSaved Two.                              | COLORS
            §7[MapTool] §aSaved One.\\n§cTwo is locked.                        |
            §7[MapTool] Trade 1/2: One → §fTwo for §79 → §f7 Maps              |
            §7[MapTool] Trade 1/2: One\\n→ §fTwo                              |
            §7[MapTool] Trade 1/2: One for 9 Maps (unchanged)                   |
            §7[MapTool] Trade 1/2: §fOne for 9 Maps (gone)                      | COLORS
            §7[MapTool] Trade 1/2: One → Two                                    | COLORS
            §7[MapTool] Trade 1/2: One §fTwo → Three                            | COLORS
            §7[MapTool] Trade 1/2: One for 9 Maps (each)                        | COLORS
            §7[MapTool] Trade 1/2: One → Two for 9 → §f7 Maps                  | COLORS
            §7[MapTool] Trade 1/2: One →                                        | COLORS
            §7[MapTool] Trade 1/2: §fOne §7→ §fTwo                             | COLORS
            """)
    void findsAnswersWithoutTheSharedColours(String text, String rule) {
        assertEquals(rule == null ? List.of() : List.of(rule), found(List.of("chat\t0\t" + text)).toList());
    }

    @Test
    void theLinesOfOneCommandShareOneAnswer() {
        assertEquals(List.of("COLORS"), found(List.of("chat\t7\t§7[MapTool] §aSaved One.", "chat\t7\t§aSaved Two.")).toList());
        assertEquals(List.of(), found(List.of("chat\t7\t§7[MapTool] §aSaved One.", "chat\t8\t§7[MapTool] §aSaved Two.")).toList());
        assertEquals(List.of(), found(List.of("chat\t-7\t§7[MapTool] §aSaved One.", "chat\t-7\t§7[MapTool] §aSaved Two.")).toList());
        assertEquals(List.of("COLORS"), found(List.of("chat\t-7\t§7[MapTool] §aSaved One.", "chat\t-7\t§aSaved Two.")).toList());
        assertEquals(List.of(), found(List.of("title\t7\t§eOne: 1")).toList());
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
    void aJoinedPlayersNameIsNotASettingKey() {
        String join = "player\t0\tspawnFriend";
        String reply = "chat\t0\t[MapTool] Teleported to spawnFriend's spawn.";
        assertEquals(List.of(), rules(List.of(join, reply)));
        assertEquals(List.of("SETTING_KEY"), rules(List.of(reply)));
        assertEquals(List.of("SETTING_KEY"), rules(List.of(join, "chat\t0\t[MapTool] For spawnFriend set spawnFriendLimit.")));
        assertEquals(List.of("SETTING_KEY"), rules(List.of(join, "chat\t0\t[MapTool] spawnFriend: 4")));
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
        return found(lines, exceptions).filter(rule -> !COLOUR_RULES.contains(rule)).toList();
    }

    private static Stream<String> found(List<String> lines, String... exceptions) {
        return new MessageRules("MapTool", Map.of("config.maptool.gap", "Max. Gap"), MessageRules.Allowed.parse(List.of(exceptions)))
                .findings(lines.stream().map(MessageRulesTest::message).toList()).stream()
                .map(finding -> finding.substring(1, finding.indexOf(']')));
    }

    /** A collected line, whose text starts each colour with its code, as in {@code §7[MapTool] §fGap}. */
    private static MessageRules.Message message(String line) {
        String[] fields = line.split("\t");
        StringBuilder text = new StringBuilder();
        StringBuilder colours = new StringBuilder();
        char colour = MessageCollector.NO_COLOUR;
        for (int index = 0; index < fields[2].length(); index++) {
            char character = fields[2].charAt(index);
            if (character == '§') {
                colour = fields[2].charAt(++index);
                continue;
            }
            text.append(character);
            if (character == '\\') {
                text.append(fields[2].charAt(++index));
            }
            colours.append(colour);
        }
        return MessageRules.Message.parse(String.join("\t", fields[0], fields[1], text, colours));
    }
}
