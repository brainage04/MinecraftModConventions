package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MixinClientClassesTest {
    @Test
    void readsTheClientArrayRelativeToThePackage() {
        assertEquals(
                Set.of("fixture.mixin.HotbarMixin", "fixture.mixin.gui.ScreenMixin"),
                MixinClientClasses.read("""
                        {
                          "required": true,
                          "package": "fixture.mixin",
                          "mixins": ["PlayerMixin"],
                          "client": ["HotbarMixin", "gui.ScreenMixin"],
                          "server": ["ServerOnlyMixin"]
                        }
                        """));
    }

    @Test
    void aClientEnvironmentConfigLoadsItsMixinsOnlyOnTheClient() {
        assertEquals(
                Set.of("fixture.mixin.client.ExampleMixin"),
                MixinClientClasses.read("""
                        {
                          "package": "fixture.mixin.client",
                          "environment": "client",
                          "mixins": ["ExampleMixin"]
                        }
                        """));
    }

    @Test
    void jsonThatIsNotAMixinConfigHasNoClientClasses() {
        assertEquals(Set.of(), MixinClientClasses.read("[1, 2]"));
        assertEquals(Set.of(), MixinClientClasses.read("{\"client\": [\"Loose\"]}"));
        assertEquals(Set.of(), MixinClientClasses.read("not json"));
        assertEquals(Set.of(), MixinClientClasses.read("{\"package\": \"fixture\", \"mixins\": [\"A\"]}"));
    }
}
