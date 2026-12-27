package io.github.brainage04.minecraftmodconventions.gradle.quality;

import io.github.brainage04.minecraftmodconventions.gradle.quality.CodeConventionsScanner.Finding;
import io.github.brainage04.minecraftmodconventions.gradle.quality.CodeConventionsScanner.Rule;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConfigKeysTest {
    private static final String CONFIG = """
            public final class SimpleTPAConfig {
                public static final String AUTO_ACCEPT_KEY = "auto_accept";
                @SerializedName(AUTO_ACCEPT_KEY)
                private boolean autoAccept = true;
            }
            """;

    private static List<Integer> hits(String config, String source) {
        List<Finding> findings = new CodeConventionsScanner("fixture", ConfigKeys.read(List.of(config, source)))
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
                    boolean allowTeleport, warnFirst = check(1, 2), quiet;
                    Supplier<Map<String, Integer>> perWarp = () -> new HashMap<String, Integer>(), perHome;
                    static int lastSave;
                    transient int dirtyCount;
                    void setShow(int newValue) { int localValue = newValue; }
                    record Limits(int maximumHomes, Map<String, Integer> perWorld) {}
                }
                """, "class Home { @SerializedName(\"home_name\") String homeName; }"));

        assertEquals(Set.of("auto_accept", "limit_ore", "showDate", "enabled", "allowTeleport", "warnFirst", "quiet",
                "perWarp", "perHome", "maximumHomes", "perWorld"), keys.keys());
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
                    void tell(ServerPlayer player, String text) { player.sendSystemMessage(Component.literal(text)); }
                }
                """));
    }

    @Test
    void reportsTextThatReachesAMessageThroughAVariableAConstantOrAMethod() {
        assertEquals(List.of(2, 4, 9, 14), hits(CONFIG, """
                class Replies {
                    static final String HINT = "Turn on auto_accept first";
                    void reply() {
                        String text = "auto_accept is off";
                        source.sendFailure(Component.literal(text + HINT + reason(state)));
                    }
                    String reason(State state) {
                        return switch (state) {
                            case OFF -> "auto_accept is off";
                            case ON -> "on";
                        };
                    }
                    void help() {
                        page.line("Uses auto_accept");
                    }
                }
                """));
    }

    @Test
    void textThatNoMessageShowsMayNameKeys() {
        assertEquals(List.of(), hits(CONFIG, """
                class Store {
                    void load() {
                        String sql = "SELECT auto_accept FROM preferences";
                        database.run(sql, "auto_accept = 1");
                        boolean instant = properties.getProperty("auto_accept", "true").equals("true");
                        FEEDBACK.success(player, "Instant: %s", instant);
                        player.sendSystemMessage(Component.literal("Loaded"));
                    }
                }
                """));
    }

    @Test
    void theSameVariableNameInAnotherMethodIsNotPlayerText() {
        assertEquals(List.of(3), hits(CONFIG, """
                class Store {
                    void reply() {
                        String text = "auto_accept is off";
                        FEEDBACK.success(player, text);
                    }
                    void load() {
                        String text = "SELECT auto_accept FROM preferences";
                        database.run(text);
                    }
                }
                """));
    }

    @Test
    void onlyTheArgumentThatAHelperShowsIsPlayerText() {
        assertEquals(List.of(4), hits(CONFIG, """
                class Replies {
                    void reply() {
                        tell("auto_accept", "Instant requests are off");
                        Replies.tell("instant", "auto_accept is off");
                    }
                    static void tell(String key, String text) {
                        lastKey = key;
                        player.sendSystemMessage(Component.literal(text));
                    }
                }
                """));
    }

    @Test
    void anOverloadThatShowsNothingIsNotPlayerText() {
        assertEquals(List.of(4), hits(CONFIG, """
                class Replies {
                    void reply() {
                        tell("auto_accept", true);
                        tell("auto_accept is off");
                    }
                    static void tell(String text) { player.sendSystemMessage(Component.literal(text)); }
                    static void tell(String key, boolean on) { saved.put(key, on); }
                }
                """));
    }

    @Test
    void theSameVariableNameInAnOverloadIsNotPlayerText() {
        assertEquals(List.of(3), hits(CONFIG, """
                class Store {
                    void reply(int homes) {
                        String text = "auto_accept is off";
                        FEEDBACK.success(player, text);
                    }
                    void reply(String home) {
                        String text = "SELECT auto_accept FROM preferences";
                        database.run(text);
                    }
                }
                """));
    }

    @Test
    void theSameVariableNameInASiblingBlockIsNotPlayerText() {
        assertEquals(List.of(7), hits(CONFIG, """
                class Store {
                    void reply(boolean loading) {
                        if (loading) {
                            String text = "auto_accept";
                            store(text);
                        } else {
                            String text = "auto_accept is off";
                            FEEDBACK.success(player, text);
                        }
                    }
                }
                """));
    }

    @Test
    void aHelperWithVariableArgumentsShowsItsText() {
        assertEquals(List.of(3, 4), hits(CONFIG, """
                class Replies {
                    void reply() {
                        tell("auto_accept is off");
                        tell("auto_accept is %s for %s", "off", name);
                    }
                    static void tell(String text, Object... values) {
                        player.sendSystemMessage(Component.literal(text.formatted(values)));
                    }
                }
                """));
    }

    @Test
    void aStaticallyImportedSerializedNameIsAKey() {
        ConfigKeys keys = ConfigKeys.read(List.of("""
                import static example.Keys.AUTO;
                class ModConfig { @SerializedName(AUTO) boolean autoAccept; }
                """, "class Keys { static final String AUTO = \"auto_accept\"; }"));

        assertEquals(Set.of("auto_accept"), keys.keys());
    }

    @Test
    void staticImportsOfAHelperATextAndAKeyArePlayerText() {
        String replies = """
                class Replies {
                    static final String HINT = "Turn on auto_accept first";
                    static void tell(String text) { player.sendSystemMessage(Component.literal(text)); }
                }
                """;
        String caller = """
                import static example.Replies.HINT;
                import static example.Replies.tell;
                import static example.SimpleTPAConfig.AUTO_ACCEPT_KEY;
                class Caller {
                    void reply() {
                        tell("auto_accept is off");
                        tell(HINT);
                        tell(AUTO_ACCEPT_KEY);
                    }
                }
                """;
        String unrelated = """
                class Store {
                    void load() { tell("auto_accept is off"); }
                    void tell(String text) { database.run(text); }
                }
                """;
        ConfigKeys keys = ConfigKeys.read(List.of(CONFIG, replies, caller, unrelated));

        assertEquals(List.of(2), lines(keys, replies));
        assertEquals(List.of(6, 8), lines(keys, caller));
        assertEquals(List.of(), lines(keys, unrelated));
    }

    @Test
    void aLocalHidesOnlyTheUnqualifiedName() {
        String keyNames = """
                class Keys {
                    static final String autoAccept = "auto_accept";
                    static final String hint = "Turn on auto_accept first";
                }
                """;
        String caller = """
                class Caller {
                    void reply(boolean autoAccept, String hint) {
                        FEEDBACK.success(source, "Instant: %s", autoAccept);
                        FEEDBACK.success(source, Keys.autoAccept);
                        FEEDBACK.success(source, Keys.hint);
                    }
                }
                """;
        ConfigKeys keys = ConfigKeys.read(List.of(CONFIG, keyNames, caller));

        assertEquals(List.of(4), lines(keys, caller));
        assertEquals(List.of(2, 3), lines(keys, keyNames));
    }

    @Test
    void aFieldBehindAParameterOfTheSameNameIsPlayerText() {
        assertEquals(List.of(4), hits(CONFIG, """
                class Replies {
                    String hint;
                    void reply(String hint) {
                        this.hint = hint == null ? "Turn on auto_accept" : hint;
                        FEEDBACK.success(source, this.hint);
                    }
                }
                """));
    }

    private static List<Integer> lines(ConfigKeys keys, String source) {
        return keys.inPlayerText(JavaTokens.lex(source).tokens()).stream().map(ConfigKeys.Mention::line).toList();
    }

    @Test
    void textChosenByAComparisonOrAppendedIsPlayerText() {
        assertEquals(List.of(3, 5), hits(CONFIG, """
                class Replies {
                    void reply() {
                        String text = mode == OFF ? "auto_accept is off" : "Ready";
                        if (warn) {
                            text += " Turn on auto_accept";
                        }
                        FEEDBACK.success(source, text);
                    }
                }
                """));
    }

    @Test
    void aKeyThatIsAnEnglishWordCountsOnlyInQuotes() {
        assertEquals(List.of(5), hits("class ModConfig { boolean enabled; }", """
                class Replies {
                    void reply() {
                        FEEDBACK.success(source, "Teleports are enabled.");
                        FEEDBACK.success(source, "enabled");
                        FEEDBACK.success(source, "Set 'enabled' first");
                    }
                }
                """));
    }

    @Test
    void aSuggestionToRunTheConfigCommandDoesNotExcuseTheRestOfTheReply() {
        assertEquals(List.of(3, 4), hits(CONFIG, """
                class Replies {
                    void reply() {
                        FEEDBACK.failure(source, "auto_accept is off. Ask an admin to use /simpletpa config");
                        FEEDBACK.failure(source, "Ask an admin to use /simpletpa config auto_accept enable");
                    }
                }
                """));
    }

    @Test
    void onlyTheConfigCommandInAHelpLineMayNameKeys() {
        assertEquals(List.of(5, 6, 7, 8, 9, 10), hits(CONFIG, """
                class Help {
                    void show() {
                        help.line("/simpletpa config auto_accept [status|enable]");
                        help.line("/simpletpa config auto_accept [status] - show whether requests are instant");
                        help.line("/simpletpa config auto_accept - show auto_accept - more help");
                        help.line("/simpletpa configure auto_accept");
                        help.line("/simpletpa config status\\nTurn on auto_accept");
                        help.line("/simpletpa config status: toggles auto_accept");
                        help.line("/simpletpa config status is about auto_accept");
                        FEEDBACK.success(source, "/simpletpa config auto_accept is now on");
                        help.line("Settings:\\n  /simpletpa config auto_accept enable");
                        help.line(\"""
                            /simpletpa config auto_accept [status]
                            \""");
                    }
                }
                """));
    }

    @Test
    void logsAndExceptionsMayNameKeysButCommandRepliesMayNot() {
        assertEquals(List.of(2), hits(CONFIG, """
                class SimpleTPAConfigCommand {
                    void reply() { FEEDBACK.success(source, "auto_accept is now on"); }
                }
                """));
        assertEquals(List.of(4), hits(CONFIG, """
                class ModCommands {
                    void register() {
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
        assertEquals(List.of(4), hits(CONFIG, """
                class ReplyConfig {
                    void save() {
                        properties.store(writer, "auto_accept: accept at once");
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
                        FEEDBACK.neutral(player, "Turn on auto_accept first");
                        FEEDBACK.neutral(player, "Turn on auto_accept_all or options.auto_accept first");
                    }
                }
                """));
    }

    @Test
    void namesMustCoverSettingsAndRulesInTheModNamespace() {
        ConfigKeys keys = ConfigKeys.read(List.of(CONFIG, """
                class Rules {
                    static final GameRuleSet RULES = new GameRuleSet(ID);
                    static final GameRule<Boolean> COOLDOWN = RULES.bool("disable_attack_cooldown", CATEGORY, false);
                }
                """));
        assertEquals(2, keys.missingNames("fixture", Map.of()).size());
        assertEquals(2, keys.missingNames("fixture", Map.of("config.fixture.auto_accept", " ",
                "gamerule.fixture.disable_attack_cooldown", "disable_attack_cooldown")).size());
        assertEquals(List.of(), keys.missingNames("fixture", Map.of("config.fixture.auto_accept", "Auto Accept",
                "gamerule.fixture.disable_attack_cooldown", "Disable Attack Cooldown")));
    }

    @Test
    void aNestedConfigReadsTheConstantsOfItsOuterClass() {
        ConfigKeys keys = ConfigKeys.read(List.of("""
                final class ExampleConfig {
                    private static final String LIMIT_KEY = "maximum_homes";
                    private static final class Settings {
                        @SerializedName(LIMIT_KEY) private int limit;
                    }
                }
                """));
        assertEquals(Set.of("maximum_homes"), keys.keys());
    }

    @Test
    void aSerializedNameThatCannotBeReadFails() {
        for (String name : List.of("Other.KEY", "\"auto\" + SUFFIX", "SUFFIX + SUFFIX", "JOINED")) {
            assertThrows(IllegalArgumentException.class, () -> ConfigKeys.read(List.of("""
                    final class ExampleConfig {
                        private static final String SUFFIX = "_accept";
                        private static final String JOINED = "auto" + SUFFIX;
                        @SerializedName(%s) private boolean autoAccept;
                    }
                    """.formatted(name))), name);
        }
    }

    @Test
    void anInternalFieldOfAConfigClassNeedsNoName() {
        ConfigKeys keys = ConfigKeys.read(List.of("""
                final class ExampleConfig {
                    @SerializedName("auto_accept") private boolean autoAccept;
                    private final Path file;
                    private boolean readable;
                }
                """));
        assertEquals(1, keys.missingNames("fixture", Map.of()).size());
    }

    @Test
    void languageFileValuesIncludeConfigCommandEntries() {
        ConfigKeys keys = ConfigKeys.read(List.of(CONFIG));

        assertEquals(List.of(new ConfigKeys.Mention(3, "auto_accept"), new ConfigKeys.Mention(4, "auto_accept")), keys.inLanguageFile("""
                {
                  "simpletpa.auto_accept": "Accept at once",
                  "simpletpa.no_effect": "No effect while \\"auto_accept\\" is off",
                  "commands.simpletpa.config.changed": "auto_accept is now %s"
                }
                """));
        assertEquals(List.of(new ConfigKeys.Mention(1, "auto_accept")), keys.inLanguageFile(
                "{\"a\":\"Accept\",\"b\":\"Turn on auto_accept first\"}"));
        assertEquals(List.of(new ConfigKeys.Mention(1, "auto_accept")), keys.inLanguageFile(
                "{\"reply\":\"/simpletpa config auto_accept is now on\"}"));
    }
}
