package io.github.brainage04.fixture;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.brainage04.fixture.mixin.AutosaveTimerAccessor;
import io.github.brainage04.minecraftmodconventions.ClientGameTestAdvancements;
import io.github.brainage04.minecraftmodconventions.ClientGameTestCommands;
import io.github.brainage04.minecraftmodconventions.ClientGameTestMouse;
import io.github.brainage04.minecraftmodconventions.ClientGameTestRecorder;
import io.github.brainage04.minecraftmodconventions.ClientGameTestServers;
import io.github.brainage04.minecraftmodconventions.ClientGameTestStages;
import io.github.brainage04.minecraftmodconventions.ClientGameTestWaits;
import io.github.brainage04.minecraftmodconventions.FilmMeasurements;
import io.github.brainage04.minecraftmodconventions.FilmSubtitles;
import io.github.brainage04.minecraftmodconventions.InputOverlay;
import io.github.brainage04.minecraftmodconventions.RecordingView;
import io.github.brainage04.minecraftmodconventions.StageOptions;
import io.github.brainage04.minecraftmodconventions.StageViewProbe;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.AbstractContainerEventHandler;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.narration.NarrationTrigger;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import org.jspecify.annotations.Nullable;

/**
 * Runs with the mixins of the recording view applied (a recording) or not (a plain run) and checks
 * what the game does: the fog distances, the blindness fog, the chunk sections below a clip, the cursor in a menu and
 * the server's autosave.
 */
public final class RecordingViewTest implements FabricClientGameTest {
    private static final int CLIP_Y = 64;
    private static final int SETTLE_TICKS = 200;
    private static final int IDLE_TICKS = 5;
    private static final int LOAD_TICKS = 600;
    private static final int PROBE_DISTANCE = 3 * SectionPos.SECTION_SIZE;
    private static final Vec2 START_VIEW = new Vec2(12, 17);
    private static final int VIEW_DISTANCE = 10;
    private static final int RENDER_DISTANCE = 12;
    private static final int SPAWN_Y = 75;
    private static final int STRADDLE_LOW_Y = 66;
    private static final int STRADDLE_HIGH_Y = 70;
    private static final int TYPED_TICKS = 10;
    private static final int ICON_ROW = 10;
    /** The subtitle of an earlier check is gone after this time (SubtitleOverlay.java:23 in 26.3). */
    private static final int SUBTITLE_TICKS = 4 * SharedConstants.TICKS_PER_SECOND;
    private static final int CURSOR_TICKS = 5;
    private static final int AUTOSAVE_TICKS = 10;
    private static final AtomicInteger SAVES = new AtomicInteger();
    private static final int CORNER_BUTTON_SIZE = 20;
    private static final int CURSOR_PIXEL = 300;
    private static final int CAPTION_HEADER = 0x55FFFF;
    private static final int CAPTION_SUBTITLE = 0x90EE90;
    private static final int EFFECT_ICONS_BOTTOM = 25;
    private static final int KEYBOARD_BODY = 0x141414;
    private static final int KEYBOARD_KEY = 0x444444;
    private static final int KEYBOARD_PIXELS = 657 * 178;
    /** The film's margin of 5 GUI pixels at scale 3, and one pixel into the keyboard. */
    private static final int KEYBOARD_EDGE = 5 * 3 + 2;
    /** The least by which a subtitle's backdrop darkens white, and the least area of three rows. */
    private static final int SUBTITLE_SHADE = 40;
    private static final int SUBTITLE_PIXELS = 10_000;
    private static final int SUBTITLE_HALF_WIDTH = 60;
    private static final int SUBTITLES_FROM_BOTTOM = 35;
    private static final int CAPTION_FROM_TOP = 20;
    private static final int MOUSE_FROM_BOTTOM = 80;
    private static final int KEYBOARD_FROM_BOTTOM = 20;
    private static final int ROW_IN_TABLE = 15;
    private static final int CLICK_RATE = 5;
    private static final int CLICK_COUNT = 15;
    private static final int PANEL_SPACE = 4;
    /** A letter looks the same in front of white and black walls. */
    private static final int LETTER_CHANGE = 3;
    /** A letter's shadow is a quarter as bright as the letter. */
    private static final int LETTER_BRIGHTNESS = 160;
    /** The backdrop lets 37% of the wall's light through, so the picture gets this much brighter at its edge. */
    private static final double EDGE_STEP = 1.5D;
    private static final int SECTION_LAST = SectionPos.SECTION_MAX_INDEX;

    private static FogData fog(ClientGameTestContext context) {
        return context.computeOnClient(client -> {
            FogRenderer renderer = new FogRenderer();
            try {
                return renderer.setupFog(
                        client.gameRenderer.mainCamera(),
                        RENDER_DISTANCE, client.getDeltaTracker(), 0f, client.level, false);
            } finally {
                renderer.close();
            }
        });
    }

    private static int sectionsWithGeometryBelow(ClientGameTestContext context, int y) {
        return context.computeOnClient(client -> {
            int count = 0;
            for (var section : client.levelRenderer.visibleSections()) {
                if (section.getRenderOrigin().getY() + SECTION_LAST < y && section.getSectionMesh().hasRenderableLayers()) {
                    count++;
                }
            }
            return count;
        });
    }

    private static net.minecraft.client.renderer.chunk.RenderSectionRegion region(
            net.minecraft.client.Minecraft client, BlockPos pos) {
        var region = new RenderRegionCache().createRegion(client.level, SectionPos.asLong(pos));
        if (region == null) {
            throw new AssertionError("no region for " + pos + ": a section the probe reads is clipped whole");
        }
        return region;
    }

