package io.github.brainage04.minecraftmodconventions.gradle.quality;

import io.github.brainage04.minecraftmodconventions.gradle.quality.CodeConventionsScanner.Finding;
import io.github.brainage04.minecraftmodconventions.gradle.quality.CodeConventionsScanner.Rule;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConfigKeysTest {
    private static final String CONFIG = """
            public final class SimpleTPAConfig {
                public static final String AUTO_ACCEPT_KEY = "auto_accept";
                @SerializedName(AUTO_ACCEPT_KEY)
                private boolean autoAccept = true;
            }
            """;

    private static List<Integer> hits(String config, String source) {
        List<Finding> findings = new CodeConventionsScanner("fixture", ConfigKeys.read(List.of(config)))
                .scan(List.of(source.split("\n", -1)));
        return findings.stream().filter(finding -> finding.rule() == Rule.CONFIG_KEY_TEXT).map(Finding::line).toList();
    }

    @Test
    void readsSerializedNamesFieldNamesAndRecordComponentsOfConfigTypes() {
        ConfigKeys keys = ConfigKeys.read(List.of(CONFIG, """
                class ModConfig {
                    @SerializedName("limit_ore") public int maxOre = Math.max(1, 2);
                    @ConfigEntry.Gui.Tooltip public Map<String, Integer> showDate = new HashMap<>();
                    public boolean enabled = true;
                    static int lastSave;
                    transient int dirtyCount;
                    void setShow(int newValue) { int localValue = newValue; }
                    record Limits(int maximumHomes, Map<String, Integer> perWorld) {}
                }
                """, "class Home { @SerializedName(\"home_name\") String homeName; }"));

        assertEquals(Set.of("auto_accept", "limit_ore", "showDate", "maximumHomes", "perWorld"), keys.keys());
    }

    @Test
    void reportsTheTwoSimpleTpaRepliesAndPassesTheirPlainWording() {
        assertEquals(List.of(3, 5), hits(CONFIG, """
                class TPAutoAcceptCommand {
                    void reply() {
                        SimpleTPA.FEEDBACK.neutral(owner, "It has no effect while auto_accept is disabled in the config.");
                        SimpleTPA.FEEDBACK.success(owner,
                                "%s can now instantly teleport to you when auto_accept is enabled in the config.", name);
                    }
                }
                """));
        assertEquals(List.of(), hits(CONFIG, """
                class TPAutoAcceptCommand {
                    void reply() {
                        SimpleTPA.FEEDBACK.neutral(owner, "It has no effect while auto-accept is turned off on this server.");
                    }
                }
                """));
    }

    @Test
    void reportsAKeyInAHelperAConstantAndABareLiteral() {
        assertEquals(List.of(3, 4, 5), hits(CONFIG, """
                class Replies {
                    void reply() {
                        tell(player, "Turn on auto_accept first");
                        source.sendSuccess(() -> Component.literal(SimpleTPAConfig.AUTO_ACCEPT_KEY), false);
                        player.sendSystemMessage(Component.literal("auto_accept"));
                    }
                }
                """));
    }

    @Test
    void theConfigCommandItsHelpLogsAndExceptionsMayNameKeys() {
        assertEquals(List.of(), hits(CONFIG, """
                class SimpleTPAConfigCommand {
                    void reply() { FEEDBACK.success(source, "auto_accept is now on"); }
                }
                """));
        assertEquals(List.of(), hits(CONFIG, """
                class ModCommands {
                    void register() {
                        help.line("/simpletpa config auto_accept [status] - show whether requests are instant");
                        root.then(literal("config").then(literal("auto_accept").executes(context ->
                                FEEDBACK.success(source, "auto_accept is on"))));
                        SimpleTPA.LOGGER.warn("auto_accept is not a boolean");
                        LoggerFactory.getLogger("SimpleTPA").warn("auto_accept is not a boolean");
                        throw new JsonParseException("auto_accept must be true or false");
                    }
                }
                """));
    }

    @Test
    void aConfigClassMayDescribeItsKeysButNotInAMessage() {
        assertEquals(List.of(5), hits(CONFIG, """
                class SimpleTPAConfig {
                    void save() {
                        properties.store(writer, "auto_accept: accept at once");
                        // The next line reaches a player.
                        player.sendSystemMessage(Component.literal("Set auto_accept first"));
                    }
                }
                """));
    }

    @Test
    void aReasonSilencesAHitAndLongerNamesAreNotTheKey() {
        assertEquals(List.of(), hits(CONFIG, """
                class Replies {
                    void reply() {
                        // convention: the settings screen shows the key
                        tell(player, "Turn on auto_accept first");
                        tell(player, "Turn on auto_accept_all or options.auto_accept first");
                    }
                }
                """));
    }

    @Test
    void languageFileValuesAreReadAndConfigCommandEntriesPass() {
        ConfigKeys keys = ConfigKeys.read(List.of(CONFIG));

        assertEquals(List.of(new ConfigKeys.Mention(3, "auto_accept")), keys.inLanguageFile(List.of(
                "{",
                "  \"simpletpa.auto_accept\": \"Accept at once\",",
                "  \"simpletpa.no_effect\": \"No effect while \\\"auto_accept\\\" is off\",",
                "  \"commands.simpletpa.config.changed\": \"auto_accept is now %s\"",
                "}")));
    }
}
