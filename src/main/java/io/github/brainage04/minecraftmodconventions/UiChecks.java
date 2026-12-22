package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.UiLayout.Box;
import io.github.brainage04.minecraftmodconventions.UiLayout.Text;
import io.github.brainage04.minecraftmodconventions.UiRules.Finding;
import io.github.brainage04.minecraftmodconventions.UiRules.Rule;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Opens a mod's screens and HUD elements at every GUI scale of a 1920x1080 window and in the game's default window, and
 * reports what breaks the layout rules. Findings are warnings until the mod calls {@link #failOnFindings()}.
 */
public final class UiChecks {
    private static final int FULL_WIDTH = 1920;
    private static final int FULL_HEIGHT = 1080;
    /** The window the game opens without any size option (client/main/Main.java:106). */
    private static final int SMALL_WIDTH = 854;
    private static final int SMALL_HEIGHT = 480;
    private static final int LARGEST_SCALE = 0;
    private static final int SETTLE_TICKS = 2;
    private static final int MOTION_MILLIS = 1000;
    private static final List<String> CONFIG_LIBRARIES = List.of("me.shedaniel.", "dev.isxander.");

    private final String modId;
    private final List<ScreenCase> screens = new ArrayList<>();
    private final Map<String, Consumer<GuiGraphicsExtractor>> huds = new LinkedHashMap<>();
    private final Map<String, List<Consumer<ClientGameTestContext>>> hudNumbers = new LinkedHashMap<>();
    private Consumer<Boolean> motionSetting;
    private boolean failOnFindings;

    private record ScreenCase(String name, Consumer<ClientGameTestContext> open, Predicate<AbstractWidget> added) {
    }

    private record View(int width, int height, int scale) {
        @Override
        public String toString() {
            return width + "x" + height + " at GUI scale " + scale;
        }
    }

    private UiChecks(String modId) {
        this.modId = Objects.requireNonNull(modId, "modId");
    }

    public static UiChecks forMod(String modId) {
        return new UiChecks(modId);
    }

    public UiChecks screen(String name, Supplier<Screen> screen) {
        return screenOpenedBy(name, context -> context.setScreen(screen));
    }

    /** @param open opens the screen, for one that only the server or a key can open */
    public UiChecks screenOpenedBy(String name, Consumer<ClientGameTestContext> open) {
        screens.add(new ScreenCase(name, open, null));
        return this;
    }

    /** @param added picks the widgets the mod put into one of the game's own screens, whose other widgets are not judged */
    public UiChecks vanillaScreen(String name, Consumer<ClientGameTestContext> open, Predicate<AbstractWidget> added) {
        screens.add(new ScreenCase(name, open, Objects.requireNonNull(added, "added")));
        return this;
    }

    /** @param changeNumbers steps that each change numbers the element shows, and none of its words */
    @SafeVarargs
    public final UiChecks hud(String name, Consumer<GuiGraphicsExtractor> draw, Consumer<ClientGameTestContext>... changeNumbers) {
        huds.put(name, draw);
        hudNumbers.put(name, List.of(changeNumbers));
        return this;
    }

    /** @param setting sets the mod's own option for motion, where false turns every animation off */
    public UiChecks motionSetting(Consumer<Boolean> setting) {
        motionSetting = setting;
        return this;
    }

    public UiChecks failOnFindings() {
        failOnFindings = true;
        return this;
    }

    /** Runs in the world the test is in, or on the title screen, and puts the window back afterwards. */
    public UiReport run(ClientGameTestContext context) {
        UiReport report = new UiReport(modId);
        View before = context.computeOnClient(client -> new View(
                client.getWindow().getWidth(), client.getWindow().getHeight(), client.options.guiScale().get()));
        try {
            List<View> views = views(context);
            for (View view : views) {
                show(context, view);
                boolean first = view.equals(views.getFirst());
                for (ScreenCase screen : screens) {
                    check(context, screen, view, first, report);
                }
                if (!huds.isEmpty()) {
                    checkHuds(context, view, first, report);
                }
            }
        } finally {
            closeScreen(context);
            show(context, before);
        }
        report.write();
        if (failOnFindings && !report.findings().isEmpty()) {
            throw new AssertionError(report.summary());
        }
        return report;
    }

    /** The largest scale comes first, because a finding's picture is taken where it is first seen. */
    private static List<View> views(ClientGameTestContext context) {
        List<View> views = new ArrayList<>();
        for (int scale = largestScale(context, FULL_WIDTH, FULL_HEIGHT); scale >= 1; scale--) {
            views.add(new View(FULL_WIDTH, FULL_HEIGHT, scale));
        }
        views.add(new View(SMALL_WIDTH, SMALL_HEIGHT, largestScale(context, SMALL_WIDTH, SMALL_HEIGHT)));
        return views;
    }

    private static int largestScale(ClientGameTestContext context, int width, int height) {
        context.getInput().resizeWindow(width, height);
        context.waitTick();
        return context.computeOnClient(client -> client.getWindow().calculateScale(LARGEST_SCALE, client.isEnforceUnicode()));
    }

    private static void show(ClientGameTestContext context, View view) {
        context.getInput().resizeWindow(view.width, view.height);
        context.runOnClient(client -> {
            client.options.guiScale().set(view.scale);
            client.resizeGui();
        });
        context.waitTicks(SETTLE_TICKS);
    }

    private static void closeScreen(ClientGameTestContext context) {
        context.setScreen(() -> null);
        context.waitTick();
    }

    private void check(ClientGameTestContext context, ScreenCase screen, View view, boolean first, UiReport report) {
        closeScreen(context);
        screen.open.accept(context);
        String skipped = context.computeOnClient(client -> skipReason(client.gui.screen(), screen));
        if (skipped != null) {
            report.skip(screen.name, skipped);
            return;
        }
        if (first) {
            Finding motion = motion(context, screen);
            if (motion != null) {
                report.add(context, screen.name, view.toString(), List.of(motion));
            }
        }
        context.waitTicks(SETTLE_TICKS);
        UiLayout layout = read(context, screen);
        report.saw(screen.name, layout.groups().stream().mapToLong(group -> group.widgets().size()).sum(), layout.texts().size());
        report.add(context, screen.name, view.toString(), UiRules.judge(layout));
    }

    private static String skipReason(Screen screen, ScreenCase expected) {
        if (screen == null) {
            throw new AssertionError("Nothing opened for the screen \"" + expected.name + "\"");
        }
        for (Class<?> type = screen.getClass(); type != null; type = type.getSuperclass()) {
            String name = type.getName();
            if (CONFIG_LIBRARIES.stream().anyMatch(name::startsWith)) {
                return "a config library lays it out (" + name + ")";
            }
        }
        return expected.added == null && UiLayout.isVanilla(screen) ? "it is the game's own screen" : null;
    }

    private static UiLayout read(ClientGameTestContext context, ScreenCase screen) {
        return context.computeOnClient(client -> UiLayout.of(client, client.gui.screen(), screen.added));
    }

    private Finding motion(ClientGameTestContext context, ScreenCase screen) {
        Finding moving = watch(context, screen);
        if (moving == null) {
            return null;
        }
        if (motionSetting == null) {
            return because(moving, "no setting turns motion off");
        }
        try {
            context.runOnClient(_ -> motionSetting.accept(false));
            closeScreen(context);
            screen.open.accept(context);
            Finding still = watch(context, screen);
            return still == null ? null : because(still, "the setting that turns motion off is set");
        } finally {
            context.runOnClient(_ -> motionSetting.accept(true));
        }
    }

    private static Finding because(Finding finding, String reason) {
        return new Finding(finding.rule(), finding.subject(), finding.message() + ", and " + reason, finding.boxes());
    }

    private static Finding watch(ClientGameTestContext context, ScreenCase screen) {
        UiLayout before = read(context, screen);
        long end = Util.getMillis() + MOTION_MILLIS;
        while (Util.getMillis() < end) {
            context.waitTick();
            UiLayout after = read(context, screen);
            Finding movement = UiRules.movement(before, after);
            if (movement != null) {
                return movement;
            }
            before = after;
        }
        return null;
    }

    private void checkHuds(ClientGameTestContext context, View view, boolean first, UiReport report) {
        closeScreen(context);
        UiLayout layout = context.computeOnClient(client -> UiLayout.ofHuds(client, huds));
        huds.keySet().forEach(name -> report.saw(name, 0, layout.texts().stream().filter(text -> text.hud().equals(name)).count()));
        report.add(context, "HUD", view.toString(), UiRules.judge(layout));
        if (first) {
            huds.forEach((name, draw) -> checkNumbers(context, name, draw, view, report));
        }
    }

    private void checkNumbers(ClientGameTestContext context, String name, Consumer<GuiGraphicsExtractor> draw, View view, UiReport report) {
        Map<String, Consumer<GuiGraphicsExtractor>> hud = Map.of(name, draw);
        List<UiLayout> seen = new ArrayList<>();
        seen.add(context.computeOnClient(client -> UiLayout.ofHuds(client, hud)));
        for (Consumer<ClientGameTestContext> step : hudNumbers.get(name)) {
            step.accept(context);
            context.waitTicks(SETTLE_TICKS);
            UiLayout after = context.computeOnClient(client -> UiLayout.ofHuds(client, hud));
            for (UiLayout before : seen) {
                Finding moved = context.computeOnClient(client -> numbersMoved(client, name, before, after));
                if (moved != null) {
                    report.add(context, name, view.toString(), List.of(moved));
                    return;
                }
            }
            seen.add(after);
        }
    }

    private static Finding numbersMoved(Minecraft client, String name, UiLayout before, UiLayout after) {
        Box from = before.drawn();
        Box to = after.drawn();
        if (from == null || to == null) {
            return null;
        }
        String movement = OverlayStillness.movement(frame(client, name, before, from), frame(client, name, after, to));
        return movement == null ? null
                : new Finding(Rule.NUMBERS, name, movement + " (" + texts(before) + " to " + texts(after) + ")", List.of(from, to));
    }

    private static OverlayStillness.Frame frame(Minecraft client, String name, UiLayout layout, Box box) {
        OverlayStillness.Frame frame = new OverlayStillness.Frame(name, "", box.x(), box.y(), box.width(), box.height());
        for (Text text : layout.texts()) {
            frame.line(FixedNumbers.parts(text.text(), client.font::width), text.whole().x(), text.whole().y());
        }
        return frame;
    }

    private static List<String> texts(UiLayout layout) {
        return layout.texts().stream().map(Text::text).toList();
    }
}
