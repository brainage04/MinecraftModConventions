package io.github.brainage04.minecraftmodconventions.gradle.quality;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds imports of, and fully qualified references to, client-only classes in one Java file.
 *
 * <p>Client-only means a package that a dedicated server's jar does not contain: {@code net.minecraft.client}
 * and {@code com.mojang.blaze3d} exist only in the 26.3 client tree and not in its server tree, and Fabric API
 * keeps its client modules in {@code net.fabricmc.fabric.api.client}. A mod's own package under a {@code client}
 * segment counts too, because the mod chose that name for its client code. A file that itself sits in a
 * {@code client} package is client code and is never reported. Comments and string literals are not references.
 */
public final class SideImportScanner {
    static final List<String> CLIENT_PACKAGES = List.of(
            "net.minecraft.client.",
            "com.mojang.blaze3d.",
            "net.fabricmc.fabric.api.client.");

    private static final String CLIENT_SEGMENT = "client";
    private static final Pattern PACKAGE_DECLARATION = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;");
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
            alternatives.append(Pattern.quote(clientPackage)).append('|');
        }
        alternatives.append(Pattern.quote(ownPackagePrefix + "."))
                .append("(?:[A-Za-z0-9_$]+\\.)*").append(CLIENT_SEGMENT).append("\\.");
        this.clientReference = Pattern.compile("(?<![\\w.])(?:" + alternatives + ")");
    }

    public Result scan(List<String> lines) {
        JavaSourceLine lexer = new JavaSourceLine();
        List<String> code = new ArrayList<>(lines.size());
        String packageName = "";
        for (String line : lines) {
            lexer.split(line);
            code.add(lexer.code());
            Matcher declaration = PACKAGE_DECLARATION.matcher(lexer.code());
            if (packageName.isEmpty() && declaration.find()) {
                packageName = declaration.group(1);
            }
        }
        List<Finding> findings = new ArrayList<>();
        if (isClientPackage(packageName)) {
            return new Result(packageName, findings);
        }
        for (int index = 0; index < code.size(); index++) {
            Matcher reference = clientReference.matcher(code.get(index));
            if (reference.find()) {
                findings.add(new Finding(index + 1, lines.get(index).strip(), reference.group()));
            }
        }
        return new Result(packageName, findings);
    }

    static boolean isClientPackage(String packageName) {
        return CLIENT_PACKAGE_OF_FILE.matcher(packageName).find();
    }
}