    private static boolean emptyMeshesBelow(ClientGameTestContext context, int y) {
        return context.computeOnClient(client -> {
            int checked = 0;
            for (var section : client.levelRenderer.visibleSections()) {
                if (section.getRenderOrigin().getY() + SECTION_LAST < y) {
                    checked++;
                    if (section.getSectionMesh() != net.minecraft.client.renderer.chunk.CompiledSectionMesh.EMPTY) {
                        return false;
                    }
                }
            }
            if (checked == 0) {
                throw new AssertionError("no visible section lies wholly below y " + y + ", so the check would pass vacuously");
            }
            return true;
        });
    }

    private static boolean fluidAt(ClientGameTestContext context, BlockPos pos) {
        return context.computeOnClient(client -> !region(client, pos).getFluidState(pos).isEmpty());
    }

    private static boolean blockEntityAt(ClientGameTestContext context, BlockPos pos) {
        return context.computeOnClient(client -> region(client, pos).getBlockEntity(pos) != null);
    }

    private static boolean regionBuilt(ClientGameTestContext context, BlockPos pos) {
        return context.computeOnClient(client -> new RenderRegionCache()
                .createRegion(client.level, SectionPos.asLong(pos)) != null);
    }

    private static boolean solidAt(ClientGameTestContext context, BlockPos pos) {
        return context.computeOnClient(client -> !region(client, pos).getBlockState(pos).isAir());
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (System.getenv("CLIP_MEASURE") != null || System.getenv(RecordedServerStopTest.ENVIRONMENT) != null
                || System.getenv(VisibleActionsTest.ENVIRONMENT) != null) {
            return;
        }
        String expected = System.getenv("EXPECTED_RECORDING_VIEW");
        if (expected == null) {
            throw new AssertionError("EXPECTED_RECORDING_VIEW is not set; run this through the recordingViewFixture task");
        }
        if (!expected.equals("true") && !expected.equals("false")) {
            throw new AssertionError("EXPECTED_RECORDING_VIEW is " + expected + ", not true or false");
        }
        boolean recording = Boolean.parseBoolean(expected);
        BuildCount.reset();
        ServerLifecycleEvents.BEFORE_SAVE.register((_, _, _) -> SAVES.incrementAndGet());
        check(RecordingView.active() == recording, "the recording view is active exactly when the run expects it");
        Properties properties = ClientGameTestServers.flatServerProperties();
        properties.setProperty("view-distance", Integer.toString(VIEW_DISTANCE));
        ClientGameTestRecorder.startRecording(context);
        try (TestDedicatedServerContext server = context.worldBuilder().createServer(properties)) {
            ClientGameTestServers.connectToDedicatedServer(context, server, "View");
            if (!recording) {
                checkWholeView(context);
            }
            checkView(context, server, recording);
            ClientGameTestServers.disconnectFromDedicatedServer(context);
            ClientGameTestRecorder.stopRecording(context);
            check(autosaves(context, server), "the server autosaves again after the recording");
        }
    }

    private static void checkWholeView(final ClientGameTestContext context) {
        context.runOnClient(client -> {
            client.player.setXRot(START_VIEW.x);
            client.player.setYRot(START_VIEW.y);
            client.levelExtractor.allChanged();
        });
        context.waitFor(client -> client.player.onGround(), LOAD_TICKS);
        final BlockPos ground = context.computeOnClient(client -> client.player.getOnPos());
        StageViewProbe.waitDuringStage(context, IDLE_TICKS, LOAD_TICKS);
        final float bodyYaw = context.computeOnClient(client -> client.player.yBodyRot);
        check(!context.computeOnClient(client -> client.levelRenderer.isSectionCompiledAndVisible(
                ground.north(PROBE_DISTANCE), 0)), "the rear section was already drawn before the wait");

        ClientGameTestWaits.waitForWholeView(context, IDLE_TICKS, LOAD_TICKS);
        context.runOnClient(client -> {
            check(START_VIEW.equals(client.player.getRotationVector()), "the wait changed the starting view");
            check(client.player.yBodyRot == bodyYaw, "the wait turned the player's body");
            for (final Direction direction : Direction.Plane.HORIZONTAL) {
                check(client.levelRenderer.isSectionCompiledAndVisible(ground.relative(direction, PROBE_DISTANCE), 0),
                        "the first scene would have to build the section to the " + direction);
            }
        });
        context.takeScreenshot("whole-view");

        try {
            ClientGameTestWaits.waitForWholeView(context, 2, 1);
        } catch (AssertionError timeout) {
            check(timeout.getMessage().contains("chunk meshes"), "unexpected failure: " + timeout);
            check(context.computeOnClient(client -> START_VIEW.equals(client.player.getRotationVector())),
                    "the render timeout left the camera turned");
            return;
        }
        throw new AssertionError("two idle ticks cannot fit in one tick");
    }

    /** Whether the server saves the world when its autosave is due. */
    private static boolean autosaves(ClientGameTestContext context, TestDedicatedServerContext server) {
        int before = SAVES.get();
        server.runOnServer(running -> ((AutosaveTimerAccessor) running).setTicksUntilAutosave(1));
        context.waitTicks(AUTOSAVE_TICKS);
        int saves = SAVES.get() - before;
        System.out.println("VIEW autosaves=" + saves);
        return saves > 0;
    }

