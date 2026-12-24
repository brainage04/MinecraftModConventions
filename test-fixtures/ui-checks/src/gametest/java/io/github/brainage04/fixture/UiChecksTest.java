package io.github.brainage04.fixture;

import io.github.brainage04.minecraftmodconventions.ClientGameTestServers;
import io.github.brainage04.minecraftmodconventions.UiChecks;
import io.github.brainage04.minecraftmodconventions.UiReport;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ImageWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.options.LanguageSelectScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.options.SkinCustomizationScreen;
import net.minecraft.client.gui.screens.options.SoundOptionsScreen;
import net.minecraft.client.gui.screens.options.controls.ControlsScreen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/** Shows every UI check one case it must report and one it must pass, and the game's own screens, which it must pass. */
public final class UiChecksTest implements FabricClientGameTest {
    private static final String EDGES = "rows with different edges";
    private static final String GAPS = "uneven gaps";
    private static final String RIGHT_BUTTONS = "right-hand buttons of different widths";
    private static final String TEXT = "text cut off, overlapping or off the screen";
    private static final String NUMBERS = "moves when only its numbers change";
    private static final String MOTION = "moves with no setting to turn it off";
    private static final String LINES = "lines that do not line up";
    private static final String PLACES = "uneven places on the screen";
    private static final int LEFT = 20;
    private static final int PADDING = 4;
    private static final int LETTER_ROWS = 7;
    private static final int SLIDE_MILLIS = 400;
    private static final BiConsumer<FixtureScreen, GuiGraphicsExtractor> NOTHING = (_, _) -> { };

