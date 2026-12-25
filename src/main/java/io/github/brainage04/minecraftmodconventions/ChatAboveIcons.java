package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/** The game draws armour icons and a second row of hearts over the end of the lowest chat line. A film moves the chat up. */
public final class ChatAboveIcons {
    // Hud.extractPlayerHealth and Hud.extractArmor, Hud.java:791-793 and :820 in 26.3.
    private static final int ROW_HEIGHT = 10;
    private static final int LEAST_ROW_HEIGHT = 3;
    private static final float HEALTH_PER_ROW = 20.0F;

    private ChatAboveIcons() {
    }

    /** The GUI pixels by which the chat of a film stands higher than the game's own. */
    public static int lift(Minecraft client) {
        LocalPlayer player = client.player;
        if (!GameTestRecorderEnvironment.isFilm() || player == null || client.gameMode == null
                || !client.gameMode.canHurtPlayer()) {
            return 0;
        }
        return lift(player.getMaxHealth(), Mth.ceil(player.getAbsorptionAmount()), player.getArmorValue());
    }

    static int lift(float maxHealth, int absorption, int armour) {
        int rows = Math.max(1, Mth.ceil((maxHealth + absorption) / HEALTH_PER_ROW));
        int rowHeight = Math.max(ROW_HEIGHT - (rows - 2), LEAST_ROW_HEIGHT);
        return (rows - 1) * rowHeight + (armour > 0 ? ROW_HEIGHT : 0);
    }
}
