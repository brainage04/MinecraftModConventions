package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MixinSidesTest {
    @Test
    void readsTheClientArrayAndTheServerVisibleArraysRelativeToThePackage() {
        MixinSides.Registrations registrations = MixinSides.read("""
                {
                  "required": true,
                  "package": "fixture.mixin",
                  "mixins": ["PlayerMixin"],
                  "client": ["HotbarMixin", "gui.ScreenMixin"],
                  "server": ["ServerOnlyMixin"]
                }
                """);

        assertEquals(Set.of("fixture.mixin.HotbarMixin", "fixture.mixin.gui.ScreenMixin"), registrations.client());
        assertEquals(Set.of("fixture.mixin.PlayerMixin", "fixture.mixin.ServerOnlyMixin"), registrations.server());
    }

    @Test
    void aClassThatAnyConfigRegistersForAServerIsNotClientOnly() {
        MixinSides.Registrations all = MixinSides.Registrations.empty();
        all.addAll(MixinSides.read("""
                {"package": "fixture.mixin", "mixins": [], "client": ["ScreenMixin", "HotbarMixin", "BothMixin"]}
                """));
        all.addAll(MixinSides.read("""
                {"package": "fixture.mixin", "mixins": ["ScreenMixin"], "client": ["BothMixin"], "server": ["BothMixin"]}
                """));

        assertEquals(Set.of("fixture.mixin.HotbarMixin"), all.clientOnly());
    }

    @Test
    void anEnvironmentPropertyOfTheConfigIsNotASideBoundary() {
        MixinSides.Registrations registrations = MixinSides.read("""
                {"package": "fixture.mixin", "environment": "client", "mixins": ["ScreenMixin"]}
                """);

        assertEquals(Set.of(), registrations.clientOnly());
        assertEquals(Set.of("fixture.mixin.ScreenMixin"), registrations.server());
    }

    @Test
    void jsonThatIsNotAMixinConfigRegistersNothing() {
        assertEquals(Set.of(), MixinSides.read("[1, 2]").client());
        assertEquals(Set.of(), MixinSides.read("{\"client\": [\"Loose\"]}").client());
        assertEquals(Set.of(), MixinSides.read("not json").client());
        assertEquals(Set.of(), MixinSides.read("{\"package\": \"fixture\"}").server());
    }
}
