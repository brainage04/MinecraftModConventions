package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.SharedConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

public final class ClientGameTestPlayerActions {
    public static final double VANILLA_BLOCK_REACH = Player.DEFAULT_BLOCK_INTERACTION_RANGE;
    public static final double VANILLA_ENTITY_REACH = Player.DEFAULT_ENTITY_INTERACTION_RANGE;
    public static final double WALK_REACH = 2.0D;
    public static final int WALK_TIMEOUT_TICKS = 400;
    public static final int MINE_TIMEOUT_TICKS = 300;
    public static final int AIM_SETTLE_TICKS = 2;

    public static final int VISIBLE_PRESS_TICKS = Math.toIntExact(
            Math.ceilDiv(TimeUnit.NANOSECONDS.toMillis(InputOverlay.TRANSITION_NANOS), SharedConstants.MILLIS_PER_TICK));

    private static final int CAPTURE_FPS = 30;

    public static final int RELEASED_GAP_TICKS = Math.toIntExact(Math.ceilDiv(
            Math.ceilDiv(TimeUnit.SECONDS.toMillis(1), CAPTURE_FPS)
                    + TimeUnit.NANOSECONDS.toMillis(InputOverlay.TRANSITION_NANOS),
            SharedConstants.MILLIS_PER_TICK));

    static boolean strictHolds = ClientGameTestRecordingSession.isEnabled();

    private ClientGameTestPlayerActions() {
    }

    /** Looks at a point: at once while a scene is being set up, with an ease in and out while a stage is filmed. */
    public static void lookAt(ClientGameTestContext context, Vec3 point) {
        Objects.requireNonNull(point, "point");
        look(context, player -> viewOf(player, point));
    }

    public static void lookAtBlock(ClientGameTestContext context, BlockPos pos) {
        lookAt(context, Vec3.atCenterOf(pos));
    }

    public static void lookStraightUp(ClientGameTestContext context) {
        look(context, _ -> new View(0.0F, -90.0F));
    }

    public static void lookLevel(ClientGameTestContext context, Vec3 point) {
        Objects.requireNonNull(point, "point");
        look(context, player -> new View(viewOf(player, point).yaw(), 0.0F));
    }

    private static void look(ClientGameTestContext context, Function<LocalPlayer, View> aim) {
        int ticks = context.computeOnClient(client -> {
            LocalPlayer player = client.player;
            View view = aim.apply(player);
            if (RuntimeChecks.isStageOpen()) {
                int length = CameraTurn.length(player, view.yaw(), view.pitch());
                CameraTurn.start(client, view.yaw(), view.pitch(), length);
                return length;
            }
            player.setYRot(view.yaw());
            player.setXRot(view.pitch());
            syncLook(player);
            return 0;
        });
        context.waitTicks(ticks + AIM_SETTLE_TICKS);
    }

    private record View(float yaw, float pitch) {
    }

    private static View viewOf(LocalPlayer player, Vec3 point) {
        Vec3 eye = player.getEyePosition();
        double dx = point.x - eye.x;
        double dy = point.y - eye.y;
        double dz = point.z - eye.z;
        return new View((float) PlayerActionGeometry.yawTo(dx, dz), (float) PlayerActionGeometry.pitchTo(dy, dx, dz));
    }

    public static void turnTowards(ClientGameTestContext context, Vec3 point, int ticks) {
        Objects.requireNonNull(point, "point");
        context.runOnClient(client -> {
            View view = viewOf(client.player, point);
            CameraTurn.start(client, view.yaw(), view.pitch(), ticks);
        });
        context.waitTicks(ticks + AIM_SETTLE_TICKS);
    }

    public static void turnPitch(ClientGameTestContext context, float pitch, int ticks) {
        startPitchTurn(context, pitch, ticks);
        context.waitTicks(ticks + AIM_SETTLE_TICKS);
    }

    public static void startPitchTurn(ClientGameTestContext context, float pitch, int ticks) {
        context.runOnClient(client -> CameraTurn.start(client, client.player.getYRot(), pitch, ticks));
    }

