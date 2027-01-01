package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class GalleryAim {
    static final double MOST_DEGREES_OFF = 5.0D;
    private static final double STILL = 1.0E-3D;
    private static final int RAY_STEPS = 64;
    // AbstractArrow.getAirDrag and ThrowableProjectile.getAirDrag (protected) in 26.3.
    private static final double AIR_DRAG = 0.99D;
    private static final double MELEE_BLOCKS = 6.0D;
    private static final int RECENT_HIT_TICKS = 10;

    private GalleryAim() {}

    static Map<Integer, Integer> targets(ServerLevel level) {
        Map<Integer, Integer> targets = new HashMap<>();
        for (Entity entity : level.getAllEntities()) {
            if (!(entity instanceof LivingEntity attacker)) {
                continue;
            }
            LivingEntity target = attacker instanceof Mob mob ? mob.getTarget() : null;
            if (target == null && attacker.tickCount - attacker.getLastHurtMobTimestamp() <= RECENT_HIT_TICKS) {
                target = attacker.getLastHurtMob();
            }
            if (target != null) {
                targets.put(attacker.getId(), target.getId());
            }
        }
        return targets;
    }

    static List<String> faults(Minecraft client, Map<Integer, Integer> targets) {
        Frustum view = client.gameRenderer.mainCamera().getCullFrustum();
        List<String> faults = new ArrayList<>();
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity instanceof Projectile projectile
                    && !(entity instanceof FishingHook)
                    && projectile.getOwner() instanceof LivingEntity owner
                    && view.isVisible(owner.getBoundingBox())
                    && isFlying(projectile)) {
                // A shooter looks along the launch. Gravity has bent the path since.
                note(faults, owner, degreesBetween(look(owner), launch(projectile)), "the flight of its " + name(projectile));
            } else if (entity instanceof LivingEntity attacker && view.isVisible(attacker.getBoundingBox())) {
                Entity target = targets.containsKey(attacker.getId())
                        ? client.level.getEntity(targets.get(attacker.getId()))
                        : swordTarget(client, attacker);
                if (target != null) {
                    note(faults, attacker, degreesOff(attacker.getEyePosition(), look(attacker), target.getBoundingBox()),
                            "its target " + name(target));
                }
            }
        }
        return faults;
    }

    private static boolean isFlying(Projectile projectile) {
        boolean landed = projectile instanceof AbstractArrow arrow && arrow.shakeTime > 0;
        return !landed && projectile.position().distanceTo(projectile.oldPosition()) > STILL;
    }

    private static Vec3 launch(Projectile projectile) {
        Vec3 movement = projectile.getDeltaMovement();
        for (int tick = 0; tick < projectile.tickCount; tick++) {
            movement = movement.add(0.0D, projectile.getGravity(), 0.0D).scale(1.0D / AIR_DRAG);
        }
        return movement;
    }

    /** A staged swing hurts nobody, so the nearest living thing in reach is the target. Tools also swing at blocks. */
    private static LivingEntity swordTarget(Minecraft client, LivingEntity attacker) {
        if (!attacker.isSwinging()
                || !(attacker.getMainHandItem().is(ItemTags.SWORDS) || attacker.getMainHandItem().is(ItemTags.SPEARS))) {
            return null;
        }
        LivingEntity nearest = null;
        for (LivingEntity other : client.level.getEntitiesOfClass(
                LivingEntity.class, attacker.getBoundingBox().inflate(MELEE_BLOCKS),
                other -> other != attacker && !other.isSpectator() && !other.isPassengerOfSameVehicle(attacker))) {
            if (other.closerThan(attacker, MELEE_BLOCKS)
                    && (nearest == null || other.distanceToSqr(attacker) < nearest.distanceToSqr(attacker))) {
                nearest = other;
            }
        }
        return nearest;
    }

    private static Vec3 look(LivingEntity entity) {
        return Vec3.directionFromRotation(
                entity.getXRot(), entity instanceof LocalPlayer ? entity.getYRot() : entity.getYHeadRot());
    }

    private static void note(List<String> faults, LivingEntity entity, double degrees, String goal) {
        if (degrees > MOST_DEGREES_OFF) {
            faults.add(String.format(Locale.ROOT, "%s looks %.0f degrees away from %s", name(entity), degrees, goal));
        }
    }

    private static String name(Entity entity) {
        return entity.getName().getString();
    }

    /** The angle to the nearest part of the target, so looking at a leg counts as looking at it. */
    static double degreesOff(Vec3 eye, Vec3 look, AABB target) {
        double reach = 2.0D * eye.distanceTo(target.getCenter());
        Vec3 ray = look.normalize().scale(reach);
        if (target.contains(eye) || target.clip(eye, eye.add(ray)).isPresent()) {
            return 0.0D;
        }
        double least = 180.0D;
        for (int step = 0; step <= RAY_STEPS; step++) {
            Vec3 along = eye.add(ray.scale((double) step / RAY_STEPS));
            Vec3 nearest = new Vec3(
                    Math.clamp(along.x, target.minX, target.maxX),
                    Math.clamp(along.y, target.minY, target.maxY),
                    Math.clamp(along.z, target.minZ, target.maxZ));
            least = Math.min(least, degreesBetween(look, nearest.subtract(eye)));
        }
        return least;
    }

    static double degreesBetween(Vec3 first, Vec3 second) {
        return Math.toDegrees(Math.acos(Math.clamp(first.normalize().dot(second.normalize()), -1.0D, 1.0D)));
    }
}
