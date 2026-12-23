package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.SpectralArrow;
import net.minecraft.world.food.FoodConstants;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Properties;
import java.util.Set;

public final class ClientGameTestScenes {
    public static final int LOAD_TIMEOUT_TICKS = 2400;
    private static final int SERVER_TIMEOUT_TICKS = 200;
    private static final int RENDER_IDLE_TICKS = 15;
    private static final int UNLOADED_EDGE_CHUNKS = 2;
    static final double SHORTEST_NOTIFICATION = 0.5D;
    private static final double ARROW_DROP = 0.04D;
    private static final double ARRIVAL_DISTANCE = 0.01D;

    private ClientGameTestScenes() {
    }

    public static Properties flatServerProperties(int viewDistance) {
        Properties properties = ClientGameTestServers.flatServerProperties();
        properties.setProperty("view-distance", Integer.toString(viewDistance));
        return properties;
    }

    public static void drawWholeScene(ClientGameTestContext context, int viewDistance) {
        context.runOnClient(client -> {
            client.options.renderDistance().set(viewDistance);
            // The server sends chunks out to the distance the client last told it.
            client.options.broadcastOptions();
            client.options.chunkSectionFadeInTime().set(0.0D);
            client.options.notificationDisplayTime().set(SHORTEST_NOTIFICATION);
            client.smartCull = false;
        });
    }

    public static void runCommand(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withSuppressedOutput(), command);
    }

    public static void holdNoon(MinecraftServer server) {
        List.of(
                "gamerule advance_time false",
                "gamerule advance_weather false",
                "gamerule spawn_mobs false",
                "weather clear",
                "time set noon"
        ).forEach(command -> runCommand(server, command));
    }

    public static ServerPlayer player(MinecraftServer server) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            throw new AssertionError("Expected the client's player to stay connected");
        }
        return players.getFirst();
    }

    public static ServerPlayer player(MinecraftServer server, String name) {
        ServerPlayer player = server.getPlayerList().getPlayerByName(name);
        if (player == null) {
            throw new AssertionError("Expected player " + name + " to stay connected");
        }
        return player;
    }

    public static void resetPlayer(ServerPlayer player) {
        player.stopRiding();
        player.getInventory().clearContent();
        player.getInventory().setSelectedSlot(0);
        player.experienceProgress = 0.0F;
        player.totalExperience = 0;
        player.setExperienceLevels(0);
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(FoodConstants.MAX_FOOD);
        player.getFoodData().setSaturation(FoodConstants.MAX_SATURATION);
        player.setDeltaMovement(Vec3.ZERO);
        player.clearFire();
        player.removeAllEffects();
    }

    public static void teleport(ServerPlayer player, ServerLevel level, Vec3 position, float yaw, float pitch) {
        player.teleportTo(level, position.x, position.y, position.z, Set.of(), yaw, pitch, true);
    }

    public static void waitForArrival(ClientGameTestContext context, ResourceKey<?> dimension, Vec3 position) {
        context.waitFor(client -> client.level != null
                && client.player != null
                && client.gui.screen() == null
                && client.level.dimension() == dimension
                && client.player.position().distanceTo(position) < ARRIVAL_DISTANCE, LOAD_TIMEOUT_TICKS);
    }

    public static void waitForTerrain(ClientGameTestContext context, int viewDistance) {
        ClientGameTestWaits.waitForChunkWindow(context, viewDistance - UNLOADED_EDGE_CHUNKS, LOAD_TIMEOUT_TICKS);
        ClientGameTestWaits.waitForRenderSettled(context, RENDER_IDLE_TICKS, LOAD_TIMEOUT_TICKS);
    }

    public static void mine(ClientGameTestContext context, TestDedicatedServerContext server, BlockPos pos) {
        ClientGameTestPlayerActions.lookAtBlock(context, pos);
        ClientGameTestPlayerActions.mine(context, pos);
        ClientGameTestWaits.waitForServer(
                context,
                server,
                minecraftServer -> player(minecraftServer).level().getBlockState(pos).isAir(),
                SERVER_TIMEOUT_TICKS,
                "the server breaks the mined block");
    }

    /** The first free height of the column, which {@code Level.getHeight} only knows once the chunk is loaded. */
    public static int topY(ServerLevel level, Heightmap.Types type, int x, int z) {
        return level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))
                .getHeight(type, SectionPos.sectionRelative(x), SectionPos.sectionRelative(z)) + 1;
    }

    public static void fill(ServerLevel level, BlockPos from, BlockPos to, BlockState state) {
        for (BlockPos pos : BlockPos.betweenClosed(from, to)) {
            level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        }
    }

    public static void shootArrow(
            ServerLevel level, ServerPlayer shooter, Vec3 from, Vec3 to, float speed, boolean spectral) {
        ItemStack bow = new ItemStack(Items.BOW);
        AbstractArrow arrow = spectral
                ? new SpectralArrow(level, from.x, from.y, from.z, new ItemStack(Items.SPECTRAL_ARROW), bow)
                : new Arrow(level, from.x, from.y, from.z, new ItemStack(Items.ARROW), bow);
        Vec3 direction = to.subtract(from).normalize().add(0.0D, ARROW_DROP, 0.0D);
        float yaw = GalleryView.yawTowards(Vec3.ZERO, direction);
        shooter.setYRot(yaw);
        shooter.setYHeadRot(yaw);
        shooter.setYBodyRot(yaw);
        shooter.setXRot(GalleryView.pitchTowards(Vec3.ZERO, direction));
        arrow.setOwner(shooter);
        arrow.setCritArrow(true);
        arrow.shoot(direction.x, direction.y, direction.z, speed, 0.0F);
        level.addFreshEntity(arrow);
    }

    public static ItemStack enchanted(ServerLevel level, Item item, ResourceKey<Enchantment> key, int enchantmentLevel) {
        ItemStack stack = new ItemStack(item);
        enchant(level, stack, key, enchantmentLevel);
        return stack;
    }

    public static void enchant(ServerLevel level, ItemStack stack, ResourceKey<Enchantment> key, int enchantmentLevel) {
        stack.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key), enchantmentLevel);
    }

    public static int count(ServerPlayer player, Item item) {
        return player.getInventory().getNonEquipmentItems().stream()
                .filter(stack -> stack.is(item))
                .mapToInt(ItemStack::getCount)
                .sum();
    }

    public static void requireCount(ServerPlayer player, Item item, int expected) {
        int actual = count(player, item);
        require(actual == expected, "Expected " + expected + " " + item + " in the inventory, found " + actual);
    }

    public static List<ItemEntity> droppedItems(ServerLevel level, AABB box) {
        return level.getEntitiesOfClass(ItemEntity.class, box);
    }

    public static void requireNoDrops(ServerLevel level, AABB box) {
        List<ItemEntity> items = droppedItems(level, box);
        require(items.isEmpty(), "No drop may stay in the world inside " + box + ": " + items);
    }

    public static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
