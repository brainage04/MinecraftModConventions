package io.github.brainage04.minecraftmodconventions.gradle.quality;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds imports of, and fully qualified references to, client-only classes in one Java file.
 *
 * <p>Client-only means a package that a dedicated server's jar does not contain: {@code net.minecraft.client}
 * and {@code com.mojang.blaze3d} exist only in the 26.3 client tree and not in its server tree, Fabric API
 * keeps its client modules in {@code net.fabricmc.fabric.api.client}, and NeoForge keeps its client API in
 * {@code net.neoforged.neoforge.client}. A mod's own package under a {@code client} segment counts too, because
 * the mod chose that name for its client code. A file that itself sits in a {@code client} package is client code
 * and is never reported. Comments and string literals are not references, and a name split by whitespace, a line
 * break or a block comment is still one name.
 */
public final class SideImportScanner {
    static final List<String> CLIENT_PACKAGES = List.of(
            "net.minecraft.client.",
            "com.mojang.blaze3d.",
            "net.fabricmc.fabric.api.client.",
            "net.neoforged.neoforge.client.");

    private static final String CLIENT_SEGMENT = "client";
    private static final String DOT = "\\s*\\.\\s*";
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern PACKAGE_DECLARATION =
            Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);
    private static final Pattern CLIENT_PACKAGE_OF_FILE = Pattern.compile("(?:^|\\.)" + CLIENT_SEGMENT + "(?:\\.|$)");

    private final Pattern clientReference;

    /** A hit line, 1-based, with its source text and the client-only package it names. */
    public record Finding(int line, String source, String reference) {
    }

    /** One file's scan: its declared package ({@code ""} for the default package) and its hits. */
    public record Result(String packageName, List<Finding> findings) {
    }

    /**
     * @param ownPackagePrefix the package the mod's own classes sit under (the project's {@code maven_group});
     *                         a reference to a {@code client} package below it is a client-only reference
     */
    public SideImportScanner(String ownPackagePrefix) {
        StringBuilder alternatives = new StringBuilder();
        for (String clientPackage : CLIENT_PACKAGES) {
            alternatives.append(qualifiedName(clientPackage)).append('|');
        }
        alternatives.append(qualifiedName(ownPackagePrefix + "."))
                .append("(?:[A-Za-z0-9_$]+").append(DOT).append(")*").append(CLIENT_SEGMENT).append(DOT);
        this.clientReference = Pattern.compile("(?<![\\w.])(?:" + alternatives + ")");
    }

    /** A dotted name as a regex that allows whitespace around each dot; a trailing dot is kept. */
    private static String qualifiedName(String dotted) {
        String[] segments = dotted.split("\\.");
        StringBuilder pattern = new StringBuilder();
        for (int index = 0; index < segments.length; index++) {
            if (index > 0) {
                pattern.append(DOT);
            }
            pattern.append(Pattern.quote(segments[index]));
        }
        return dotted.endsWith(".") ? pattern.append(DOT).toString() : pattern.toString();
    }

    public Result scan(List<String> lines) {
        JavaSourceLine lexer = new JavaSourceLine();
        StringBuilder code = new StringBuilder();
        int[] lineStarts = new int[lines.size()];
        for (int index = 0; index < lines.size(); index++) {
            lexer.split(lines.get(index));
            lineStarts[index] = code.length();
            code.append(lexer.code()).append('\n');
        }
        Matcher declaration = PACKAGE_DECLARATION.matcher(code);
        String packageName = declaration.find() ? declaration.group(1) : "";
        List<Finding> findings = new ArrayList<>();
        if (isClientPackage(packageName)) {
            return new Result(packageName, findings);
        }
        Matcher reference = clientReference.matcher(code);
        int previousLine = -1;
        while (reference.find()) {
            int line = lineOf(lineStarts, reference.start());
            if (line != previousLine) {
                String name = WHITESPACE.matcher(reference.group()).replaceAll("");
                findings.add(new Finding(line + 1, lines.get(line).strip(), name));
                previousLine = line;
            }
        }
        return new Result(packageName, findings);
    }

    /** The 0-based line that holds the character at {@code offset}. */
    private static int lineOf(int[] lineStarts, int offset) {
        int index = Arrays.binarySearch(lineStarts, offset);
        return index >= 0 ? index : -index - 2;
    }

    static boolean isClientPackage(String packageName) {
        return CLIENT_PACKAGE_OF_FILE.matcher(packageName).find();
    }
}
