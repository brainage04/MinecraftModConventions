package io.github.brainage04.minecraftmodconventions.gradle.production;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds text in a mod's messages that is not fit for players. */
final class MessageRules {
    /** {@code Iron Ore (minecraft:iron_ore)} is fine: the player types the id and reads the name. */
    private static final String NOT_AFTER_ITS_NAME = "(?<!\\w \\()";
    private static final Pattern RAW_ID = Pattern.compile(
            "(?<![\\w./-])" + NOT_AFTER_ITS_NAME + "[a-z][a-z0-9_.-]*:[a-z_][a-z0-9_./-]*"
                    + "|(?<![\\w./-])(?:block|item|entity|effect|enchantment|biome|config|gamerule|key|commands?|gui|chat)"
                    + "\\.[a-z0-9_-]+\\.[a-z0-9_.-]+");
    private static final Pattern KEY_WITH_UNDERSCORE = Pattern.compile(
            "(?<![\\w./:-])" + NOT_AFTER_ITS_NAME + "[a-z][a-z0-9]*(?:_[a-z0-9]+)+(?![\\w./:-]\\w)");
    private static final Pattern KEY_AT_LINE_START = Pattern.compile("(?m)^([a-z][a-z0-9]*)(?=: | = )");
    private static final Pattern ONE_OF_MANY = Pattern.compile(
            "(?<![\\w.,:/#-])(?<!\\d )1 (?!(?:is|was|has|does|less|times)\\b)(?:[a-z]+ )?(?!(?:is|was|has|does|less)\\b)[a-z]*[a-rt-z]s\\b",
            Pattern.CASE_INSENSITIVE);
    /** A command that the message tells the player to type. Its words are what the player types, not names. */
    private static final Pattern COMMAND = Pattern.compile("(?<![\\w/])/[a-z][\\w:-]*(?: [a-z0-9_<>|\\[\\]:.*-]+)*");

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
    record Message(String kind, int answer, String translationKey, String text) {
        static Message parse(String line) {
            String[] fields = line.split("\t", -1);
            if (fields.length != 4) {
                throw new IllegalArgumentException("Not a collected message: " + line);
            }
            return new Message(fields[0], Integer.parseInt(fields[1]), fields[2], unescape(fields[3]));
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
    private final Set<String> modTranslations;
    private final List<Allowed> exceptions;

    MessageRules(String modName, Set<String> modTranslations, List<Allowed> exceptions) {
        this.label = "[" + modName + "]";
        this.modTranslations = modTranslations;
        this.exceptions = exceptions;
    }

    List<String> findings(List<Message> messages) {
        Set<String> findings = new LinkedHashSet<>();
        Map<Integer, String> labelledAnswers = new HashMap<>();
        for (Message message : messages) {
            if (!message.translationKey().isEmpty() && !modTranslations.contains(message.translationKey())) {
                continue; // The game's own message, which the mod only set off.
            }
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

    private List<Rule> broken(Message message, Map<Integer, String> labelledAnswers) {
        List<Rule> broken = new ArrayList<>();
        String text = message.text();
        boolean labelled = text.startsWith(label);
        String body = (labelled ? text.substring(label.length()) : text).strip();
        String words = COMMAND.matcher(body).replaceAll("/");
        if (RAW_ID.matcher(words).find()) {
            broken.add(Rule.RAW_ID);
        }
        if (KEY_WITH_UNDERSCORE.matcher(words).find() || KEY_AT_LINE_START.matcher(words).find()) {
            broken.add(Rule.SETTING_KEY);
        }
        if (ONE_OF_MANY.matcher(words).find()) {
            broken.add(Rule.PLURAL);
        }
        if (message.kind().equals(MessageCollector.CHAT) && !labelled
                && (message.answer() == 0 || !labelledAnswers.containsKey(message.answer()))) {
            broken.add(Rule.LABEL_MISSING);
        }
        String name = label.substring(1, label.length() - 1).toLowerCase(Locale.ROOT);
        boolean labelledBefore = labelled && message.answer() != 0
                && !text.equals(labelledAnswers.getOrDefault(message.answer(), text));
        if (labelled && (body.toLowerCase(Locale.ROOT).startsWith(name) || body.contains(label)) || labelledBefore) {
            broken.add(Rule.LABEL_REPEATED);
        }
        if (labelled) {
            labelledAnswers.putIfAbsent(message.answer(), text);
        }
        return broken;
    }
}
