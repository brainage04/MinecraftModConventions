package io.github.brainage04.fixture;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.brainage04.minecraftmodconventions.ClientGameTestCommands;
import io.github.brainage04.minecraftmodconventions.ClientGameTestMouse;
import io.github.brainage04.minecraftmodconventions.ClientGameTestPlayerActions;
import io.github.brainage04.minecraftmodconventions.ClientGameTestRecorder;
import io.github.brainage04.minecraftmodconventions.ClientGameTestStages;
import io.github.brainage04.minecraftmodconventions.ClientGameTestTyping;
import io.github.brainage04.minecraftmodconventions.ClientGameTestWaits;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.options.controls.ControlsScreen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec2;

/** VISIBLE_ACTIONS=true ./gradlew runClientGameTest -Pfilm=true */
public final class VisibleActionsTest implements FabricClientGameTest {
    static final String ENVIRONMENT = "VISIBLE_ACTIONS";

    @Override
    public void runTest(ClientGameTestContext context) {
        if (System.getenv(ENVIRONMENT) == null) {
            return;
        }
        ClientGameTestRecorder.startRecording(context);
        try (var world = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
            world.getConnection().waitForChunksDownload();
            context.waitFor(client -> client.player.onGround() && client.gui.screen() == null);
            BlockPos chest = context.computeOnClient(client -> client.player.blockPosition().south(2));
            world.getServer().runCommand("setblock %d %d %d minecraft:chest".formatted(chest.getX(), chest.getY(), chest.getZ()));
            context.waitFor(client -> client.level.getBlockState(chest).is(Blocks.CHEST));
            ClientGameTestPlayerActions.lookAtBlock(context, chest);
            ClientGameTestWaits.waitForWholeView(context, 5, 600);
            ClientGameTestCommands.clearChat(context);
            ClientGameTestStages.markStage("chest");
            try {
                ClientGameTestPlayerActions.requireLookingAtBlock(context, chest.east());
                throw new AssertionError("The crosshair accepted the chest's neighbor");
            } catch (AssertionError failure) {
                if (!failure.getMessage().contains("not on the test's target " + chest.east())) {
                    throw failure;
                }
                System.out.println("EXPECTED " + failure.getMessage());
            }
            context.takeScreenshot("aim");
            ClientGameTestPlayerActions.useOnBlock(context, chest);
            context.waitForScreen(ContainerScreen.class);
            context.takeScreenshot("open");
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            ClientGameTestStages.endStage(context, "chest");

            ClientGameTestStages.markStage("chat");
            ClientGameTestCommands.typeCommand(context, "list");
            String name = context.computeOnClient(client -> client.player.getScoreboardName());
            ClientGameTestCommands.awaitChat(context, name);
            context.getInput().pressKey(options -> options.keyCommand);
            context.waitForScreen(ChatScreen.class);
            ClientGameTestTyping.type(context, "seed");
            context.takeScreenshot("typed");
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            ClientGameTestCommands.awaitChat(context, "Seed:");
            ClientGameTestStages.endStage(context, "chat");

            ClientGameTestStages.markStage("menus");
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitForScreen(PauseScreen.class);
            context.takeScreenshot("pause");
            click(context, "menu.options");
            context.waitForScreen(OptionsScreen.class);
            context.takeScreenshot("options");
            click(context, "options.controls");
            context.waitForScreen(ControlsScreen.class);
            context.takeScreenshot("controls");
            click(context, "controls.keybinds");
            context.waitForScreen(KeyBindsScreen.class);
            context.takeScreenshot("bindings");
            for (int menu = 0; menu < 4; menu++) {
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitTick();
            }
            context.waitFor(client -> client.gui.screen() == null);
            ClientGameTestStages.endStage(context, "menus");

            // No unrelated key, recent input or suppressed command reply may excuse either shortcut.
            expectHidden(context, "shortcut", "KeyBindsScreen", () -> context.runOnClient(client ->
                    client.gui.setScreen(new KeyBindsScreen(null, client.options))));
            context.setScreen(() -> null);
            expectHidden(context, "chat-shortcut", "ChatScreen", () -> context.setScreen(() -> new ChatScreen("", false)));
            context.setScreen(() -> null);
            expectHidden(context, "invisible", "/list", () -> ClientGameTestCommands.runCommand(context, "list"));
            expectHidden(context, "console", "console ran /list", () -> world.getServer().runCommand("list"));
        }
        ClientGameTestRecorder.stopRecording(context);
    }

    private static void click(ClientGameTestContext context, String key) {
        context.waitTick();
        Vec2 point = context.computeOnClient(client -> find(client.gui.screen(), Component.translatable(key).getString()));
        if (point == null) {
            throw new AssertionError("Missing button: " + key);
        }
        ClientGameTestMouse.click(context, point, InputConstants.MOUSE_BUTTON_LEFT);
    }

    private static Vec2 find(ContainerEventHandler parent, String name) {
        for (GuiEventListener child : parent.children()) {
            if (child instanceof Button button && button.getMessage().getString().equals(name)) {
                return new Vec2(button.getX() + button.getWidth() / 2f, button.getY() + button.getHeight() / 2f);
            }
            if (child instanceof ContainerEventHandler nested) {
                Vec2 point = find(nested, name);
                if (point != null) {
                    return point;
                }
            }
        }
        return null;
    }

    private static void expectHidden(ClientGameTestContext context, String id, String what, Runnable shortcut) {
        ClientGameTestStages.markStage(id);
        context.getInput().pressKey(InputConstants.KEY_F9);
        shortcut.run();
        try {
            ClientGameTestStages.endStage(context, id);
        } catch (AssertionError failure) {
            if (failure.getMessage().startsWith("R20 FAIL") && failure.getMessage().contains(what)) {
                System.out.println("EXPECTED " + failure.getMessage());
                return;
            }
            throw failure;
        }
        throw new AssertionError("Allowed hidden action: " + what);
    }
}
