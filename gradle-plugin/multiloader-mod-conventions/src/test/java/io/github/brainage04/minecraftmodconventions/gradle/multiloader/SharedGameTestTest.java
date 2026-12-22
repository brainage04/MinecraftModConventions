package io.github.brainage04.minecraftmodconventions.gradle.multiloader;

import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharedGameTestTest {
    @Test
    void readsEachMarkedMethodWithItsSettings() {
        List<SharedGameTest> tests = SharedGameTest.read("HomeGameTests.java", """
                package example.homes;

                import example.gametest.ServerGameTest;

                public final class HomeGameTests {
                    // @ServerGameTest public static void commented(GameTestHelper helper) {}
                    @ServerGameTest
                    public static void aHomeIsSaved(final GameTestHelper helper) {}

                    @ServerGameTest(maxTicks = 1_000, environment = "homes:night")
                    public static void aHomeLoads(final GameTestHelper helper) {}

                    public static void helper(final GameTestHelper helper) {}
                }
                """);

        assertEquals(List.of("a_home_is_saved", "a_home_loads"), tests.stream().map(SharedGameTest::id).toList());
        assertEquals("example.homes.HomeGameTests", tests.getFirst().type());
        assertEquals(SharedGameTest.DEFAULTS, tests.getFirst().settings());
        assertEquals("1000", tests.getLast().settings().get("maxTicks"));
        assertEquals("\"homes:night\"", tests.getLast().settings().get("environment"));
    }

    @Test
    void aQualifiedMarkInALaterTypeOfTheFileIsRead() {
        List<SharedGameTest> tests = SharedGameTest.read("Tests.java", """
                package example;
                @Fixture(Helper.class) record Helper(int size) {}
                final class Tests {
                    @example.gametest.ServerGameTest public static void loadsNBT(GameTestHelper helper) {}
                }
                """);

        assertEquals(List.of("example.Tests"), tests.stream().map(SharedGameTest::type).toList());
        assertEquals("loads_nbt", tests.getFirst().id());
    }

    @Test
    void aMarkThatCannotRunFailsWithItsPlace() {
        for (String test : List.of("@ServerGameTest static void hidden(GameTestHelper helper) {}",
                "@ServerGameTest public void instance(GameTestHelper helper) {}",
                "@ServerGameTest(maxTicks = LIMIT) public static void constant(GameTestHelper helper) {}",
                "class Nested { @ServerGameTest public static void nested(GameTestHelper helper) {} }",
                "@ServerGameTest public static void bare() {} static void bare(GameTestHelper helper) {}",
                "@ServerGameTest public static void two(GameTestHelper helper, int size) {}",
                "@ServerGameTest(ticks = 20) public static void misspelt(GameTestHelper helper) {}")) {
            GradleException fault = assertThrows(GradleException.class,
                    () -> SharedGameTest.read("Tests.java", "class Tests {\n" + test + "\n}"));
            assertTrue(fault.getMessage().startsWith("Tests.java:2: @ServerGameTest "), fault.getMessage());
        }
    }
}