    public static void walkTo(ClientGameTestContext context, Vec3 point, double stopWithin) {
        Objects.requireNonNull(point, "point");
        if (context.computeOnClient(client -> PlayerActionGeometry.withinReach(horizontalDistance(client.player.position(), point), stopWithin))) {
            return;
        }
        lookLevel(context, point);
        context.getInput().holdKey(options -> options.keyUp);
        try {
            context.waitFor(
                    client -> PlayerActionGeometry.withinReach(horizontalDistance(client.player.position(), point), stopWithin),
                    WALK_TIMEOUT_TICKS);
        } finally {
            context.getInput().releaseKey(options -> options.keyUp);
        }
        context.waitTicks(AIM_SETTLE_TICKS);
    }

    public static void walkWithinReach(ClientGameTestContext context, Vec3 point) {
        walkTo(context, point, WALK_REACH);
    }

    public static void walkAwayFrom(ClientGameTestContext context, Vec3 point, double distance) {
        Objects.requireNonNull(point, "point");
        lookLevel(context, point);
        context.getInput().holdKey(options -> options.keyDown);
        try {
            context.waitFor(
                    client -> !PlayerActionGeometry.withinReach(horizontalDistance(client.player.position(), point), distance),
                    WALK_TIMEOUT_TICKS);
        } finally {
            context.getInput().releaseKey(options -> options.keyDown);
        }
        context.waitTicks(AIM_SETTLE_TICKS);
    }

    public static void mine(ClientGameTestContext context, BlockPos pos) {
        Objects.requireNonNull(pos, "pos");
        requireLookingAtBlock(context, pos);
        context.getInput().holdKey(options -> options.keyAttack);
        try {
            context.waitFor(client -> client.level.getBlockState(pos).isAir(), MINE_TIMEOUT_TICKS);
        } finally {
            context.getInput().releaseKey(options -> options.keyAttack);
        }
    }

    public static void useOnBlock(ClientGameTestContext context, BlockPos pos) {
        Objects.requireNonNull(pos, "pos");
        requireLookingAtBlock(context, pos);
        context.getInput().pressKey(options -> options.keyUse);
    }

    public static void attackEntity(ClientGameTestContext context, int entityId) {
        requireLookingAtEntity(context, entityId);
        context.getInput().pressKey(options -> options.keyAttack);
    }

    public static void click(ClientGameTestContext context, Function<Options, KeyMapping> key) {
        Objects.requireNonNull(key, "key");
        context.getInput().holdKey(key);
        try {
            context.waitTicks(VISIBLE_PRESS_TICKS);
        } finally {
            context.getInput().releaseKey(key);
        }
        context.waitTicks(RELEASED_GAP_TICKS);
    }

    public static void clickMouse(ClientGameTestContext context, int button) {
        context.getInput().holdMouse(button);
        try {
            context.waitTicks(VISIBLE_PRESS_TICKS);
        } finally {
            context.getInput().releaseMouse(button);
        }
        context.waitTicks(RELEASED_GAP_TICKS);
    }

    public static void checkHold(InputConstants.Key key, boolean down) {
        if (strictHolds) {
            requireReleased(key, down);
        }
    }

    public static void requireReleased(InputConstants.Key key, boolean down) {
        Objects.requireNonNull(key, "key");
        if (down) {
            throw new AssertionError("The test pressed " + key.getName()
                    + " while it was already down: a key or button must be released before it is pressed again");
        }
    }

    public static void requireLookingAtBlock(ClientGameTestContext context, BlockPos pos) {
        Objects.requireNonNull(pos, "pos");
        String violation = context.computeOnClient(client -> blockCrosshairViolation(client, pos));
        if (violation != null) {
            throw new AssertionError(violation);
        }
    }

    public static void requireLookingAtEntity(ClientGameTestContext context, int entityId) {
        String violation = context.computeOnClient(client -> entityCrosshairViolation(client, entityId));
        if (violation != null) {
            throw new AssertionError(violation);
        }
    }

    public static void requireVanillaInteractionRanges(ClientGameTestContext context) {
        String violation = context.computeOnClient(ClientGameTestPlayerActions::interactionRangeViolation);
        if (violation != null) {
            throw new AssertionError(violation);
        }
    }

