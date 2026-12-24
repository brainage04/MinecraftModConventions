package io.github.brainage04.minecraftmodconventions.gradle.production;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class MessageRules {
    private static final String WORD = "[a-z][A-Za-z0-9]*";
    private static final String ID = "[a-z][a-z0-9_.-]*:[a-z_][a-z0-9_./-]*";
    /** {@code Iron Ore (minecraft:iron_ore)}, where the player types the id and reads the name. */
    private static final Pattern NAMED = Pattern.compile(
            "([A-Z][\\w' -]*) \\((" + ID + "|[a-z][a-z0-9_]*)\\)");
    private static final Pattern RAW_ID = Pattern.compile(
            "(?<![\\w./-])" + ID
                    + "|(?<![\\w./-])(?:block|item|entity|effect|enchantment|biome|config|gamerule|key|commands?|gui|chat)"
                    + "\\.[a-z0-9_-]+\\.[a-z0-9_.-]+");
    private static final Pattern KEY_IN_TEXT = Pattern.compile(
            "(?<![\\w./:-])(?:[a-z][a-z0-9]*(?:_[a-z0-9]+)+|[a-z][a-z0-9]*[A-Z][A-Za-z0-9]*)(?![\\w./:-]\\w)");
    private static final Pattern KEY_AT_LINE_START = Pattern.compile("(?m)^" + WORD + "(?=: | = )");
    /** The translation of a setting's name, whose last part is the setting's key. */
    private static final Pattern SETTING_TRANSLATION = Pattern.compile("(?:.*\\.)?(?:config|settings?|options?)\\..*?([^.]+)");
    /** The game's own form of a translation's arguments (TranslatableContents.java). */
    private static final Pattern PLACEHOLDER = Pattern.compile("%(?:(\\d+)\\$)?s|%%");
    private static final Pattern ONE_OF_MANY = Pattern.compile(
            "(?<![\\w.,:/#-])(?<!\\d )1 (?:(?!(?:of|in|at|on|to|for|and|or|is|was|has|does)\\b)[a-z]+ )?"
                    + "(?!(?:is|was|has|does|less|times|always|series|species)\\b)[a-z]*(?:[a-hj-rtv-z]s|menus)\\b",
            Pattern.CASE_INSENSITIVE);
    /** A command that the message tells the player to type, up to the first word that joins it to the sentence. */
    private static final Pattern COMMAND = Pattern.compile("(?<![\\w/])/[a-z][\\w:-]*"
            + "(?: (?!(?:to|for|and|or|in|on|with|from|if|the|a|an|then|is|was|again|first|shows|lists|when|while|until|because"
            + "|after|before|as|once|by|at|of|so|but|which|that|instead)\\b)[A-Za-z0-9_<>|\\[\\]:.*-]+)*");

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

    /** @param answer the command that the message answers, or 0 */
    record Message(String kind, int answer, String translationKey, String text, List<String> arguments) {
        static Message parse(String line) {
            String[] fields = line.split("\t", -1);
            if (fields.length < 4) {
                throw new IllegalArgumentException("Not a collected message: " + line);
            }
            return new Message(fields[0], Integer.parseInt(fields[1]), fields[2], unescape(fields[3]),
                    Arrays.stream(fields).skip(4).map(Message::unescape).toList());
        }

        Message translated(String template) {
            AtomicInteger next = new AtomicInteger();
            String filled = PLACEHOLDER.matcher(template).replaceAll(place -> {
                if (place.group().equals("%%")) {
                    return "%";
                }
                int index = place.group(1) == null ? next.getAndIncrement() : Integer.parseInt(place.group(1)) - 1;
                return Matcher.quoteReplacement(arguments.get(index));
            });
            return new Message(kind, answer, translationKey, text.replace(translationKey, filled), arguments);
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
                if (first < 0 || first == last || line.substring(last + 3).isBlank()) {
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
    private final Map<String, String> modTranslations;
    private final Set<String> settingKeys;
    private final List<Allowed> exceptions;

    MessageRules(String modName, Map<String, String> modTranslations, List<Allowed> exceptions) {
        this.label = "[" + modName + "]";
        this.repeatedName = Pattern.compile("^" + Pattern.quote(modName) + "\\b", Pattern.CASE_INSENSITIVE);
        this.modTranslations = modTranslations;
        this.settingKeys = modTranslations.keySet().stream().map(SETTING_TRANSLATION::matcher)
                .filter(Matcher::matches).map(setting -> setting.group(1)).collect(Collectors.toSet());
        this.exceptions = exceptions;
    }

    List<String> findings(List<Message> messages) {
        Set<String> findings = new LinkedHashSet<>();
        Map<Integer, String> labelledAnswers = new HashMap<>();
        for (Message collected : messages) {
            // A server does not load a mod's language file, but the player's client does.
            Message message = modTranslations.containsKey(collected.translationKey())
                    ? collected.translated(modTranslations.get(collected.translationKey())) : collected;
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

    private List<Rule> broken(Message message, Map<Integer, String> labelledAnswers) {
        List<Rule> broken = new ArrayList<>();
        String text = message.text();
        boolean labelled = text.startsWith(label);
        String body = (labelled ? text.substring(label.length()) : text).strip();
        String words = NAMED.matcher(COMMAND.matcher(body).replaceAll("/")).replaceAll(named ->
                Matcher.quoteReplacement(names(named.group(1), named.group(2)) ? named.group(1) : named.group()));
        if (RAW_ID.matcher(words).find()) {
            broken.add(Rule.RAW_ID);
        }
        if (KEY_IN_TEXT.matcher(words).find() || KEY_AT_LINE_START.matcher(words).find()
                || words.lines().map(String::strip).anyMatch(settingKeys::contains)) {
            broken.add(Rule.SETTING_KEY);
        }
        if (ONE_OF_MANY.matcher(body).find()) {
            broken.add(Rule.PLURAL);
        }
        if (message.kind().equals(MessageCollector.CHAT) && !labelled
                && (message.answer() == 0 || !labelledAnswers.containsKey(message.answer()))) {
            broken.add(Rule.LABEL_MISSING);
        }
        boolean labelledBefore = labelled && message.answer() != 0
                && !text.equals(labelledAnswers.getOrDefault(message.answer(), text));
        if (labelled && (repeatedName.matcher(body).find() || body.contains(label)) || labelledBefore) {
            broken.add(Rule.LABEL_REPEATED);
        }
        if (labelled) {
            labelledAnswers.putIfAbsent(message.answer(), text);
        }
        return broken;
    }
}
