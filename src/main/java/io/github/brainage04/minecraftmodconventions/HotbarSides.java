package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.HumanoidArm;

/** The attack indicator and the offhand slot beside the hotbar, placed as in {@code Hud.extractItemHotbar} of 26.3. */
public final class HotbarSides {
    private static final int HALF_HOTBAR = 91;
    private static final int OFFHAND_WIDTH = 29;
    private static final int OFFHAND_HEIGHT = 24;
    private static final int OFFHAND_ABOVE_BOTTOM = 23;
    private static final int INDICATOR_SIZE = 18;
    private static final int INDICATOR_ABOVE_BOTTOM = 20;
    /** From the hotbar's left edge to the indicator's, as for a left-handed player. */
    private static final int INDICATOR_LEFT = 22;

    private HotbarSides() {
    }

    /** Where the indicator is drawn. The keyboard covers its place at the right, so it takes the one at the left. */
    public static int indicatorX(int vanillaX) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        return player == null || !InputOverlay.isShownOnRight() ? vanillaX
                : indicatorX(vanillaX, client.getWindow().getGuiScaledWidth(),
                        player.getMainArm() == HumanoidArm.RIGHT, !player.getOffhandItem().isEmpty());
    }

    static int indicatorX(int vanillaX, int guiWidth, boolean rightHanded, boolean offhandShown) {
        if (!rightHanded) {
            return vanillaX;
        }
        return guiWidth / 2 - HALF_HOTBAR - INDICATOR_LEFT - (offhandShown ? OFFHAND_WIDTH : 0);
    }

    static int vanillaIndicatorX(int guiWidth, boolean rightHanded) {
        return rightHanded ? guiWidth / 2 + HALF_HOTBAR + 6 : guiWidth / 2 - HALF_HOTBAR - INDICATOR_LEFT;
    }

    static int[] indicatorRect(int x, int guiHeight) {
        return new int[] {x, guiHeight - INDICATOR_ABOVE_BOTTOM, INDICATOR_SIZE, INDICATOR_SIZE};
    }

    static int[] offhandRect(int guiWidth, int guiHeight, boolean rightHanded) {
        int x = rightHanded ? guiWidth / 2 - HALF_HOTBAR - OFFHAND_WIDTH : guiWidth / 2 + HALF_HOTBAR;
        return new int[] {x, guiHeight - OFFHAND_ABOVE_BOTTOM, OFFHAND_WIDTH, OFFHAND_HEIGHT};
    }

    /** The rectangles of the indicator and of the offhand slot, or nulls while they are not in the picture. */
    static int[][] rects(Minecraft client) {
        LocalPlayer player = client.player;
        int[][] rects = new int[2][];
        if (player == null || player.isSpectator() || client.gui.hud.isHidden()) {
            return rects;
        }
        int guiWidth = client.getWindow().getGuiScaledWidth();
        int guiHeight = client.getWindow().getGuiScaledHeight();
        boolean rightHanded = player.getMainArm() == HumanoidArm.RIGHT;
        if (client.options.attackIndicator().get() == AttackIndicatorStatus.HOTBAR
                && player.getAttackStrengthScale(0.0F) < 1.0F) {
            rects[0] = indicatorRect(indicatorX(vanillaIndicatorX(guiWidth, rightHanded)), guiHeight);
        }
        if (!player.getOffhandItem().isEmpty()) {
            rects[1] = offhandRect(guiWidth, guiHeight, rightHanded);
        }
        return rects;
    }
}
