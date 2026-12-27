package io.github.brainage04.minecraftmodconventions.gradle.production;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

final class MessageRules {
    private static final String WORD = "[a-z][A-Za-z0-9]*";
    /** Neither a coordinate, as in x:12, nor a port, as in localhost:25565 or mc.example.com:25565. */
    private static final String NUMBERED_ID = "(?!(?:localhost|[xyz]|[a-z0-9-]+(?:\\.[a-z0-9-]+)+(?=:[0-9]{4})):)[a-z][a-z0-9_.-]*:[0-9]+\\b";
    private static final String ID = "(?:[a-z][a-z0-9_.-]*:[0-9]*[a-z_][a-z0-9_./-]*|" + NUMBERED_ID + ")";
    /** {@code Iron Ore (minecraft:iron_ore)}, where the player types the id and reads the name. */
    private static final Pattern NAMED = Pattern.compile(
            "([A-Z][\\w' -]*) \\((" + ID + "|[a-z][a-z0-9_]*)\\)");
    private static final Pattern RAW_ID = Pattern.compile(
            "(?<![\\w./-])" + ID
                    + "|(?<![\\w./-])(?:block|item|entity|effect|enchantment|biome|config|gamerule|key|commands?|gui|chat)"
                    + "\\.[a-z0-9_-]+\\.[a-z0-9_.-]+");
    /** Quoted text is a name that a player chose, such as {@code Created home 'base_1'}. */
    private static final Pattern KEY_IN_TEXT = Pattern.compile(
            "(?<![\\w./:'\"-])(?:[a-z][a-z0-9]*(?:_[a-z0-9]+)+|[a-z][a-z0-9]*[A-Z][A-Za-z0-9]*)(?!\\w|[./:-]\\w)");
    private static final Pattern KEY_AT_LINE_START = Pattern.compile("(?m)^" + WORD + "(?=: | = )");
    /** The translation of a setting's name, whose last part is the setting's key. */
    private static final Pattern SETTING_TRANSLATION = Pattern.compile("(?:.*\\.)?(?:config|settings?|options?)\\..*?([^.]+)");
    private static final Pattern ONE_OF_MANY = Pattern.compile(
            "(?<![\\w.,:/#-])(?<!\\d )1 (?:(?!(?:of|in|at|on|to|for|and|or|is|was|has|does)\\b)[a-z]+ )?"
                    + "(?!(?:is|was|has|does|less|times|always|series|species)\\b)[a-z]*(?:[a-hj-rtv-z]s|menus)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final String JOINING_WORD = "(?i:to|for|and|or|in|on|with|from|if|the|a|an|then|is|was|again|first|shows"
            + "|lists|when|whenever|while|until|because|after|before|as|once|by|at|of|so|but|which|that|instead|unless"
            + "|although|though|whether|since|than|into|without|where|any|all|each|every|this|your|you|it|not|now)\\b";
    /** A command that the message tells the player to type. Its words may be keys, but an id still needs its name. */
    private static final Pattern COMMAND = Pattern.compile(
            "(?<![\\w/])/[a-z][\\w:-]*(?: (?!" + JOINING_WORD + ")[A-Za-z0-9_<>|\\[\\]*-]+(?:\\.\\w+)*)*");

    /** The colours that BrainageLib's AnswerRows gives an answer. */
    private static final String GREY = "7";
    private static final String WHITE = "f" + MessageCollector.NO_COLOUR;
    private static final String AQUA = "b";
    /** A value can be a link. */
    private static final String VALUE = WHITE + AQUA + MessageCollector.GAME_COLOUR;
    /** Words in brackets: a link, or an item in the game's colour. */
    private static final String LINK = AQUA + MessageCollector.GAME_COLOUR;
    private static final Set<String> STATE_WORDS = Set.of("on", "off", "enabled", "disabled");
    private static final String GREEN = "a";
    private static final String RED = "c";
    /** Yellow and gold. */
    private static final String YELLOW = "e6";
    /** What no line of an answer is written in. */
    private static final String FOREIGN = "01234589d#";
    /** AnswerRows puts this between two pairs of one line. */
    private static final String CELL_GAP = "   ";
    /** A name and its value, such as {@code Ore Limit: 128}. */
    private static final Pattern ROW = Pattern.compile("[^:.]+: \\S.*");
    /** What a value was before, such as {@code Price: 9 → 7}, is grey up to the arrow. */
    private static final char ARROW = '\u2192';
    private static final Pattern NEW_VALUE = Pattern.compile("(?:new ?)*(?:(?:old )+arrow (?:new ?)+)*");
    /** The notes of a value that is grey because it is not new. */
    private static final Set<String> OLD_NOTES = Set.of(" (unchanged)", " (gone)");
    private static final Pattern INDENT = Pattern.compile("(?m)^\\h+\\S");
    private static final Pattern CELL = Pattern.compile(
            "(?<name>[^:]+: )(?<value>\\S.*?)(?<note> \\([^()]*\\))?(?<link> /\\S.*)?");
    /** The same in a sentence, such as {@code Vein Mining is On.} */
    private static final Pattern STATE = Pattern.compile(".* is (?:now )?(?<value>(?i:on|off)|[0-9]+(?:\\.[0-9]+)?)\\.?");
    private static final Pattern OLD_STATE = Pattern.compile(".*\\b(?:enabled|disabled)\\.?", Pattern.CASE_INSENSITIVE);
    private static final Pattern ENTRY = Pattern.compile("(?<dash>-) (?<text>.*?)(?<links>(?: \\[[^]]+])*)");
    private static final Pattern TRAILING_ID = Pattern.compile(" \\([^()]*\\)$");
    private static final Pattern LINKS = Pattern.compile("\\[[^]]+](?: \\[[^]]+])*");
    private static final Pattern HELP = Pattern.compile("(?<command>/.*?)(?<text> - .*)");

    enum Rule {
        RAW_ID("a raw id"),
        SETTING_KEY("a setting's key instead of its name"),
        PLURAL("a plural after 1"),
        LABEL_MISSING("no mod label"),
        LABEL_REPEATED("the mod label or name more than once"),
        INDENTED("a line that starts with spaces"),
        YELLOW("a line that is mostly yellow or gold"),
        COLORS("not the colors of BrainageLib's AnswerRows");

        private final String description;

        Rule(String description) {
            this.description = description;
        }
    }

    /** @param answer one player's answer to one command, or the negative number of lines that came at once without one
     * @param colours the colour code of each character of the text */
    record Message(String kind, int answer, String text, String colours) {
        static Message parse(String line) {
            String[] fields = line.split("\t", -1);
            if (fields.length != 4) {
                throw new IllegalArgumentException("Not a collected message: " + line);
            }
            return new Message(fields[0], Integer.parseInt(fields[1]), unescape(fields[2]), fields[3]);
        }

        private static Message joined(List<Message> answer) {
            return new Message(answer.getFirst().kind(), answer.getFirst().answer(),
                    answer.stream().map(Message::text).collect(Collectors.joining("\n")),
                    answer.stream().map(Message::colours).collect(Collectors.joining("\n")));
        }

        private static String unescape(String text) {
            return Pattern.compile("\\\\(.)").matcher(text).replaceAll(escape -> Matcher.quoteReplacement(
                    switch (escape.group(1)) {
                        case "n" -> "\n";
                        case "r" -> "\r";
                        case "t" -> "\t";
                        default -> escape.group(1);
                    }));
        }
    }

    /** One line of the exceptions file: {@code RULE | regular expression | reason}. */
    record Allowed(Rule rule, Pattern text, String reason) {
        static List<Allowed> parse(List<String> lines) {
            return lines.stream().filter(line -> !line.isBlank() && !line.startsWith("#")).map(line -> {
                int first = line.indexOf(" | ");
                int last = line.lastIndexOf(" | ");
                if (first < 0 || first == last || line.substring(first + 3, last).isBlank() || line.substring(last + 3).isBlank()) {
                    throw new IllegalArgumentException(
                            "A message exception needs `RULE | regular expression | reason`: " + line);
                }
                return new Allowed(Rule.valueOf(line.substring(0, first).strip()),
                        Pattern.compile(line.substring(first + 3, last).strip()), line.substring(last + 3).strip());
            }).toList();
        }
    }

    private final String label;
    private final Pattern repeatedName;
    private final Set<String> settingKeys = new HashSet<>();
    private final Set<String> settingNames = new HashSet<>();
    private final List<Allowed> exceptions;

    MessageRules(String modName, Map<String, String> translations, List<Allowed> exceptions) {
        this.label = "[" + modName + "]";
        this.repeatedName = Pattern.compile("^" + Pattern.quote(modName) + "\\b", Pattern.CASE_INSENSITIVE);
        translations.forEach((key, name) -> {
            Matcher setting = SETTING_TRANSLATION.matcher(key);
            if (setting.matches()) {
                settingKeys.add(setting.group(1));
                settingNames.add(name);
            }
        });
        this.exceptions = exceptions;
    }

    List<String> findings(List<Message> messages) {
        Set<String> findings = new LinkedHashSet<>();
        Set<Integer> labelledAnswers = new HashSet<>();
        Set<String> players = new HashSet<>();
        List<List<Message>> answers = new ArrayList<>();
        Map<Integer, List<Message>> latest = new HashMap<>();
        for (Message message : messages) {
            if (message.kind().equals(MessageCollector.PLAYER)) {
                players.add(message.text());
                continue;
            }
            broken(message, labelledAnswers, players).forEach(rule -> report(rule, message, findings));
            if (message.kind().equals(MessageCollector.CHAT)) {
                // Messages without a command have no common answer, but unlabelled lines go on with the one before.
                List<Message> answer = latest.get(message.answer());
                if (answer == null || message.answer() == 0
                        || message.answer() < 0 && message.text().startsWith(label)) {
                    answer = new ArrayList<>();
                    latest.put(message.answer(), answer);
                    answers.add(answer);
                }
                answer.add(message);
            }
        }
        answers.stream().map(Message::joined).filter(this::isOneColour)
                .forEach(answer -> report(Rule.COLORS, answer, findings));
        return List.copyOf(findings);
    }

    private void report(Rule rule, Message message, Set<String> findings) {
        if (exceptions.stream().noneMatch(allowed ->
                allowed.rule() == rule && allowed.text().matcher(message.text()).find())) {
            findings.add("[" + rule + "] " + rule.description + " in the " + message.kind() + ": "
                    + message.text().replace("\n", "\\n"));
        }
    }

    /** Several lines that are all green or all red, where nothing stands out. */
    private boolean isOneColour(Message answer) {
        List<Line> lines = lines(answer).filter(line -> !line.text().isEmpty()).toList();
        return lines.size() > 1 && Stream.of(GREEN, RED)
                .anyMatch(colour -> lines.stream().allMatch(line -> line.mostly(colour)));
    }

    /** The lines of a message without the mod's label. */
    private Stream<Line> lines(Message message) {
        List<Line> lines = new ArrayList<>();
        int start = 0;
        // A change that is too long for one line goes on with its arrow on the next.
        for (String text : message.text().replace("\n" + ARROW, " " + ARROW).split("\n", -1)) {
            int end = start + text.length();
            lines.add(new Line(text, message.colours().substring(start, end)).from(text.startsWith(label) ? label.length() : 0));
            start = end + 1;
        }
        return lines.stream();
    }

    private static boolean names(String name, String id) {
        List<String> words = Arrays.asList(name.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"));
        Stream<String> parts = Arrays.stream(id.substring(id.indexOf(':') + 1).split("[^a-z0-9]+"));
        return id.contains(":") ? parts.allMatch(words::contains) : parts.anyMatch(words::contains);
    }

    private List<Rule> broken(Message message, Set<Integer> labelledAnswers, Set<String> players) {
        List<Rule> broken = new ArrayList<>();
        String text = message.text();
        boolean chat = message.kind().equals(MessageCollector.CHAT);
        boolean labelled = text.startsWith(label);
        String body = (labelled ? text.substring(label.length()) : text).strip();
        String named = NAMED.matcher(body).replaceAll(match ->
                Matcher.quoteReplacement(names(match.group(1), match.group(2)) ? match.group(1) : match.group()));
        String words = COMMAND.matcher(named).replaceAll("/");
        if (RAW_ID.matcher(named).find()) {
            broken.add(Rule.RAW_ID);
        }
        if (KEY_IN_TEXT.matcher(words).results().anyMatch(match -> !players.contains(match.group()))
                || KEY_AT_LINE_START.matcher(words).find()
                || words.lines().map(String::strip).anyMatch(settingKeys::contains)) {
            broken.add(Rule.SETTING_KEY);
        }
        if (ONE_OF_MANY.matcher(body).find()) {
            broken.add(Rule.PLURAL);
        }
        if (chat && !labelled
                && (message.answer() == 0 || !labelledAnswers.contains(message.answer()))) {
            broken.add(Rule.LABEL_MISSING);
        }
        boolean labelledBefore = chat && labelled && message.answer() > 0 && labelledAnswers.contains(message.answer());
        if (labelled && (repeatedName.matcher(body).find() || body.contains(label)) || labelledBefore) {
            broken.add(Rule.LABEL_REPEATED);
        }
        if (chat && labelled) {
            labelledAnswers.add(message.answer());
        }
        if (chat && INDENT.matcher(text).find()) {
            broken.add(Rule.INDENTED);
        }
        if (chat && lines(message).anyMatch(line -> line.mostly(YELLOW))) {
            broken.add(Rule.YELLOW);
        } else if (chat && (labelled && !new Line(label, message.colours()).is(0, label.length(), GREY)
                || !lines(message).allMatch(this::hasSharedColours))) {
            broken.add(Rule.COLORS);
        }
        return broken;
    }

    private boolean hasSharedColours(Line line) {
        String text = line.text();
        boolean setting = settingNames.stream().anyMatch(name -> text.startsWith(name + ": "));
        Matcher entry = ENTRY.matcher(text);
        if (entry.matches()) {
            return line.is(entry, "dash", GREY) && line.is(entry, "links", LINK)
                    && hasEntryColours(line.slice(entry, "text"));
        }
        if (LINKS.matcher(text).matches()) {
            return line.is(0, text.length(), LINK);
        }
        Matcher help = HELP.matcher(text);
        if (help.matches()) {
            return line.is(help, "command", AQUA) && line.is(help, "text", WHITE);
        }
        Matcher state = STATE.matcher(text);
        boolean word = state.matches() && STATE_WORDS.contains(state.group("value").toLowerCase(Locale.ROOT));
        boolean looksLikeLink = text.contains(" ") && !text.startsWith("/") && line.is(0, text.length(), AQUA);
        if (word && !hasValueColour(line, state) || looksLikeLink || line.mostly(FOREIGN)) {
            return false;
        }
        if (!text.isEmpty() && line.is(0, 1, RED) && !setting) {
            return true;
        }
        if (OLD_STATE.matcher(text).matches()) {
            return false;
        }
        if (text.endsWith(":")) {
            return line.is(0, 1, GREY) && line.is(0, text.length(), GREY + VALUE);
        }
        if (!text.isEmpty() && line.is(0, 1, GREEN) && !setting) {
            return true;
        }
        if (setting || ROW.matcher(text).matches()) {
            int start = 0;
            for (String cell : text.split(CELL_GAP)) {
                if (!hasCellColours(new Line(cell, line.colours().substring(start, start + cell.length())))) {
                    return false;
                }
                start += cell.length() + CELL_GAP.length();
            }
            return true;
        }
        return !state.matches() || hasValueColour(line, state);
    }

    /** What an entry lists, which can also be a row. AnswerRows writes it in white, and an id after it in grey. */
    private static boolean hasEntryColours(Line line) {
        String text = line.text();
        if (OLD_STATE.matcher(text).matches() || LINKS.matcher(text).matches() && !line.is(0, text.length(), LINK)) {
            return false;
        }
        Matcher cell = CELL.matcher(text);
        if (cell.matches() && line.is(cell, "name", GREY)) {
            return hasCellColours(line);
        }
        Matcher state = STATE.matcher(text);
        Matcher value = state.matches() ? state : cell;
        if (value.matches() && STATE_WORDS.contains(value.group("value").toLowerCase(Locale.ROOT))) {
            return hasValueColour(line, value) && line.is(0, value.start("value"), VALUE)
                    && line.is(value.end("value"), text.length(), VALUE);
        }
        int end = TRAILING_ID.matcher(text).replaceFirst("").length();
        return line.is(0, end, VALUE) && line.is(end, text.length(), VALUE + GREY);
    }

    private static boolean hasCellColours(Line line) {
        Matcher cell = CELL.matcher(line.text());
        if (cell.matches() && cell.group("note") != null && OLD_NOTES.contains(cell.group("note"))) {
            return line.is(0, cell.end("note"), GREY) && line.is(cell, "link", AQUA);
        }
        return cell.matches() && line.is(cell, "name", GREY) && hasValueColour(line, cell)
                && line.is(cell, "note", WHITE + GREY) && line.is(cell, "link", AQUA);
    }

    private static boolean hasValueColour(Line line, Matcher match) {
        String value = match.group("value");
        return switch (value) {
            case "On" -> line.is(match, "value", GREEN);
            case "Off" -> line.is(match, "value", RED);
            default -> !STATE_WORDS.contains(value.toLowerCase(Locale.ROOT))
                    && (value.startsWith("/") ? line.is(match, "value", AQUA) : line.slice(match, "value").isNew());
        };
    }

    private record Line(String text, String colours) {
        private Line from(int start) {
            int from = start;
            int to = text.length();
            while (from < to && text.charAt(from) == ' ') {
                from++;
            }
            while (to > from && text.charAt(to - 1) == ' ') {
                to--;
            }
            return new Line(text.substring(from, to), colours.substring(from, to));
        }

        private Line slice(Matcher match, String group) {
            return new Line(match.group(group), colours.substring(match.start(group), match.end(group)));
        }

        private boolean is(Matcher match, String group, String codes) {
            return match.group(group) == null || is(match.start(group), match.end(group), codes);
        }

        private boolean is(int from, int to, String codes) {
            return IntStream.range(from, to)
                    .allMatch(index -> text.charAt(index) == ' ' || codes.indexOf(colours.charAt(index)) >= 0);
        }

        /** Whether everything is new, but for grey parts that each have an arrow and a new part behind them. */
        private boolean isNew() {
            String kinds = IntStream.range(0, text.length()).filter(index -> text.charAt(index) != ' ')
                    .mapToObj(index -> is(index, index + 1, VALUE) ? "new"
                            : !is(index, index + 1, GREY) ? "other" : text.charAt(index) == ARROW ? "arrow" : "old")
                    .collect(Collectors.joining(" "));
            return NEW_VALUE.matcher(kinds).matches();
        }

        private boolean mostly(String codes) {
            int[] words = IntStream.range(0, text.length()).filter(index -> text.charAt(index) != ' ').toArray();
            return 2 * IntStream.of(words).filter(index -> codes.indexOf(colours.charAt(index)) >= 0).count()
                    > words.length;
        }
    }
}
