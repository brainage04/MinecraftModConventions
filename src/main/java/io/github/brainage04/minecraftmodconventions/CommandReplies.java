package io.github.brainage04.minecraftmodconventions;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CommandReplies {
    private static final Pattern PREFIX = Pattern.compile("(?m)^\\h*(\\[[^]\\r\\n]+])(?=\\h|$)");
    private WeakReference<Object> command = new WeakReference<>(null);
    private final Set<String> prefixes = new HashSet<>();

    public void accept(Object execution, String text) {
        if (command.get() != execution) {
            command = new WeakReference<>(execution);
            prefixes.clear();
        }
        Matcher match = PREFIX.matcher(text);
        while (match.find()) {
            if (!prefixes.add(match.group(1))) {
                throw new AssertionError("Only the first line of a command reply may start with " + match.group(1));
            }
        }
    }
}
