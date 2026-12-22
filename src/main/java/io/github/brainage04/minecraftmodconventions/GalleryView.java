package io.github.brainage04.minecraftmodconventions;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

public record GalleryView(Vec3 position, float yaw, float pitch) {
    private static final float QUARTER_TURN = 90.0F;

    /** With a yaw past 180 the fishing rod swung out of the picture: the server had sent the same yaw wrapped. */
    public GalleryView {
        yaw = Mth.wrapDegrees(yaw);
    }

    public GalleryView(double x, double y, double z, float yaw, float pitch) {
        this(new Vec3(x, y, z), yaw, pitch);
    }

    public static Vec3 forward(float yaw) {
        float radians = (float) Math.toRadians(yaw);
        return new Vec3(-Mth.sin(radians), 0.0D, Mth.cos(radians));
    }

    public static Vec3 right(float yaw) {
        float radians = (float) Math.toRadians(yaw);
        return new Vec3(-Mth.cos(radians), 0.0D, -Mth.sin(radians));
    }

    public static float yawTowards(Vec3 from, Vec3 to) {
        return Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(to.z - from.z, to.x - from.x)) - QUARTER_TURN);
    }

    public static float pitchTowards(Vec3 from, Vec3 to) {
        return (float) -Math.toDegrees(Math.atan2(to.y - from.y, Math.hypot(to.x - from.x, to.z - from.z)));
    }

    /** The point this many blocks ahead, to the right and up from the view's feet. */
    public Vec3 at(double ahead, double toTheRight, double up) {
        return position.add(forward(yaw).scale(ahead)).add(right(yaw).scale(toTheRight)).add(0.0D, up, 0.0D);
    }

    public GalleryView movedTo(Vec3 other) {
        return new GalleryView(other, yaw, pitch);
    }

    public GalleryView withPitch(float other) {
        return new GalleryView(position, yaw, other);
    }

    public void place(ServerPlayer player) {
        ClientGameTestScenes.teleport(player, player.level(), position, yaw, pitch);
        player.setYHeadRot(yaw);
        player.setYBodyRot(yaw);
        player.setDeltaMovement(Vec3.ZERO);
    }
}