    private final Map<String, String> expected = new LinkedHashMap<>();
    private final List<String> expectedOnHud = new ArrayList<>();
    private final UiChecks checks = UiChecks.forMod("ui_checks_fixture");
    private int number = 9;
    private boolean motion = true;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (FastTest.isSelected()) {
            return;
        }
        rows();
        gaps();
        rightButtons();
        rightButtonsBesideInputs();
        buttonPadding();
        texts();
        numbers();
        motion();
        UiReport report = checks.run(context);
        List<String> wrong = new ArrayList<>();
        List<String> unexpected = new ArrayList<>(report.findings());
        expected.forEach((name, message) -> {
            List<String> found = report.findings().stream().filter(finding -> finding.startsWith(name + ": ")).toList();
            boolean right = message == null ? found.isEmpty() : found.size() == 1 && found.getFirst().startsWith(name + ": " + message);
            unexpected.removeAll(found);
            if (!right) {
                wrong.add(name + " should give " + (message == null ? "nothing" : message) + " and gave " + found);
            }
        });
        wrong.addAll(differences(expectedOnHud, unexpected));
        motionSettingCounts(context, wrong);
        ClientGameTestServers.withDedicatedServer(context, "UI checks fixture", _ -> {
            vanillaPasses(context, wrong);
            hudInAWorld(context, wrong);
            hudBehindAGameScreen(context, wrong);
        });
        failsWhenAsked(context, wrong);
        if (!wrong.isEmpty()) {
            throw new AssertionError(String.join("\n", wrong));
        }
    }

    private void rows() {
        fails("Rows, one row starts late", EDGES + ": row \"Save | Cancel\" spans x 24 to 220, the other rows 20 to 220 (off by 4 and 0)", screen -> {
            screen.button("One", LEFT, 40, 98);
            screen.button("Two", 122, 40, 98);
            screen.button("Wide", LEFT, 64, 200);
            screen.button("Save", 24, 88, 94);
            screen.button("Cancel", 122, 88, 98);
        }, NOTHING);
        passes("Rows, one column", screen -> {
            screen.button("One", LEFT, 40, 98);
            screen.button("Two", 122, 40, 98);
            screen.button("Wide", LEFT, 64, 200);
            screen.button("Done", screen.width / 2 - 100, screen.height - 28, 200);
        }, NOTHING);
    }

    private void gaps() {
        fails("Gaps, one is wider", GAPS + ": the gap between \"B\" and \"C\" is 7, the other gaps side by side are 4", screen -> {
            screen.button("A", LEFT, 40, 40);
            screen.button("B", 64, 40, 40);
            screen.button("C", 111, 40, 40);
            screen.button("D", 155, 40, 40);
        }, NOTHING);
        fails("Gaps, one row is lower", GAPS + ": the gap between \"B\" and \"C\" is 6, the other gaps above each other are 4", screen -> {
            screen.button("A", LEFT, 40, 80);
            screen.button("B", LEFT, 64, 80);
            screen.button("C", LEFT, 90, 80);
            screen.button("D", LEFT, 114, 80);
        }, NOTHING);
        fails("Gaps, different on consecutive rows", GAPS + ": the gap between \"C\" and \"D\" is 6, the other gaps side by side are 4", screen -> {
            screen.button("A", LEFT, 40, 98);
            screen.button("B", 122, 40, 98);
            screen.button("C", LEFT, 64, 96);
            screen.button("D", 122, 64, 98);
        }, NOTHING);
        passes("Gaps, centred footer has its own spacing", screen -> {
            screen.button("A", LEFT, 40, 98);
            screen.button("B", 122, 40, 98);
            int halfGap = 4;
            screen.button("Save", screen.width / 2 - halfGap - Button.DEFAULT_WIDTH, screen.height - 28, Button.DEFAULT_WIDTH);
            screen.button("Cancel", screen.width / 2 + halfGap, screen.height - 28, Button.DEFAULT_WIDTH);
        }, NOTHING);
        passes("Gaps, all equal with a section break", screen -> {
            screen.button("A", LEFT, 40, 40);
            screen.button("B", 64, 40, 40);
            screen.button("C", 108, 40, 40);
            screen.button("Wide", LEFT, 64, 128);
            screen.button("Next section", LEFT, 104, 128);
        }, NOTHING);
    }

    private void rightButtons() {
        BiConsumer<FixtureScreen, GuiGraphicsExtractor> labels = (screen, graphics) -> {
            screen.text(graphics, "Colour", LEFT, 46);
            screen.text(graphics, "Size", LEFT, 70);
        };
        fails("Right-hand buttons, two widths", RIGHT_BUTTONS + ": the right-hand buttons have the widths 50 (\"Reset\"), 60 (\"Default\")", screen -> {
            screen.button("Reset", 170, 40, 50);
            screen.button("Default", 160, 64, 60);
        }, labels);
        passes("Right-hand buttons, one width", screen -> {
            screen.button("Reset", 160, 40, 60);
            screen.button("Default", 160, 64, 60);
        }, labels);
    }

    private void rightButtonsBesideInputs() {
        fails("Right-hand buttons beside inputs, two widths", RIGHT_BUTTONS + ": the right-hand buttons have the widths 46 (\"Reset\"), 56 (\"Default\")", screen -> {
            screen.add(input("One", 40, 150));
            screen.button("Reset", 174, 40, 46);
            screen.add(input("Two", 64, 140));
            screen.button("Default", 164, 64, 56);
        }, NOTHING);
        fails("Right-hand buttons after a stepper", RIGHT_BUTTONS + ": the right-hand buttons have the widths 46 (\"Reset\"), 56 (\"Default\")", screen -> {
            screen.add(input("One", 40, 126));
            screen.button("+", 150, 40, 20);
            screen.button("Reset", 174, 40, 46);
            screen.add(input("Two", 64, 140));
            screen.button("Default", 164, 64, 56);
        }, NOTHING);
        passes("A trailing stepper is not an action", screen -> {
            screen.add(input("One", 40, 152));
            screen.button("-", 176, 40, 20);
            screen.button("+", 200, 40, 20);
            screen.add(input("Two", 64, 150));
            screen.button("Reset", 174, 64, 46);
        }, NOTHING);
        passes("Right-hand buttons beside inputs, one width", screen -> {
            screen.add(input("One", 40, 150));
            screen.button("Reset", 174, 40, 46);
            screen.add(input("Two", 64, 150));
            screen.button("Clear", 174, 64, 46);
        }, NOTHING);
    }

    private static EditBox input(String name, int y, int width) {
        return new EditBox(Minecraft.getInstance().font, LEFT, y, width, 20, Component.literal(name));
    }

    private void buttonPadding() {
        String warning = "cramped button labels: \"Save\"";
        fails("Padding, tight", warning, screen ->
                screen.button("Save", LEFT, 40, Minecraft.getInstance().font.width("Save") + 6), NOTHING);
        passes("Padding, equal", screen -> {
            var font = Minecraft.getInstance().font;
            screen.button("Save", LEFT, 40, font.width("Save") + Button.DEFAULT_HEIGHT - font.lineHeight);
        }, NOTHING);
        fails("Padding, custom widget", warning, screen -> customLabel(screen, Button.DEFAULT_HEIGHT, 2, 5, "Save"), NOTHING);
        passes("Padding, panel", screen -> customLabel(screen, 60, 2, 4, "Panel"), NOTHING);
        passes("Padding, two lines", screen ->
                customLabel(screen, 2 * Minecraft.getInstance().font.lineHeight + 12, 6, 6, "Save", "now"), NOTHING);
    }

    private static void customLabel(FixtureScreen screen, int height, int left, int top, String... lines) {
        screen.add(new AbstractWidget(LEFT, 40, 100, height, Component.empty()) {
            @Override
            protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
                int y = getY() + top;
                for (String line : lines) {
                    screen.text(graphics, line, getX() + left, y);
                    y += Minecraft.getInstance().font.lineHeight;
                }
            }

            @Override
            protected void updateWidgetNarration(NarrationElementOutput output) {
                defaultButtonNarrationText(output);
            }
        });
    }

    private void texts() {
        fails("Text, inside an empty button", TEXT + ": \"Stray\" overlaps the widget \"\"", screen ->
                screen.button("", LEFT, 40, 100), (screen, graphics) -> screen.text(graphics, "Stray", 50, 46));
        fails("Text, over a custom widget", TEXT + ": \"Stray\" overlaps the widget \"\"", screen -> {
            ImageWidget image = ImageWidget.texture(60, 20, Identifier.withDefaultNamespace("textures/gui/title/mojangstudios.png"), 60, 20);
            image.setPosition(LEFT, 40);
            screen.add(image);
        }, (screen, graphics) -> screen.text(graphics, "Stray", 30, 46));
        passes("Text, an outlined label", _ -> { }, (screen, graphics) -> {
            for (int x = -1; x <= 1; x++) {
                screen.text(graphics, "Outlined", LEFT + x, 40);
            }
        });
        fails("Text, a label too long for its button", TEXT + ": \"A label that needs far more room\" is cut off", screen ->
                screen.button("A label that needs far more room", LEFT, 40, 60), NOTHING);
        fails("Text, past the right edge", TEXT + ": \"Off the edge\" leaves the screen", _ -> { }, (screen, graphics) ->
                screen.text(graphics, "Off the edge", screen.width - 10, 40));
        fails("Text, over a button", TEXT + ": \"A note over it\" overlaps the widget \"Go\"", screen ->
                screen.button("Go", 80, 40, 60), (screen, graphics) -> screen.text(graphics, "A note over it", LEFT, 46));
        fails("Text, over other text", TEXT + ": \"First line\" overlaps \"Second line\"", _ -> { }, (screen, graphics) -> {
            screen.text(graphics, "First line", LEFT, 40);
            screen.text(graphics, "Second line", LEFT, 44);
        });
        String block = LINES + ": the 2 lines from \"Drag it with the mouse\" are in the middle of the screen, and they are aligned left";
        fails("Text, a block in the middle", block, _ -> { }, (screen, graphics) -> middle(screen, graphics, false));
        passes("Text, a centred block in the middle", _ -> { }, (screen, graphics) -> middle(screen, graphics, true));
        fails("Text, a block that shows on hover", block, screen -> screen.button("Hover", LEFT, 40, 60), (screen, graphics) -> {
            if (((AbstractWidget) screen.children().getFirst()).isHovered()) {
                middle(screen, graphics, false);
            }
        });
        passes("Text, a centred block that shows on hover", screen -> screen.button("Hover", LEFT, 40, 60), (screen, graphics) -> {
            if (((AbstractWidget) screen.children().getFirst()).isHovered()) {
                middle(screen, graphics, true);
            }
        });
        passes("Text, two lines and a typed value", screen -> {
            screen.button("Go", 110, 40, 60);
            EditBox typed = input("Name", 80, 150);
            typed.setValue("A typed name that is a good deal longer than its box");
            screen.add(typed);
            EditBox focused = input("Focused", 104, 150);
            focused.setValue("Home");
            screen.add(focused);
            screen.setFocused(focused);
        }, (screen, graphics) -> {
            screen.text(graphics, "First line", LEFT, 41);
            screen.text(graphics, "Second line", LEFT, 50);
        });
    }

    private static void middle(FixtureScreen screen, GuiGraphicsExtractor graphics, boolean centred) {
        Font font = Minecraft.getInstance().font;
        String first = "Drag it with the mouse";
        String second = "or press a key";
        int left = (screen.width - font.width(first)) / 2;
        screen.text(graphics, first, left, 120);
        screen.text(graphics, second, centred ? (screen.width - font.width(second)) / 2 : left, 130);
    }

    private void numbers() {
        checks.changeNumbers(context -> context.runOnClient(_ -> number = 10))
                .changeNumbers(context -> context.runOnClient(_ -> number = 9));
        expected.put("Speed", NUMBERS + ": the box of the Speed went from");
        checks.hud("Speed", graphics -> hudText(graphics, number + " blocks", LEFT, 150));
        expected.put("Height", null);
        checks.hud("Height", graphics -> {
            String shown = String.valueOf(number);
            graphics.fill(24, 176, 79, 191, 0x80000000);
            Font font = Minecraft.getInstance().font;
            graphics.text(font, shown, 40 - font.width(shown), 180, 0xFFFFFFFF);
            graphics.text(font, "blocks", 44, 180, 0xFFFFFFFF);
        });
        expected.put("Small window", NUMBERS + ": the box of the Small window went from");
        checks.hud("Small window", graphics -> hudText(graphics, (isSmallWindow() ? number : 9) + " only there", 200, 150));
        BiConsumer<FixtureScreen, GuiGraphicsExtractor> overSpeed = (screen, graphics) -> screen.text(graphics, "Click to move", LEFT, 152);
        expected.put("Over the HUD without blur", TEXT + ": \"Click to move\" overlaps \"9 blocks\" in Speed");
        checks.screen("Over the HUD without blur", () -> new FixtureScreen(_ -> { }, overSpeed).withoutBlur());
        expected.put("Over the HUD, opaque background", null);
        checks.screen("Over the HUD, opaque background", () -> new FixtureScreen(_ -> { }, (screen, graphics) -> {
            graphics.fill(0, 0, screen.width, screen.height, 0xFF202020);
            overSpeed.accept(screen, graphics);
        }).withoutBlur());
        passes("Over the HUD with blur", _ -> { }, overSpeed);
        expectedOnHud.add("HUD: " + TEXT + ": \"100\" in Left overlaps \"100\" in Right");
        expectedOnHud.add("HUD: " + PLACES + ": the boxes of Left and Right overlap");
        checks.hud("Left", graphics -> hudText(graphics, "100", 200, 180));
        checks.hud("Right", graphics -> hudText(graphics, "100", 200, 182));
    }

    /** In a dark box, which is what makes white text readable on snow. */
    private static void hudText(GuiGraphicsExtractor graphics, String text, int x, int y) {
        Font font = Minecraft.getInstance().font;
        graphics.fill(x - PADDING, y - PADDING, x + font.width(text) - 1 + PADDING, y + LETTER_ROWS + PADDING, 0x80000000);
        graphics.text(Minecraft.getInstance().font, text, x, y, 0xFFFFFFFF);
    }

    private static boolean isSmallWindow() {
        return Minecraft.getInstance().getWindow().getWidth() < 1920;
    }

    private static List<String> differences(List<String> expected, List<String> findings) {
        List<String> wrong = new ArrayList<>();
        expected.stream().filter(start -> findings.stream().noneMatch(finding -> finding.startsWith(start)))
                .forEach(start -> wrong.add("nothing reports " + start));
        findings.stream().filter(finding -> expected.stream().noneMatch(finding::startsWith))
                .forEach(finding -> wrong.add("no case expects " + finding));
        return wrong;
    }

    /** What only a real frame shows: words as the game draws them, the game's own HUD, and a state that moves an element. */
    private static void hudInAWorld(ClientGameTestContext context, List<String> wrong) {
        boolean[] raining = {false};
        UiReport report = UiChecks.forMod("ui_checks_fixture_hud")
                .hud("Filled up", graphics -> hudText(graphics, "8,   64,   8", LEFT, 60))
                .hud("Plain", graphics -> hudText(graphics, "8, 64, 8", LEFT, 100))
                .hud("Over the hotbar", graphics -> hudText(graphics, "Ready", graphics.guiWidth() / 2, graphics.guiHeight() - 15))
                .hud("Jumps", graphics -> hudText(graphics, "Clear", LEFT, raining[0] ? 170 : 140))
                .hudState("rain", _ -> raining[0] = true, _ -> raining[0] = false)
                .run(context);
        wrong.addAll(differences(List.of(
                "HUD: " + LINES + ": \"8, 64, 8\" is filled up with spaces, in Filled up",
                "HUD: " + PLACES + ": Over the hotbar covers the game's own HUD",
                "HUD: " + TEXT + ": \"Ready\" in Over the hotbar overlaps the game's HUD",
                "HUD: " + PLACES + ": Jumps moved by 0,30, and nothing is in the way at the old place"), report.findings()));
    }

    /** Reaches from the top of the screen past the title of the options. */
    private static void hudBehindAGameScreen(ClientGameTestContext context, List<String> wrong) {
        boolean[] hides = {false};
        Consumer<GuiGraphicsExtractor> hud = graphics -> {
            Minecraft client = Minecraft.getInstance();
            if (hides[0] && client.gui.screen() != null) {
                return;
            }
            int lines = 6;
            int left = (graphics.guiWidth() - client.font.width("Behind")) / 2;
            graphics.fill(left - PADDING, 0, left + client.font.width("Behind") - 1 + PADDING, 10 * (lines - 1) + LETTER_ROWS + 2 * PADDING, 0x80000000);
            for (int line = 0; line < lines; line++) {
                graphics.text(client.font, "Behind", left, PADDING + 10 * line, 0xFFFFFFFF);
            }
        };
        context.runOnClient(_ -> HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("fixture", "behind"), (graphics, _) -> hud.accept(graphics)));
        for (boolean hidden : new boolean[] {false, true}) {
            hides[0] = hidden;
            UiReport report = UiChecks.forMod("ui_checks_fixture_behind")
                    .screen("Options", () -> new OptionsScreen(new TitleScreen(), Minecraft.getInstance().options))
                    .hud("Behind", hud)
                    .run(context);
            wrong.addAll(differences(hidden ? List.of() : List.of("Options: " + TEXT + ": \"Options\" overlaps \"Behind\" in Behind, which still shows"),
                    report.findings()));
        }
        hides[0] = true;
    }

    private void motion() {
        fails("Motion, slides in", MOTION + ": \"Slide\" goes from", _ -> { }, slide(() -> true));
        fails("Motion, only in the small window", MOTION + ": \"Slide\" goes from", _ -> { }, slide(UiChecksTest::isSmallWindow));
        fails("Motion, a sprite that cycles", MOTION + ": the sprite at", _ -> { }, (_, graphics) -> graphics.blitSprite(
                RenderPipelines.GUI_TEXTURED, Identifier.withDefaultNamespace("icon/ping_" + (1 + Util.getMillis() / 100 % 5)), LEFT, 40, 10, 8));
        passes("Motion, three sprites that change once each", _ -> { }, spritesChangingOnce());
        passes("Motion, still", screen -> screen.button("Still", LEFT, 40, 60), NOTHING);
    }

    private void motionSettingCounts(ClientGameTestContext context, List<String> wrong) {
        motion = false;
        UiReport obeyed = UiChecks.forMod("ui_checks_fixture_motion")
                .motionSetting(() -> motion, on -> motion = on)
                .screen("Obeys", () -> new FixtureScreen(_ -> { }, slide(() -> motion)))
                .screen("Ignores", () -> new FixtureScreen(_ -> { }, slide(() -> true)))
                .run(context);
        if (obeyed.findings().size() != 1 || !obeyed.findings().getFirst().startsWith("Ignores: " + MOTION)) {
            wrong.add("only the screen that ignores the motion setting should be reported, and the findings are " + obeyed.findings());
        }
        if (motion) {
            wrong.add("the motion setting was off before the check and is on after it");
        }
    }

    private static BiConsumer<FixtureScreen, GuiGraphicsExtractor> spritesChangingOnce() {
        Map<FixtureScreen, Long> opened = new WeakHashMap<>();
        return (screen, graphics) -> {
            long open = Util.getMillis() - opened.computeIfAbsent(screen, _ -> Util.getMillis());
            for (int icon = 0; icon < 3; icon++) {
                String sprite = open > 200 * (icon + 1) ? "icon/ping_5" : "icon/ping_1";
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Identifier.withDefaultNamespace(sprite), LEFT + 20 * icon, 40, 10, 8);
            }
        };
    }

    /** Slides every time the window is laid out anew, which a real entrance does too. */
    private static BiConsumer<FixtureScreen, GuiGraphicsExtractor> slide(BooleanSupplier moves) {
        long[] opened = {0};
        Screen[] slid = {null};
        return (screen, graphics) -> {
            if (slid[0] != screen) {
                slid[0] = screen;
                opened[0] = Util.getMillis();
            }
            long left = Math.max(0, SLIDE_MILLIS - (Util.getMillis() - opened[0]));
            screen.text(graphics, "Slide", LEFT + (moves.getAsBoolean() ? (int) left / 4 : 0), 40);
        };
    }

    /** Takes every widget of these screens for a mod's, which a mod that copies the game's look would have. */
    private static void vanillaPasses(ClientGameTestContext context, List<String> wrong) {
        Map<String, Function<Minecraft, Screen>> screens = new LinkedHashMap<>();
        screens.put("Pause", _ -> new PauseScreen(true));
        screens.put("Options", client -> new OptionsScreen(new TitleScreen(), client.options));
        screens.put("Sound", client -> new SoundOptionsScreen(new TitleScreen(), client.options));
        screens.put("Skin", client -> new SkinCustomizationScreen(new TitleScreen(), client.options));
        screens.put("Controls", client -> new ControlsScreen(new TitleScreen(), client.options));
        screens.put("Keys", client -> new KeyBindsScreen(new TitleScreen(), client.options));
        screens.put("Language", client -> new LanguageSelectScreen(new TitleScreen(), client.options, client.getLanguageManager()));
        UiChecks vanilla = UiChecks.forMod("ui_checks_fixture_vanilla");
        screens.forEach((name, screen) -> vanilla.vanillaScreen(name,
                context2 -> context2.setScreen(() -> screen.apply(Minecraft.getInstance())), _ -> true));
        vanilla.run(context).findings().forEach(finding -> wrong.add("the game's own screen should pass: " + finding));
        UiReport unregistered = UiChecks.forMod("ui_checks_fixture_skip").screen("Title", TitleScreen::new).run(context);
        if (!unregistered.findings().isEmpty()) {
            wrong.add("the game's own screen should be skipped: " + unregistered.findings());
        }
    }

    private static void failsWhenAsked(ClientGameTestContext context, List<String> wrong) {
        UiChecks strict = UiChecks.forMod("ui_checks_fixture_strict").failOnFindings()
                .screen("Strict", () -> new FixtureScreen(_ -> { }, (screen, graphics) -> screen.text(graphics, "Off", -5, 40)));
        if (passes(strict, context)) {
            wrong.add("failOnFindings should fail the run");
        }
        strict.list("Strict: " + TEXT + ": \"Off\" leaves the screen", "the case for a listed finding");
        if (!passes(strict, context)) {
            wrong.add("a listed finding should not fail the run");
        }
        strict.list("Strict: " + GAPS, "the case for a finding that is gone");
        if (passes(strict, context)) {
            wrong.add("a listed finding that is gone should fail the run");
        }
    }

    private static boolean passes(UiChecks checks, ClientGameTestContext context) {
        try {
            checks.run(context);
            return true;
        } catch (AssertionError failed) {
            return false;
        }
    }

    private void fails(String name, String message, Consumer<FixtureScreen> layout, BiConsumer<FixtureScreen, GuiGraphicsExtractor> drawing) {
        expected.put(name, message);
        checks.screen(name, () -> new FixtureScreen(layout, drawing));
    }

    private void passes(String name, Consumer<FixtureScreen> layout, BiConsumer<FixtureScreen, GuiGraphicsExtractor> drawing) {
        fails(name, null, layout, drawing);
    }
}