    private static void checkView(ClientGameTestContext context, TestDedicatedServerContext server, boolean recording) {
        server.runCommand("gamemode spectator @a");
        server.runCommand("execute in minecraft:the_nether run tp @a 0 " + SPAWN_Y + " 0 -45 25");
        context.waitTicks(SETTLE_TICKS);

        FogData air = fog(context);
        System.out.println("VIEW recording=" + recording + " airEnd=" + air.environmentalEnd + " renderEnd="
                + air.renderDistanceEnd + " skyEnd=" + air.skyEnd);
        float[] distances = {air.environmentalStart, air.environmentalEnd, air.renderDistanceStart,
                air.renderDistanceEnd, air.skyEnd, air.cloudEnd};
        for (float distance : distances) {
            check(recording == (distance == Float.MAX_VALUE), "every atmospheric fog distance is off exactly in a recording");
        }

        int below = sectionsWithGeometryBelow(context, CLIP_Y);
        check(below > 0, "the nether has sections below y " + CLIP_Y + " before the clip");
        BuildCount.belowY = CLIP_Y;
        context.runOnClient(client -> client.levelExtractor.allChanged());
        context.waitTicks(SETTLE_TICKS);
        check(BuildCount.BELOW.get() > 0, "the build counter sees sections below y " + CLIP_Y + " compile when nothing is clipped");
        RecordingView.clipBelow(CLIP_Y);
        context.waitTicks(SETTLE_TICKS);
        if (recording) {
            check(emptyMeshesBelow(context, CLIP_Y), "every section wholly below the clip holds the empty mesh");
        }
        int clipped = sectionsWithGeometryBelow(context, CLIP_Y);
        System.out.println("VIEW sectionsWithGeometryBelow before=" + below + " after=" + clipped);
        check(recording ? clipped == 0 : clipped > 0, "sections below the clip have geometry exactly outside a recording");
        context.runOnClient(client -> {
            BuildCount.BELOW.set(0);
            client.levelExtractor.allChanged();
        });
        context.waitTicks(SETTLE_TICKS);
        int rebuilt = BuildCount.BELOW.get();
        System.out.println("VIEW compiles of sections wholly below the clip after a forced rebuild=" + rebuilt);
        check(recording == (rebuilt == 0), "no section wholly below the clip is compiled exactly in a recording");
        BlockPos low = new BlockPos(0, STRADDLE_LOW_Y, 0);
        BlockPos high = new BlockPos(0, STRADDLE_HIGH_Y, 0);
        server.runCommand("execute in minecraft:the_nether run setblock 0 " + STRADDLE_LOW_Y + " 0 minecraft:stone");
        server.runCommand("execute in minecraft:the_nether run setblock 0 " + STRADDLE_HIGH_Y + " 0 minecraft:stone");
        server.runCommand("execute in minecraft:the_nether run setblock 1 " + STRADDLE_LOW_Y + " 0 minecraft:lava");
        server.runCommand("execute in minecraft:the_nether run setblock 2 " + STRADDLE_LOW_Y + " 0 minecraft:chest");
        context.waitTicks(SETTLE_TICKS);
        RecordingView.clipBelow(STRADDLE_HIGH_Y);
        context.waitTicks(SETTLE_TICKS);
        check(solidAt(context, high), "the block at the clip height is read");
        check(solidAt(context, low) != recording, "the block below the clip, in a section the clip straddles, is read exactly outside a recording");
        check(fluidAt(context, new BlockPos(1, STRADDLE_LOW_Y, 0)) != recording, "fluid below the clip is read exactly outside a recording");
        check(blockEntityAt(context, new BlockPos(2, STRADDLE_LOW_Y, 0)) != recording, "a block entity below the clip is read exactly outside a recording");
        check(regionBuilt(context, new BlockPos(0, CLIP_Y - 1, 0)) != recording, "no region is copied for a section wholly below the clip exactly in a recording");
        RecordingView.clearClip();
        context.waitTicks(SETTLE_TICKS);
        check(sectionsWithGeometryBelow(context, CLIP_Y) > 0, "sections below the clip come back");

        server.runCommand("effect give @a minecraft:blindness 60 0 true");
        context.waitTicks(SETTLE_TICKS);
        FogData blind = fog(context);
        System.out.println("VIEW blindEnd=" + blind.environmentalEnd);
        check(blind.environmentalEnd != Float.MAX_VALUE, "blindness fog stays in a recording");
        checkCursorWithoutKeyCaps(context, recording);
        checkClosedMenuLeavesTheViewAlone(context);
        checkAdvancementScene(context, server);
        if (recording) {
            checkChatAboveArmour(context, server);
            // The hold in showStep would end this one.
            ClientGameTestRecorder.showStep(context, "caption", "A caption", "");
            ClientGameTestStages.hold(() -> {
                checkCaptionInAMenu(context);
                checkCaptionBelowEffectIcons(context, server);
            });
            ClientGameTestStages.hold(() -> checkKeyboardOnAnyBackground(context, server));
            ClientGameTestStages.hold(() -> checkSubtitlesAboveTheKeys(context, server));
            ClientGameTestRecorder.showStep(context, "even-space", "Each side has the same space", "No line has a tail");
            ClientGameTestStages.hold(() -> checkSpaceInPanels(context, server));
            checkTypedText(context);
            checkKeyboardMakesRoom(context);
            checkPanelsInAnEditor(context);
            checkHiddenChange(context, server);
            checkSubtitlesThatReachAPanel(context);
        }
        check(autosaves(context, server) == !recording, "the server autosaves exactly outside a recording");
        checkClickCounter(context);
        if (recording) {
            // An explicit stage drops the checks of a stage that a caption opened, so another caption ends the clicks first.
            ClientGameTestRecorder.showStep(context, "after-clicks", "The next scene", "");
            ClientGameTestStages.hold(() -> checkCounter(context));
        }
    }

    /** A series longer than a second, so that clicks leave the counter while others arrive. */
    private static void checkClickCounter(ClientGameTestContext context) {
        FilmMeasurements.click(context, "clicks", "A steady click series", InputConstants.MOUSE_BUTTON_LEFT, CLICK_RATE, CLICK_COUNT);
    }

