package io.github.brainage04.minecraftmodconventions;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class CaptionWording {
    private static final Pattern CHANGE_WORDING = Pattern.compile(
            "\\b(no longer|anymore|(?:is|are) gone|(?:was|were|has been|have been) (?:removed|changed|replaced)"
                    + "|(?:has|have) changed)\\b",
            Pattern.CASE_INSENSITIVE);

    /** As in scripts/us_spelling.py. */
    private static final String ENDING = "(?:s|d|r|rs|ed|er|ers|ing|ings|y|ly|ish|less|ful|fully|al|ally|able|ably|ist|ists"
            + "|ite|ites|hood|hoods)?";
    private static final Pattern BRITISH = british();

    private CaptionWording() {
    }

    static void requireWording(String text) {
        if (text == null) {
            return;
        }
        Matcher matcher = CHANGE_WORDING.matcher(text);
        if (matcher.find()) {
            throw new IllegalArgumentException("The caption \"" + text.strip() + "\" says what was removed or changed (\""
                    + matcher.group(1) + "\"). Describe what the mod does in this scenario instead.");
        }
        Matcher british = BRITISH.matcher(text);
        if (british.find()) {
            throw new IllegalArgumentException("The caption \"" + text.strip() + "\" has the British spelling \""
                    + british.group() + "\". Write American English, as the game does.");
        }
    }

    /** The words of us-spelling.txt, which scripts/us_spelling.py checks in the rest of a mod's text. */
    private static Pattern british() {
        try (InputStream words = CaptionWording.class.getResourceAsStream("/us-spelling.txt")) {
            String stems = new String(words.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .map(line -> line.substring(0, line.indexOf('=')))
                    .sorted(Comparator.comparingInt(String::length).reversed())
                    .collect(Collectors.joining("|"));
            return Pattern.compile("\\b(?:un|re|dis|multi|pre)?(?:" + stems + ")" + ENDING + "\\b", Pattern.CASE_INSENSITIVE);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
