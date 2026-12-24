package io.github.brainage04.minecraftmodconventions.gradle.production;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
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

    enum Rule {
        RAW_ID("a raw id"),
        SETTING_KEY("a setting's key instead of its name"),
        PLURAL("a plural after 1"),
        LABEL_MISSING("no mod label"),
        LABEL_REPEATED("the mod label or name more than once");

        private final String description;

        Rule(String description) {
            this.description = description;
        }
    }

    /** @param answer one player's answer to one command, or the negative number of lines that came at once without one */
    record Message(String kind, int answer, String text) {
        static Message parse(String line) {
            String[] fields = line.split("\t", -1);
            if (fields.length != 3) {
                throw new IllegalArgumentException("Not a collected message: " + line);
            }
            return new Message(fields[0], Integer.parseInt(fields[1]), unescape(fields[2]));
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
    private final Set<String> settingKeys;
    private final List<Allowed> exceptions;

    MessageRules(String modName, Set<String> translationKeys, List<Allowed> exceptions) {
        this.label = "[" + modName + "]";
        this.repeatedName = Pattern.compile("^" + Pattern.quote(modName) + "\\b", Pattern.CASE_INSENSITIVE);
        this.settingKeys = translationKeys.stream().map(SETTING_TRANSLATION::matcher)
                .filter(Matcher::matches).map(setting -> setting.group(1)).collect(Collectors.toSet());
        this.exceptions = exceptions;
    }

    List<String> findings(List<Message> messages) {
        Set<String> findings = new LinkedHashSet<>();
        Set<Integer> labelledAnswers = new HashSet<>();
        for (Message message : messages) {
            for (Rule rule : broken(message, labelledAnswers)) {
                if (exceptions.stream().noneMatch(allowed ->
                        allowed.rule() == rule && allowed.text().matcher(message.text()).find())) {
                    findings.add("[" + rule + "] " + rule.description + " in the " + message.kind() + ": "
                            + message.text().replace("\n", "\\n"));
                }
            }
        }
        return List.copyOf(findings);
    }

    private static boolean names(String name, String id) {
        List<String> words = Arrays.asList(name.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"));
        Stream<String> parts = Arrays.stream(id.substring(id.indexOf(':') + 1).split("[^a-z0-9]+"));
        return id.contains(":") ? parts.allMatch(words::contains) : parts.anyMatch(words::contains);
    }

    private List<Rule> broken(Message message, Set<Integer> labelledAnswers) {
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
        if (KEY_IN_TEXT.matcher(words).find() || KEY_AT_LINE_START.matcher(words).find()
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
        return broken;
    }
}