    /** A menu darkens the world and the HUD behind it, and the caption explains that menu. */
    private static void checkCaptionInAMenu(ClientGameTestContext context) {
        int open = headerRows(context, "caption-in-the-world")[1];
        ClientGameTestStages.allowHiddenChange(context, "screen " + InventoryScreen.class.getName(),
                "The spectator has no inventory key; this probe compares the same caption with and without a dim background");
        context.runOnClient(client -> client.gui.setScreen(new InventoryScreen(client.player)));
        context.waitTicks(CURSOR_TICKS);
        int inMenu = headerRows(context, "caption-in-a-menu")[1];
        context.runOnClient(client -> client.gui.setScreen(null));
        System.out.println("VIEW caption header pixels in the world=" + open + " in a menu=" + inMenu);
        check(open > 0 && open == inMenu, "a menu leaves the caption as bright as it was");
    }

    private static void checkCaptionBelowEffectIcons(ClientGameTestContext context, TestDedicatedServerContext server) {
        probeCommand(context, server, "effect clear @a");
        context.waitTicks(CURSOR_TICKS);
        int without = headerRows(context, "caption-without-effects")[0];
        probeCommand(context, server, "effect give @a minecraft:speed 60");
        context.waitTicks(CURSOR_TICKS);
        int with = headerRows(context, "caption-with-effects")[0];
        probeCommand(context, server, "effect clear @a");
        context.waitTicks(CURSOR_TICKS);
        int after = headerRows(context, "caption-after-effects")[0];
        int scale = context.computeOnClient(client -> client.getWindow().getGuiScale());
        System.out.println("VIEW caption top without=" + without + " with=" + with + " after=" + after + " scale=" + scale);
        check(with - without == EFFECT_ICONS_BOTTOM * scale, "the caption starts below the effect icon");
        check(after == without, "the caption goes back once the icon is gone");
    }

    /** The white background tells the keyboard's two greys from the world. The same pixels must keep them on the others. */
    private static void checkKeyboardOnAnyBackground(ClientGameTestContext context, TestDedicatedServerContext server) {
        context.waitTicks(SUBTITLE_TICKS);
        probeCommand(context, server, "effect give @a minecraft:night_vision 60 0 true");
        BufferedImage white = keyboardOn(context, server, "white_concrete");
        BufferedImage black = keyboardOn(context, server, "black_concrete");
        BufferedImage grass = keyboardOn(context, server, "grass_block");
        int body = 0;
        int keys = 0;
        for (int y = white.getHeight() / 2; y < white.getHeight(); y++) {
            for (int x = white.getWidth() / 2; x < white.getWidth(); x++) {
                int colour = white.getRGB(x, y) & 0xFFFFFF;
                if (colour != KEYBOARD_BODY && colour != KEYBOARD_KEY) {
                    continue;
                }
                body += colour == KEYBOARD_BODY ? 1 : 0;
                keys += colour == KEYBOARD_KEY ? 1 : 0;
                check((black.getRGB(x, y) & 0xFFFFFF) == colour && (grass.getRGB(x, y) & 0xFFFFFF) == colour,
                        "the keyboard's pixel " + x + ", " + y + " depends on the background");
            }
        }
        System.out.println("VIEW keyboard pixels body=" + body + " keys=" + keys);
        check(body > 0 && keys > KEYBOARD_PIXELS / 2, "the keyboard shows its body and its keys");
        probeCommand(context, server, "effect clear @a");
        buildRoom(context, server, "air");
        context.waitTicks(SETTLE_TICKS);
    }

    private static void checkSubtitlesAboveTheKeys(ClientGameTestContext context, TestDedicatedServerContext server) {
        probeCommand(context, server, "effect give @a minecraft:night_vision 60 0 true");
        BufferedImage silent = keyboardOn(context, server, "white_concrete");
        for (String sound : new String[] {"block.anvil.land", "block.bell.use", "entity.experience_orb.pickup"}) {
            probeCommand(context, server, "execute as @a at @s run playsound minecraft:" + sound + " master @s");
        }
        context.waitTicks(CURSOR_TICKS);
        BufferedImage named = picture(context, "subtitles");
        int keysTop = silent.getHeight();
        int lowest = 0;
        int darkened = 0;
        for (int y = silent.getHeight() / 2; y < silent.getHeight(); y++) {
            for (int x = silent.getWidth() * 3 / 4; x < silent.getWidth(); x++) {
                int before = silent.getRGB(x, y) & 0xFFFFFF;
                if (before == KEYBOARD_BODY || before == KEYBOARD_KEY) {
                    keysTop = Math.min(keysTop, y);
                }
                if ((named.getRGB(x, y) & 0xFF) + SUBTITLE_SHADE < (before & 0xFF)) {
                    lowest = y;
                    darkened++;
                }
            }
        }
        System.out.println("VIEW subtitles darkened=" + darkened + " lowest=" + lowest + " keys from=" + keysTop);
        check(darkened > SUBTITLE_PIXELS, "a film shows the names of its sounds");
        check(lowest < keysTop, "the subtitles end above the mouse and the keyboard");
        probeCommand(context, server, "effect clear @a");
        buildRoom(context, server, "air");
        context.waitTicks(SETTLE_TICKS);
    }

    /** Measures the space between the letters and the edges of the panels in the pixels of two pictures. */
    private static void checkSpaceInPanels(ClientGameTestContext context, TestDedicatedServerContext server) {
        probeCommand(context, server, "effect give @a minecraft:night_vision 60 0 true");
        BufferedImage white = keyboardOn(context, server, "white_concrete");
        BufferedImage black = keyboardOn(context, server, "black_concrete");
        int third = white.getWidth() / 3;
        int scale = context.computeOnClient(client -> client.getWindow().getGuiScale());
        int[] caption = spaceAround(white, black, 2 * third, white.getWidth(), scale);
        int[] overlay = spaceAround(white, black, 0, third, scale);
        System.out.println("VIEW space left, top, right and bottom in the caption=" + Arrays.toString(caption)
                + " in the overlay=" + Arrays.toString(overlay));
        for (int[] panel : new int[][] {caption, overlay}) {
            for (int space : panel) {
                check(space == PANEL_SPACE, "a panel has the same space on every side of its letters");
            }
        }
        probeCommand(context, server, "effect clear @a");
        buildRoom(context, server, "air");
        context.waitTicks(SETTLE_TICKS);
    }

