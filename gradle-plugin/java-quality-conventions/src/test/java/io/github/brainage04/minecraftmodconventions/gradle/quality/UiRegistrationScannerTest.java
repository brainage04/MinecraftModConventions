package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class UiRegistrationScannerTest {
    private static final String NO_TEST = "class ATest { void run() { new ShopScreen(); hud(); } }";

    @ParameterizedTest(name = "{0}")
    @MethodSource("sources")
    void findsWhatNoTestRegisters(String name, String source, String test, List<String> expected) {
        UiRegistrationScanner scanner = new UiRegistrationScanner();
        scanner.readTest(test.lines().toList());
        assertEquals(expected, scanner.scan(source.lines().toList()).stream()
                .map(finding -> finding.line() + " " + finding.type() + " " + finding.drawn()).toList());
    }

    static Stream<Arguments> sources() {
        String screen = "public final class ShopScreen extends Screen implements Runnable {}";
        String menu = "class ShopScreen<T extends Menu> extends AbstractContainerScreen<T> {}";
        String hud = "public class SpeedHud implements IBasicCoreHudElement<SpeedConfig> {}";
        String layer = """
                import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
                final class ModFabric {
                    void init() {
                        HudElementRegistry.addLast(ID, Panel::render);
                    }
                }
                """;
        String mixin = """
                @Mixin(MerchantScreen.class)
                abstract class MerchantScreenMixin extends AbstractContainerScreen<MerchantMenu> {
                    void init() {
                        addRenderableWidget(button);
                        addRenderableWidget(other);
                    }
                }
                """;
        String hudMixin = """
                import net.minecraft.client.gui.GuiGraphicsExtractor;
                @Mixin(Hud.class)
                abstract class HudMixin {
                    private void drawNumbers(GuiGraphicsExtractor graphics, CallbackInfo info) {}
                }
                """;
        String quietHudMixin = """
                @Mixin(Hud.class)
                abstract class HudMixin {
                    private void hideCrosshair(CallbackInfo info) {}
                }
                """;
        return Stream.of(
                arguments("screen", screen, NO_TEST, List.of("1 ShopScreen SCREEN")),
                arguments("screen of a menu", menu, NO_TEST, List.of("1 ShopScreen SCREEN")),
                arguments("registered screen", screen, "UiChecks.forMod(ID).screen(\"Shop\", () -> new ShopScreen(null));", List.of()),
                arguments("another registered screen", screen, "UiChecks.forMod(ID).screen(\"Map\", () -> new MapScreen(null));",
                        List.of("1 ShopScreen SCREEN")),
                arguments("HUD element", hud, "UiChecks.forMod(ID).screen(\"Shop\", ShopScreen::new);", List.of("1 SpeedHud HUD")),
                arguments("registered HUD element", hud, "UiChecks.forMod(ID).hud(name, graphics -> {});", List.of()),
                arguments("HUD layer", layer, NO_TEST, List.of("2 ModFabric HUD")),
                arguments("widgets in a game screen", mixin, NO_TEST, List.of("2 MerchantScreenMixin WIDGETS")),
                arguments("registered widgets", mixin, "UiChecks.forMod(ID).vanillaScreen(\"Trading\", a, b);", List.of()),
                arguments("mixin that draws on the HUD", hudMixin, NO_TEST, List.of("3 HudMixin HUD")),
                arguments("registered HUD mixin", hudMixin, "UiChecks.forMod(ID).hud(name, graphics -> {});", List.of()),
                arguments("HUD mixin that draws nothing", quietHudMixin, NO_TEST, List.of()),
                arguments("base class", "public abstract class BaseScreen extends Screen {}", NO_TEST, List.of()),
                arguments("reason", "// convention: only the tests open it\n" + screen, NO_TEST, List.of()),
                arguments("reason without words", "// convention:\n" + screen, NO_TEST, List.of("2 ShopScreen SCREEN")),
                arguments("reason above the annotations", "// convention: it only hides the crosshair\n@Deprecated\n" + hudMixin.substring(hudMixin.indexOf('@')),
                        NO_TEST, List.of()),
                arguments("reason above another class", "// convention: a helper\nclass Helper {}\n@Deprecated\n" + screen, NO_TEST,
                        List.of("4 ShopScreen SCREEN")),
                arguments("screen that only the server opens", menu, "UiChecks.forMod(ID).screenOpenedBy(\"Shop\", context -> open());", List.of()),
                arguments("only a use of screens", "class Opener { void open(Screen screen) { Class<?> type = ShopScreen.class; } }",
                        NO_TEST, List.of()));
    }
}
