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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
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
    /** What the server changed has to reach the client, and an element may take some ticks to follow it. */
    private static final int STATE_TICKS = 15;
    /** Options.java:296. The client GameTest API may have turned it off. */
    private static final int DEFAULT_BLUR = 5;
    private static final int MOTION_MILLIS = 1000;
    /** A button that is switched on or off changes its sprite once. */
    private static final int ANIMATED_SPRITE_CHANGES = 2;
    private static final List<String> CONFIG_LIBRARIES = List.of("me.shedaniel.", "dev.isxander.");

    private final String modId;
    private final List<ScreenCase> screens = new ArrayList<>();
    private final Map<String, Consumer<GuiGraphicsExtractor>> huds = new LinkedHashMap<>();
    private final List<Consumer<ClientGameTestContext>> numberChanges = new ArrayList<>();
    private final List<HudState> hudStates = new ArrayList<>();
    private BooleanSupplier motionIsOn;
    private Consumer<Boolean> setMotion;
    private boolean failOnFindings;

    private record ScreenCase(String name, Consumer<ClientGameTestContext> open, Predicate<AbstractWidget> added) {
    }

    private record HudState(String name, Consumer<ClientGameTestContext> begin, Consumer<ClientGameTestContext> end) {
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

    public UiChecks hud(String name, Consumer<GuiGraphicsExtractor> draw) {
        huds.put(name, draw);
        return this;
    }

    /**
     * Adds a step that changes numbers the HUD shows, and none of its words. The steps run in order in every window size, so
     * the last one puts the numbers back.
     */
    public UiChecks changeNumbers(Consumer<ClientGameTestContext> step) {
        numberChanges.add(step);
        return this;
    }

    /**
     * Adds a state of the game that the HUD is judged in too, such as two boss bars.
     *
     * @param begin brings the state about
     * @param end   takes it away again
     */
    public UiChecks hudState(String name, Consumer<ClientGameTestContext> begin, Consumer<ClientGameTestContext> end) {
        hudStates.add(new HudState(name, begin, end));
        return this;
    }

    /** Names the mod's own option for motion, where false turns every animation off. The check puts its value back. */
    public UiChecks motionSetting(BooleanSupplier isOn, Consumer<Boolean> set) {
        motionIsOn = Objects.requireNonNull(isOn, "isOn");
        setMotion = Objects.requireNonNull(set, "set");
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
        int blur = context.computeOnClient(client -> client.options.menuBackgroundBlurriness().get());
        UiTrace.setChecking(true);
        try {
            context.runOnClient(client -> client.options.menuBackgroundBlurriness().set(DEFAULT_BLUR));
            for (View view : views(context)) {
                show(context, view);
                for (ScreenCase screen : screens) {
                    check(context, screen, view, report);
                }
                if (!huds.isEmpty()) {
                    checkHuds(context, view, report);
                }
            }
        } finally {
            UiTrace.setChecking(false);
            closeScreen(context);
            context.runOnClient(client -> client.options.menuBackgroundBlurriness().set(blur));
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

    private void check(ClientGameTestContext context, ScreenCase screen, View view, UiReport report) {
        closeScreen(context);
        screen.open.accept(context);
        String skipped = context.computeOnClient(client -> skipReason(client.gui.screen(), screen));
        if (skipped != null) {
            if (screen.added == null) {
                addHud(context, screen.name, view.toString(), context.computeOnClient(client ->
                        UiRules.overHud(read(client, screen), UiLayout.ofHuds(client, huds).shownNow(client))), report);
            }
            UiDump.write(modId, screen.name, view.toString(), "skipped", read(context, screen));
            UiDump.write(modId, screen.name, view.toString(), "game", context.computeOnClient(client -> UiLayout.ofHuds(client, huds).withGameHud(client)));
            report.skip(screen.name, skipped);
            return;
        }
        Finding motion = motion(context, screen);
        if (motion != null) {
            report.add(context, screen.name, view.toString(), List.of(motion));
        }
        context.waitTicks(SETTLE_TICKS);
        UiLayout layout = read(context, screen);
        UiDump.write(modId, screen.name, view.toString(), "", layout);
        for (AbstractWidget widget : context.computeOnClient(client -> UiLayout.widgets(client.gui.screen()))) {
            UiDump.write(modId, screen.name, view.toString(), "hover " + widget.getMessage().getString(), context.computeOnClient(client ->
                    UiLayout.of(client, client.gui.screen(), screen.added, widget.getX() + widget.getWidth() / 2, widget.getY() + widget.getHeight() / 2)));
        }
        UiDump.write(modId, screen.name, view.toString(), "game", context.computeOnClient(client -> UiLayout.ofHuds(client, huds).withGameHud(client)));
        report.saw(screen.name, layout.groups().stream().mapToLong(group -> group.widgets().size()).sum(), layout.texts().size());
        report.add(context, screen.name, view.toString(), UiRules.judge(layout));
        report.add(context, screen.name, view.toString(), context.computeOnClient(client -> hovered(client, screen)));
        if (screen.added == null && !layout.blursHud()) {
            addHud(context, screen.name, view.toString(),
                    UiRules.overHud(layout, context.computeOnClient(client -> UiLayout.ofHuds(client, huds))), report);
        }
    }

    /** What the screen shows while the mouse is on one of its widgets, such as a tooltip. */
    private static List<Finding> hovered(Minecraft client, ScreenCase screen) {
        List<Finding> findings = new ArrayList<>(UiRules.blocks(read(client, screen)));
        for (AbstractWidget widget : UiLayout.widgets(client.gui.screen())) {
            if (widget.visible && (screen.added == null || screen.added.test(widget))) {
                findings.addAll(UiRules.blocks(UiLayout.of(client, client.gui.screen(), screen.added,
                        widget.getX() + widget.getWidth() / 2, widget.getY() + widget.getHeight() / 2)));
            }
        }
        return findings;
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
        return context.computeOnClient(client -> read(client, screen));
    }

    private static UiLayout read(Minecraft client, ScreenCase screen) {
        return UiLayout.of(client, client.gui.screen(), screen.added);
    }

    private Finding motion(ClientGameTestContext context, ScreenCase screen) {
        if (setMotion == null) {
            Finding moving = watch(context, screen);
            return moving == null ? null : because(moving, "no setting turns motion off");
        }
        boolean before = context.computeOnClient(_ -> motionIsOn.getAsBoolean());
        try {
            context.runOnClient(_ -> setMotion.accept(false));
            closeScreen(context);
            screen.open.accept(context);
            Finding still = watch(context, screen);
            return still == null ? null : because(still, "the setting that turns motion off is set");
        } finally {
            context.runOnClient(_ -> setMotion.accept(before));
        }
    }

    private static Finding because(Finding finding, String reason) {
        return new Finding(finding.rule(), finding.subject(), finding.message() + ", and " + reason, finding.boxes());
    }

    private static Finding watch(ClientGameTestContext context, ScreenCase screen) {
        UiLayout before = read(context, screen);
        Map<Box, Integer> spriteChanges = new HashMap<>();
        long end = Util.getMillis() + MOTION_MILLIS;
        while (Util.getMillis() < end) {
            context.waitTick();
            UiLayout after = read(context, screen);
            Finding movement = UiRules.movement(before, after);
            if (movement != null) {
                return movement;
            }
            for (Box changed : UiRules.changedSprites(before, after)) {
                if (spriteChanges.merge(changed, 1, Integer::sum) >= ANIMATED_SPRITE_CHANGES) {
                    return UiRules.animatedSprite(changed);
                }
            }
            before = after;
        }
        return null;
    }

    private void checkHuds(ClientGameTestContext context, View view, UiReport report) {
        closeScreen(context);
        List<UiLayout> seen = new ArrayList<>();
        UiLayout usual = judgeHuds(context, view, view.toString(), report);
        seen.add(usual);
        dump(context, view, "");
        for (HudState state : hudStates) {
            String seenIn = view + " with " + state.name;
            state.begin.accept(context);
            context.waitTicks(STATE_TICKS);
            UiLayout during = judgeHuds(context, view, seenIn, report);
            dump(context, view, state.name);
            addHud(context, "HUD", seenIn, UiHudRules.moves(usual, during), report);
            state.end.accept(context);
            context.waitTicks(STATE_TICKS);
        }
        for (Consumer<ClientGameTestContext> step : numberChanges) {
            step.accept(context);
            context.waitTicks(SETTLE_TICKS);
            UiLayout after = judgeHuds(context, view, view.toString(), report);
            dump(context, view, "numbers " + seen.size());
            for (String name : huds.keySet()) {
                context.<List<Finding>, RuntimeException>computeOnClient(client -> seen.stream()
                                .map(before -> numbersMoved(client, name, before.onlyHud(name), after.onlyHud(name)))
                                .filter(Objects::nonNull).limit(1).toList())
                        .forEach(moved -> addHud(context, name, view.toString(), List.of(moved), report));
            }
            seen.add(after);
        }
    }

    private void dump(ClientGameTestContext context, View view, String state) {
        UiDump.write(modId, "HUD", view.toString(), state, context.computeOnClient(client -> UiLayout.ofHuds(client, huds).withGameHud(client)));
    }

    private UiLayout judgeHuds(ClientGameTestContext context, View view, String seenIn, UiReport report) {
        UiLayout layout = context.computeOnClient(client -> UiLayout.ofHuds(client, huds).withGameHud(client));
        huds.keySet().forEach(name -> report.saw(name, 0, layout.onlyHud(name).texts().size()));
        List<Finding> findings = new ArrayList<>(UiRules.judge(layout));
        findings.addAll(UiHudRules.judge(layout, view.scale));
        addHud(context, "HUD", seenIn, findings, report);
        return layout;
    }

    private void addHud(ClientGameTestContext context, String place, String seenIn, List<Finding> findings, UiReport report) {
        UiTrace.picture(huds.values(), () -> report.add(context, place, seenIn, findings));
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