    /** GUI pixels from the letters to the panel's left, top, right and bottom edge, in the upper third between two columns. */
    private static int[] spaceAround(BufferedImage white, BufferedImage black, int from, int to, int scale) {
        int left = to;
        int top = white.getHeight();
        int right = 0;
        int bottom = 0;
        for (int y = 0; y < white.getHeight() / 3; y++) {
            for (int x = from; x < to; x++) {
                if (brightness(white, x, y) >= LETTER_BRIGHTNESS
                        && Math.abs(brightness(white, x, y) - brightness(black, x, y)) <= LETTER_CHANGE) {
                    left = Math.min(left, x);
                    top = Math.min(top, y);
                    right = Math.max(right, x);
                    bottom = Math.max(bottom, y);
                }
            }
        }
        int middleX = (left + right) / 2;
        int middleY = (top + bottom) / 2;
        return new int[] {
                spaceTo(white, left, middleY, -1, 0) / scale, spaceTo(white, middleX, top, 0, -1) / scale,
                spaceTo(white, right, middleY, 1, 0) / scale, spaceTo(white, middleX, bottom, 0, 1) / scale};
    }

    /** The pixels of backdrop that follow this one in a direction. */
    private static int spaceTo(BufferedImage white, int x, int y, int stepX, int stepY) {
        int space = 1;
        while (brightness(white, x + (space + 1) * stepX, y + (space + 1) * stepY)
                < EDGE_STEP * brightness(white, x + space * stepX, y + space * stepY)) {
            space++;
        }
        return space;
    }

    private static int brightness(BufferedImage picture, int x, int y) {
        return picture.getRGB(x, y) >> 8 & 0xFF;
    }

    private static void probeCommand(ClientGameTestContext context, TestDedicatedServerContext server, String command) {
        ClientGameTestStages.allowHiddenChange(context, "console /" + command,
                "This pixel probe must change the background, effect icons or subtitles under the same overlay");
        server.runCommand(command);
    }

    private static void buildRoom(ClientGameTestContext context, TestDedicatedServerContext server, String block) {
        probeCommand(context, server, "execute in minecraft:the_nether run fill -8 71 -8 8 81 8 minecraft:" + block + " hollow");
    }

    private static BufferedImage keyboardOn(ClientGameTestContext context, TestDedicatedServerContext server, String block) {
        buildRoom(context, server, block);
        context.waitTicks(SETTLE_TICKS);
        return picture(context, "keyboard-on-" + block);
    }

