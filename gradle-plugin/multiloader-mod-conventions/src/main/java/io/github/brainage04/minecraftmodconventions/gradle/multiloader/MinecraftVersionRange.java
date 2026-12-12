package io.github.brainage04.minecraftmodconventions.gradle.multiloader;

import org.gradle.api.GradleException;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MinecraftVersionRange {
    public static final String PROPERTY = "minecraft_version_range";

    private static final Pattern RELEASE = Pattern.compile("(\\d+)\\.(\\d+)(?:\\.\\d+)?(?:-[0-9A-Za-z][0-9A-Za-z.-]*)?");

    private MinecraftVersionRange() {
    }

    public static String of(String minecraftVersion) {
        Matcher matcher = RELEASE.matcher(minecraftVersion);
        if (!matcher.matches()) {
            throw new GradleException("Cannot derive " + PROPERTY + " from minecraft_version '" + minecraftVersion
                    + "': expected MAJOR.MINOR or MAJOR.MINOR.PATCH, optionally with a -pre/-rc suffix.");
        }
        int nextMinor = Math.addExact(Integer.parseInt(matcher.group(2)), 1);
        return "[" + minecraftVersion + "," + matcher.group(1) + "." + nextMinor + ")";
    }
}