    public static double blockDistance(LocalPlayer player, BlockPos pos) {
        Vec3 eye = player.getEyePosition();
        AABB box = new AABB(pos);
        return Math.sqrt(box.distanceToSqr(eye));
    }

    private static String blockCrosshairViolation(Minecraft client, BlockPos pos) {
        LocalPlayer player = client.player;
        if (player == null) {
            return "No client player to act with";
        }
        String rangeViolation = interactionRangeViolation(client);
        if (rangeViolation != null) {
            return rangeViolation;
        }
        String targetViolation = blockTargetViolation(client.hitResult, pos);
        if (targetViolation != null) {
            return targetViolation;
        }
        double distance = blockDistance(player, pos);
        if (!PlayerActionGeometry.withinReach(distance, player.blockInteractionRange())) {
            return "The block " + pos + " is " + format(distance) + " blocks away, outside vanilla block reach "
                    + format(player.blockInteractionRange());
        }
        return null;
    }

    static String blockTargetViolation(HitResult hit, BlockPos pos) {
        // Even a missed ray has a BlockHitResult with a position.
        if (!(hit instanceof BlockHitResult blockHit) || hit.getType() != HitResult.Type.BLOCK) {
            return "The crosshair is not on a block, so the test may not break or use " + pos + ": " + describe(hit);
        }
        if (!blockHit.getBlockPos().equals(pos)) {
            return "The crosshair is on block " + blockHit.getBlockPos() + ", not on the test's target " + pos;
        }
        return null;
    }

    private static String entityCrosshairViolation(Minecraft client, int entityId) {
        LocalPlayer player = client.player;
        if (player == null) {
            return "No client player to act with";
        }
        String rangeViolation = interactionRangeViolation(client);
        if (rangeViolation != null) {
            return rangeViolation;
        }
        HitResult hit = client.hitResult;
        if (!(hit instanceof EntityHitResult entityHit)) {
            return "The crosshair is not on an entity, so the test may not attack entity " + entityId + ": " + describe(hit);
        }
        Entity entity = entityHit.getEntity();
        if (entity.getId() != entityId) {
            return "The crosshair is on entity " + entity.getId() + " (" + entity.getType() + "), not on the test's target " + entityId;
        }
        double distance = Math.sqrt(entity.getBoundingBox().distanceToSqr(player.getEyePosition()));
        if (!PlayerActionGeometry.withinReach(distance, player.entityInteractionRange())) {
            return "Entity " + entityId + " is " + format(distance) + " blocks away, outside vanilla entity reach "
                    + format(player.entityInteractionRange());
        }
        return null;
    }

    private static String interactionRangeViolation(Minecraft client) {
        LocalPlayer player = client.player;
        if (player == null) {
            return "No client player to act with";
        }
        return PlayerActionGeometry.interactionRangeViolation(
                player.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE),
                modifierIds(player.getAttribute(Attributes.BLOCK_INTERACTION_RANGE)),
                player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE),
                modifierIds(player.getAttribute(Attributes.ENTITY_INTERACTION_RANGE)),
                VANILLA_BLOCK_REACH,
                VANILLA_ENTITY_REACH,
                player.isCreative());
    }

    private static List<String> modifierIds(AttributeInstance instance) {
        if (instance == null) {
            return List.of();
        }
        return instance.getModifiers().stream().map(modifier -> modifier.id().toString()).toList();
    }

    private static String describe(HitResult hit) {
        return hit == null ? "no hit result" : hit.getType() + " at " + format(hit.getLocation().x) + ","
                + format(hit.getLocation().y) + "," + format(hit.getLocation().z);
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    private static double horizontalDistance(Vec3 from, Vec3 to) {
        return Math.sqrt(PlayerActionGeometry.horizontalDistanceSqr(to.x - from.x, to.z - from.z));
    }

    private static void syncLook(LocalPlayer player) {
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        player.yRotO = yaw;
        player.xRotO = pitch;
        player.setYHeadRot(yaw);
        player.yHeadRotO = yaw;
        player.setYBodyRot(yaw);
        player.yBodyRotO = yaw;
    }
}