    private static BufferedImage picture(ClientGameTestContext context, String name) {
        try {
            return ImageIO.read(context.takeScreenshot(name).toFile());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** The cyan of the caption's header: its first row, its number of pixels, and its first and last column. */
    private static int[] headerRows(ClientGameTestContext context, String name) {
        BufferedImage picture = picture(context, name);
        int first = -1;
        int count = 0;
        int left = picture.getWidth();
        int right = -1;
        for (int y = 0; y < picture.getHeight(); y++) {
            for (int x = picture.getWidth() / 2; x < picture.getWidth(); x++) {
                if ((picture.getRGB(x, y) & 0xFFFFFF) == CAPTION_HEADER) {
                    first = first < 0 ? y : first;
                    count++;
                    left = Math.min(left, x);
                    right = Math.max(right, x);
                }
            }
        }
        return new int[] {first, count, left, right};
    }

    private static void checkHiddenChange(ClientGameTestContext context, TestDedicatedServerContext server) {
        ClientGameTestRecorder.showStep(context, "hidden-change", "A hidden change", "");
        context.getInput().pressKey(InputConstants.KEY_F9);
        server.runCommand("gamerule keep_inventory true");
        context.waitTicks(CURSOR_TICKS);
        String failure = "";
        try {
            ClientGameTestRecorder.showStep(context, "after-hidden-change", "The next scene", "");
        } catch (AssertionError expected) {
            failure = expected.getMessage();
        }
        System.out.println("VIEW hidden change: " + failure);
        check(failure.contains("R20") && failure.contains("keep_inventory") && failure.contains("by the script itself"),
                "a gamerule that the script sets fails R20 right after a key");
    }

    private static void checkSubtitlesThatReachAPanel(ClientGameTestContext context) {
        ClientGameTestRecorder.showTable("Table", List.of("Column"), List.of(List.of("Cell")), "", true);
        int inTable = ClientGameTestRecorder.performanceOverlayBottom(context) + ROW_IN_TABLE;
        for (String panel : new String[] {"caption", "table", "mouse", "keyboard"}) {
            ClientGameTestRecorder.showStep(context, "subtitles-over-" + panel, "Subtitles over the " + panel, "");
            context.runOnClient(client -> {
                int guiWidth = client.getWindow().getGuiScaledWidth();
                // The table is at the left edge, so only a row as wide as the picture reaches it.
                float x = panel.equals("table") ? guiWidth / 2.0F : guiWidth - SUBTITLE_HALF_WIDTH;
                int guiHeight = client.getWindow().getGuiScaledHeight();
                float lowest = guiHeight - SUBTITLES_FROM_BOTTOM;
                float lift = lowest - FilmSubtitles.placeRow(x, lowest);
                float y = switch (panel) {
                    case "caption" -> CAPTION_FROM_TOP;
                    case "table" -> inTable;
                    case "mouse" -> guiHeight - MOUSE_FROM_BOTTOM;
                    default -> guiHeight - KEYBOARD_FROM_BOTTOM;
                };
                FilmSubtitles.placeRow(x, lift + y);
            });
            context.waitTicks(CURSOR_TICKS);
            String failure = "";
            try {
                ClientGameTestRecorder.showStep(context, "after-subtitles-over-" + panel, "The next scene", "");
            } catch (AssertionError expected) {
                failure = expected.getMessage();
            }
            System.out.println("VIEW subtitles over the " + panel + ": " + failure);
            check(failure.contains("R7") && failure.contains("subtitles") && failure.contains(panel),
                    "R7 names subtitles that reach the " + panel);
            context.waitTicks(CURSOR_TICKS);
        }
        ClientGameTestRecorder.clearTable();
    }

    private static void checkCursorWithoutKeyCaps(ClientGameTestContext context, boolean recording) {
        InputOverlay.setEnabled(false);
        try {
            context.runOnClient(client -> client.gui.setScreen(new InventoryScreen(client.player)));
            check(recording == drawsCursor(context), "a menu shows the resting cursor exactly in a recording");
            if (recording) {
                check(CursorCount.startedInTheMiddle(),
                        "the cursor of a menu that opens from the game starts in the middle of the window");
            }
            context.getInput().setCursorPos(CURSOR_PIXEL, CURSOR_PIXEL);
            check(recording == drawsCursor(context), "a menu shows the cursor with the key caps off exactly in a recording");
            context.runOnClient(client -> client.gui.setScreen(new InventoryScreen(client.player)));
            check(recording == drawsCursor(context), "a menu that opens from a menu shows the resting cursor");
            check(!recording || context.computeOnClient(
                    client -> CursorCount.cursorAt(client, CURSOR_PIXEL, CURSOR_PIXEL)),
                    "a menu that opens from a menu leaves the cursor where it is");
            context.runOnClient(client -> client.gui.setScreen(null));
            context.waitTick();
            context.runOnClient(client -> client.gui.setScreen(new ChatScreen("", false)));
            check(!drawsCursor(context), "the chat shows no cursor before it moves");
            if (recording) {
                CursorCount.DRAWN.set(0);
                ClientGameTestMouse.glideTo(context, new Vec2(CURSOR_PIXEL, CURSOR_PIXEL));
                check(CursorCount.startedInTheMiddle(), "a glide in the chat shows the cursor at rest before it moves");
                // As the game does after a clicked command (ClientPacketListener.java:2686-2691).
                context.runOnClient(client -> client.gui.setScreen(client.gui.screen()));
                check(!drawsCursor(context), "the chat hides the cursor again after a clicked command");
            }
        } finally {
            InputOverlay.setEnabled(true);
            context.runOnClient(client -> client.gui.setScreen(null));
        }
    }

    /** Two tabs, one of them wider than the window, so the scene has to click a tab and to drag the tree. */
    private static void checkAdvancementScene(ClientGameTestContext context, TestDedicatedServerContext server) {
        server.runCommand("advancement grant @a from recording_view:first/root");
        server.runCommand("advancement grant @a from recording_view:second/root");
        context.waitTicks(CURSOR_TICKS);
        ClientGameTestAdvancements.show(context, "recording_view");
        context.waitTicks(CURSOR_TICKS);
        check(context.computeOnClient(client -> client.gui.screen() == null), "the advancements screen closes after its last entry");
        String nothing = "";
        try {
            ClientGameTestAdvancements.show(context, "no_such_mod");
        } catch (AssertionError expected) {
            nothing = expected.getMessage();
        }
        System.out.println("VIEW advancements of no mod: " + nothing);
        check(nothing.contains("none of no_such_mod"), "a mod without advancements fails the scene");
        context.runOnClient(client -> client.gui.setScreen(null));
    }

    private static void checkChatAboveArmour(ClientGameTestContext context, TestDedicatedServerContext server) {
        server.runCommand("gamemode survival @a");
        // A fall would bring new chunks into view.
        server.runOnServer(running -> running.getPlayerList().getPlayers().forEach(player -> {
            player.getAbilities().mayfly = true;
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
        }));
        double without = lineToClick(context, server);
        server.runCommand("item replace entity @a armor.chest with diamond_chestplate");
        double with = lineToClick(context, server);
        server.runCommand("item replace entity @a armor.chest with air");
        server.runCommand("gamemode spectator @a");
        context.waitTicks(CURSOR_TICKS);
        int scale = context.computeOnClient(client -> client.getWindow().getGuiScale());
        System.out.println("VIEW chat line without armor=" + without + " and with=" + with + " scale=" + scale);
        check(without - with == ICON_ROW * scale, "the chat stands above the armor icons");
    }

    /** Where the only line of the chat stands on the screen, in pixels from the top. */
    private static double lineToClick(ClientGameTestContext context, TestDedicatedServerContext server) {
        context.waitTicks(CURSOR_TICKS);
        ClientGameTestCommands.clearChat(context);
        server.runCommand("tellraw @a {text:\"A line to click\",click_event:{action:\"run_command\",command:\"/help\"}}");
        context.waitTicks(CURSOR_TICKS);
        return ClientGameTestCommands.chatCommandScreenPoint(context, "help")[1];
    }

    private static void checkTypedText(ClientGameTestContext context) {
        ClientGameTestRecorder.showStep(context, "typed-text", "Typed text", "One character after another");
        ClientGameTestCommands.typeCommand(context, "gamerule keep_inventory");
        ClientGameTestRecorder.showStep(context, "instant-text", "Instant text", "The whole command at once");
        context.getInput().pressKey(options -> options.keyCommand);
        context.waitForScreen(ChatScreen.class);
        // film-setting: this scene has to fail
        context.getInput().typeChars("gamerule keep_inventory");
        context.waitTicks(TYPED_TICKS);
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        String failure = "";
        try {
            ClientGameTestRecorder.showStep(context, "after-instant-text", "The next scene", "");
        } catch (AssertionError expected) {
            failure = expected.getMessage();
        }
        System.out.println("VIEW instant text: " + failure);
        check(failure.contains("R26 FAIL"), "R26 names text that appears at once");
    }

    private static void checkKeyboardMakesRoom(ClientGameTestContext context) {
        AtomicInteger clicks = new AtomicInteger();
        ClientGameTestRecorder.showStep(context, "keyboard-aside", "A button in the corner", "The keyboard makes room for it");
        ClientGameTestStages.allowHiddenChange(context, "screen " + CornerButtonScreen.class.getName(),
                "Only the fixture has this corner button");
        context.runOnClient(client -> client.gui.setScreen(new CornerButtonScreen(clicks)));
        Vec2 button = context.computeOnClient(client -> new Vec2(client.getWindow().getGuiScaledWidth() - CORNER_BUTTON_SIZE,
                client.getWindow().getGuiScaledHeight() - CORNER_BUTTON_SIZE));
        check(hasKeyboardInCorner(context), "the keyboard starts in its corner");
        ClientGameTestMouse.click(context, button, InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(CURSOR_TICKS);
        check(!hasKeyboardInCorner(context), "the keyboard is aside while the menu is open");
        context.runOnClient(client -> client.gui.setScreen(null));
        context.waitTicks(CURSOR_TICKS);
        check(hasKeyboardInCorner(context), "the keyboard is back in its corner when the menu closes");
        ClientGameTestRecorder.showStep(context, "click-under-the-keyboard", "The same button", "The keyboard hides it");
        ClientGameTestStages.allowHiddenChange(context, "screen " + CornerButtonScreen.class.getName(),
                "Only the fixture has this corner button");
        context.runOnClient(client -> client.gui.setScreen(new CornerButtonScreen(clicks)));
        int scale = context.computeOnClient(client -> client.getWindow().getGuiScale());
        context.getInput().setCursorPos(button.x * scale, button.y * scale);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(CURSOR_TICKS);
        context.runOnClient(client -> client.gui.setScreen(null));
        String failure = "";
        try {
            ClientGameTestRecorder.showStep(context, "after-hidden-click", "The next scene", "");
        } catch (AssertionError expected) {
            failure = expected.getMessage();
        }
        System.out.println("VIEW hidden click: " + failure + " clicks=" + clicks.get());
        check(clicks.get() == 2, "both clicks reach the button");
        check(failure.contains("R27 FAIL"), "R27 names a click under the keyboard");
    }

    private static void checkCounter(final ClientGameTestContext context) {
        ClientGameTestStages.markStage("counter", StageOptions.DEFAULT.withLiveCaption());
        final int[] counts = {9, 10, 1000};
        final int[] left = new int[counts.length];
        for (int index = 0; index < counts.length; index++) {
            final int count = counts[index];
            FilmMeasurements.showCounter(context, "counter", "A counter", "Blocks mined by the player", count, 1000, () -> count);
            context.waitTicks(CURSOR_TICKS);
            left[index] = firstColumn(picture(context, "counter-" + count), CAPTION_SUBTITLE);
        }
        System.out.println("VIEW counter label from=" + Arrays.toString(left));
        check(left[0] > 0 && left[0] == left[1] && left[1] == left[2], "a counter's label stays in its place from the first count on");
        ClientGameTestStages.endStage(context, "counter");

        checkGrowingCounter(context, "growing-counter", "Blocks placed by the player", 10);
        context.runOnClient(client -> client.gui.setScreen(new EditorScreen()));
        context.waitTicks(1);
        // Only the longer number wraps, and the caption stands on the keyboard here.
        checkGrowingCounter(context, "wrapping-counter", "Blocks placed by the player today", Integer.MAX_VALUE);
        context.runOnClient(client -> client.gui.setScreen(null));
    }

    private static void checkGrowingCounter(final ClientGameTestContext context, final String id, final String label,
                                            final int last) {
        ClientGameTestStages.markStage(id, StageOptions.DEFAULT.withLiveCaption());
        for (final int count : new int[] {9, last}) {
            FilmMeasurements.showCounter(context, id, "A counter", label, count, count, () -> count);
            context.waitTicks(CURSOR_TICKS);
        }
        String failure = "";
        try {
            ClientGameTestStages.endStage(context, id);
        } catch (AssertionError expected) {
            failure = expected.getMessage();
        }
        System.out.println("VIEW " + id + ": " + failure);
        check(failure.contains("R15 FAIL the box of the caption panel"), "R15 names a counter whose largest value grows");
    }

    private static int firstColumn(final BufferedImage picture, final int colour) {
        for (int x = picture.getWidth() / 2; x < picture.getWidth(); x++) {
            for (int y = 0; y < picture.getHeight(); y++) {
                if ((picture.getRGB(x, y) & 0xFFFFFF) == colour) {
                    return x;
                }
            }
        }
        return 0;
    }

    /** The keyboard's last corner has no key on it, only its body. */
    private static boolean hasKeyboardInCorner(ClientGameTestContext context) {
        BufferedImage picture = picture(context, "keyboard-corner");
        return (picture.getRGB(picture.getWidth() - KEYBOARD_EDGE, picture.getHeight() - KEYBOARD_EDGE) & 0xFFFFFF) == KEYBOARD_BODY;
    }

    /** The panels are in the middle from the first frame of an editor, before any glide. */
    private static void checkPanelsInAnEditor(ClientGameTestContext context) {
        ClientGameTestCommands.clearChat(context);
        ClientGameTestRecorder.showStep(context, "editor", "An editor", "The panels stand between its names and its buttons");
        int[] corner = headerRows(context, "editor-closed");
        ClientGameTestStages.allowHiddenChange(context, "screen " + EditorScreen.class.getName(),
                "The fixture editor is not in the game menus");
        context.runOnClient(client -> client.gui.setScreen(new EditorScreen()));
        context.waitTicks(1);
        check(!hasKeyboardInCorner(context), "the keyboard is in the middle when an editor opens");
        int[] middle = headerRows(context, "editor-open");
        checkTooltipInFrontOfTheCaption(context, middle);
        context.runOnClient(_ -> InputOverlay.setEnabled(false));
        context.waitTicks(1);
        check(Arrays.equals(corner, headerRows(context, "editor-without-keyboard")),
                "without the keyboard the caption stays in its corner");
        context.runOnClient(_ -> InputOverlay.setEnabled(true));
        context.waitTicks(1);
        check(!hasKeyboardInCorner(context), "the keyboard comes back in the editor's middle");
        context.runOnClient(client -> client.gui.setScreen(null));
        context.waitTicks(1);
        check(hasKeyboardInCorner(context), "the keyboard is back in its corner when the editor closes");
        System.out.println("VIEW caption header=" + Arrays.toString(corner) + " in an editor=" + Arrays.toString(middle));
        check(corner[1] > 0 && middle[1] > 0 && middle[3] < corner[2], "the caption goes to the middle too");
        String failure = "";
        try {
            ClientGameTestRecorder.showStep(context, "after-tooltip", "The next scene", "");
        } catch (AssertionError expected) {
            failure = expected.getMessage();
        }
        System.out.println("VIEW hidden tooltip: " + failure);
        check(failure.contains("R7 FAIL") && failure.contains("the tooltip panel"), "R7 names a tooltip that meets a panel in an editor");
    }

    private static void checkTooltipInFrontOfTheCaption(ClientGameTestContext context, int[] header) {
        context.runOnClient(client -> {
            int scale = client.getWindow().getGuiScale();
            ((EditorScreen) client.gui.screen()).tooltipAt = new Vec2((float) header[2] / scale, (float) header[0] / scale);
        });
        context.waitTicks(1);
        check(headerRows(context, "editor-tooltip")[1] == 0, "a tooltip is in front of the caption's header");
    }

    /** As a config editor has it: one list over the whole width, with a button at the right of each row. */
    private static final class EditorScreen extends Screen {
        private static final List<Component> TOOLTIP =
                List.of(Component.literal("A tooltip that is wider"), Component.literal("than the caption's header"));
        private @Nullable Vec2 tooltipAt;

        EditorScreen() {
            super(Component.literal("An editor"));
        }

        @Override
        protected void init() {
            this.addWidget(new EditorList(this.width, this.height));
        }

        /** The game moves a tooltip away from the cursor by {@code MOUSE_OFFSET} (DefaultTooltipPositioner.java:14 in 26.3). */
        @Override
        public void extractRenderState(GuiGraphicsExtractor graphics) {
            super.extractRenderState(graphics);
            if (this.tooltipAt != null) {
                graphics.setComponentTooltipForNextFrame(this.font, TOOLTIP, (int) this.tooltipAt.x - TooltipRenderUtil.MOUSE_OFFSET,
                        (int) this.tooltipAt.y + TooltipRenderUtil.MOUSE_OFFSET);
            }
        }
    }

    private static final class EditorList extends AbstractContainerEventHandler implements NarratableEntry {
        private final int width;
        private final int height;
        private final List<Button> buttons = new ArrayList<>();

        EditorList(int width, int height) {
            this.width = width;
            this.height = height;
            for (int y = CORNER_BUTTON_SIZE; y < height; y += CORNER_BUTTON_SIZE) {
                this.buttons.add(Button.builder(Component.literal("Yes"), _ -> {
                }).bounds(width - 3 * CORNER_BUTTON_SIZE, y, 2 * CORNER_BUTTON_SIZE, CORNER_BUTTON_SIZE).build());
            }
        }

        @Override
        public List<Button> children() {
            return this.buttons;
        }

        @Override
        public boolean isMouseOver(double x, double y) {
            return x >= 0.0 && x < this.width && y >= 0.0 && y < this.height;
        }

        @Override
        public NarrationPriority narrationPriority(NarrationTrigger trigger) {
            return NarrationPriority.NONE;
        }

        @Override
        public void updateNarration(NarrationElementOutput output) {
        }
    }

    private static final class CornerButtonScreen extends Screen {
        private final AtomicInteger clicks;

        CornerButtonScreen(AtomicInteger clicks) {
            super(Component.literal("A button in the corner"));
            this.clicks = clicks;
        }

        @Override
        protected void init() {
            this.addRenderableWidget(Button.builder(Component.literal("Click"), _ -> this.clicks.incrementAndGet())
                    .bounds(this.width - 2 * CORNER_BUTTON_SIZE, this.height - CORNER_BUTTON_SIZE - CORNER_BUTTON_SIZE / 2,
                            2 * CORNER_BUTTON_SIZE, CORNER_BUTTON_SIZE).build());
        }
    }

    /** The last movement of a glide belongs to the menu, also when a click closes the menu before the next frame. */
    private static void checkClosedMenuLeavesTheViewAlone(ClientGameTestContext context) {
        Vec2 before = context.computeOnClient(client -> client.player.getRotationVector());
        context.runOnClient(client -> client.gui.setScreen(new InventoryScreen(client.player)));
        ClientGameTestMouse.glideTo(context, new Vec2(CURSOR_PIXEL, CURSOR_PIXEL));
        context.runOnClient(client -> client.gui.setScreen(null));
        context.waitTicks(CURSOR_TICKS);
        Vec2 after = context.computeOnClient(client -> client.player.getRotationVector());
        System.out.println("VIEW view before a menu=" + before.x + ", " + before.y + " and after=" + after.x + ", " + after.y);
        check(before.equals(after), "a menu that closes does not turn the view");
    }

    private static boolean drawsCursor(ClientGameTestContext context) {
        CursorCount.DRAWN.set(0);
        context.waitTicks(CURSOR_TICKS);
        return CursorCount.DRAWN.get() > 0;
    }
}
