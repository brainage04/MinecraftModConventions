package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaQualityConventionsPluginTest {
    @Test
    void withNeitherGroupOnEveryLintIsAWarning() {
        List<String> arguments = JavaQualityConventionsPlugin.lintArguments(false, false);

        assertEquals(List.of("-Xlint:deprecation", "-Xlint:unchecked", "-Xlint:rawtypes"), arguments);
    }

    @Test
    void withOnlyTheDeprecationGroupADeprecatedCallFailsTheBuild() {
        List<String> arguments = JavaQualityConventionsPlugin.lintArguments(true, false);

        assertEquals(List.of("-Xlint:deprecation", "-Werror"), arguments);
    }

    @Test
    void withOnlyTheUncheckedGroupUncheckedAndRawTypesFailTheBuild() {
        List<String> arguments = JavaQualityConventionsPlugin.lintArguments(false, true);

        assertEquals(List.of("-Xlint:unchecked", "-Xlint:rawtypes", "-Werror"), arguments);
    }

    @Test
    void withBothGroupsOnEveryLintFailsTheBuild() {
        List<String> arguments = JavaQualityConventionsPlugin.lintArguments(true, true);

        assertEquals(
                List.of("-Xlint:deprecation", "-Xlint:unchecked", "-Xlint:rawtypes", "-Werror"),
                arguments);
    }

    @Test
    void strictQualityIsOnByDefaultAndEveryLintIsAnError() {
        assertTrue(JavaQualityConventionsPlugin.DEFAULT_STRICT_QUALITY);
        assertTrue(JavaQualityConventionsPlugin.DEFAULT_STRICT_UNCHECKED);
        assertTrue(JavaQualityConventionsPlugin.uncheckedDefault(true));

        assertEquals(
                List.of("-Xlint:deprecation", "-Xlint:unchecked", "-Xlint:rawtypes", "-Werror"),
                JavaQualityConventionsPlugin.lintArguments(
                        JavaQualityConventionsPlugin.DEFAULT_STRICT_QUALITY,
                        JavaQualityConventionsPlugin.uncheckedDefault(
                                JavaQualityConventionsPlugin.DEFAULT_STRICT_QUALITY)));
    }

    @Test
    void strictQualityFalseTurnsTheWholePolicyOff() {
        assertFalse(JavaQualityConventionsPlugin.uncheckedDefault(false), "the opt-out covers the unchecked group too");

        assertEquals(
                List.of("-Xlint:deprecation", "-Xlint:unchecked", "-Xlint:rawtypes"),
                JavaQualityConventionsPlugin.lintArguments(
                        false, JavaQualityConventionsPlugin.uncheckedDefault(false)));
    }
}
