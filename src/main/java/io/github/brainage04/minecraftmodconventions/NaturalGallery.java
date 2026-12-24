package io.github.brainage04.minecraftmodconventions;

import com.mojang.authlib.GameProfile;
import io.github.brainage04.minecraftmodconventions.mixin.PlayerInfoAccessor;
import java.io.IOException;
import java.io.UncheckedIOException;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.client.CameraType;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.ClientAsset;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.apache.commons.io.FileUtils;

/**
 * Takes a mod's store pictures in the generated world and with the player skins that
 * {@code scripts/gallery.init.gradle} passes in. The mod supplies its places and its scenes.
 */
@SuppressWarnings("UnstableApiUsage") // Fabric marks its client GameTest API experimental
public final class NaturalGallery {
    private static final String TERRAIN_IMPORT = "io.github.brainage04.gallery.GalleryTerrain";
    // Its texture is drawn for slim arms, but its Mojang profile says wide, which leaves black seams.
    private static final String SLIM_ARMED_PLAYER = "Deluxe_Dave";
    private static final int MAX_PLAYERS = 20;
    private static final int RENDER_IDLE_TICKS = 12;
    private static final int VIEW_TIMEOUT_TICKS = 6000;
    private static final int SETTLE_TICKS = 10;
    private static final int SYNC_TIMEOUT_TICKS = 160;
    private static final int SKIN_TIMEOUT_TICKS = 400;
    private static final double SCENE_RADIUS = 180.0D;
    private static final double ANIMAL_RADIUS = 24.0D;
    private static final int GROUND_AHEAD = 3;
    private static final int ITEM_NAME_TICKS = 45;
    private static final Vec3 OFF_STAGE = new Vec3(0.0D, 60.0D, -90.0D);
    private static final double CAMERA_DRIFT = 0.05D;
    private static final double ARRIVAL_DISTANCE = 1.2D;

    private final ClientGameTestContext context;
    private final TestDedicatedServerContext server;
    private final GalleryRoster roster;
    private final Path outputDir;
    private final List<String> requestedShots;
    private final Set<String> offeredShots = new LinkedHashSet<>();
    private final Set<String> missingShots = new LinkedHashSet<>();
    private final List<String> misaimed = new ArrayList<>();
    private final List<GalleryBot> bots = new ArrayList<>();

    private NaturalGallery(
            ClientGameTestContext context, TestDedicatedServerContext server, GalleryRoster roster) {
        this.context = context;
        this.server = server;
        this.roster = roster;
        this.outputDir = Path.of(property("gallery.outputDir"));
        this.requestedShots = Arrays.stream(System.getProperty("gallery.shots", "").split(","))
                .map(String::strip)
                .filter(shot -> !shot.isEmpty())
                .toList();
    }

    /**
     * Runs {@code prepare} before the viewer joins, so nothing it builds is seen, and starts the viewer at the view it
     * returns. {@code shots} then takes the pictures.
     */
    public static void run(
            ClientGameTestContext context,
            Difficulty difficulty,
            Function<ServerLevel, GalleryView> prepare,
            Consumer<NaturalGallery> shots) {
        FixedCalendar.requireOrdinaryDay();
        String seed = property("gallery.seed");
        GalleryRoster roster = GalleryRoster.load(Path.of(property("gallery.roster")));
        context.runOnClient(_ -> HudElementRegistry.removeElement(ClientGameTestRecordingHud.HUD_ID));
        applyOptions(context);
        try (TestDedicatedServerContext server = context.worldBuilder()
                .setUseConsistentSettings(false)
                .adjustSettings(state -> {
                    naturalWorld(state, seed, difficulty);
                    copyPregenerated(Path.of(property("gallery.region")).getParent());
                })
                .createServer(serverProperties(seed, difficulty))) {
            GalleryView start = server.computeOnServer(minecraftServer ->
                    prepareServer(minecraftServer, seed, roster, prepare));
            NaturalGallery gallery = new NaturalGallery(context, server, roster);
            try {
                ClientGameTestServers.connectToDedicatedServer(context, server, "Natural gallery");
                ClientGameTestServers.assertClientWorldAndPlayerAvailable(context);
                // Loading takes minutes, long enough to drown at a start on the open sea.
                gallery.onServer(viewer -> {
                    viewer.setGameMode(GameType.SPECTATOR);
                    grantAdvancements(viewer);
                });
                importTerrain(context);
                gallery.onServer(viewer -> {
                    start.place(viewer);
                    viewer.setGameMode(GameType.SURVIVAL);
                });
                applyOptions(context);
                gallery.waitForSkins();
                shots.accept(gallery);
                gallery.requireEveryShot();
            } finally {
                gallery.dismissBots();
                ClientGameTestServers.disconnectFromDedicatedServer(context);
            }
        }
    }

    public ClientGameTestContext context() {
        return context;
    }

    public TestDedicatedServerContext server() {
        return server;
    }

    public GalleryRoster roster() {
        return roster;
    }

    public List<GalleryBot> bots() {
        return List.copyOf(bots);
    }

    public boolean wants(String shot) {
        return offer(shot, requestedShots.isEmpty() || requestedShots.contains(shot));
    }

    /** For a picture that is not part of the set and is only taken when it is named. */
    public boolean asksFor(String shot) {
        return offer(shot, requestedShots.contains(shot));
    }

    private boolean offer(String shot, boolean wanted) {
        offeredShots.add(shot);
        if (wanted) {
            missingShots.add(shot);
        }
        return wanted;
    }

    private void requireEveryShot() {
        ClientGameTestScenes.require(offeredShots.containsAll(requestedShots),
                "Asked for " + requestedShots + ", but galleryShots takes " + offeredShots
                        + ", or nothing for every picture");
        ClientGameTestScenes.require(missingShots.isEmpty(), "These pictures were not taken: " + missingShots);
        ClientGameTestScenes.require(misaimed.isEmpty(),
                "Whoever shoots or hits must look at its target:\n" + String.join("\n", misaimed));
    }

    public ServerPlayer viewer(MinecraftServer minecraftServer) {
        return ClientGameTestScenes.player(minecraftServer, roster.owner().name());
    }

    public void onServer(Consumer<ServerPlayer> action) {
        server.runOnServer(minecraftServer -> action.accept(viewer(minecraftServer)));
    }

    public List<GalleryBot> join(List<GameProfile> profiles) {
        List<GalleryBot> joined = server.computeOnServer(minecraftServer ->
                profiles.stream().map(profile -> GalleryBot.join(minecraftServer, profile)).toList());
        bots.addAll(joined);
        waitForSkins();
        slimArms();
        return joined;
    }

    public void dismissBots() {
        server.runOnServer(_ -> bots.forEach(GalleryBot::close));
        bots.clear();
    }

    /** Sends every bot out of sight and takes the arrows and items of the last picture away. */
    public void clearScene(ServerLevel level, Vec3 centre) {
        for (GalleryBot bot : bots) {
            ServerPlayer player = bot.player();
            player.stopUsingItem();
            player.stopRiding();
            player.removeAllEffects();
            player.setArrowCount(0);
            player.setShiftKeyDown(false);
            player.setPose(Pose.STANDING);
            player.setLastClientInput(Input.EMPTY);
            player.setGameMode(GameType.SPECTATOR);
            new GalleryView(centre.add(OFF_STAGE), 0.0F, 0.0F).place(player);
        }
        AABB box = new AABB(centre, centre).inflate(SCENE_RADIUS);
        level.getEntitiesOfClass(AbstractArrow.class, box).forEach(Entity::discard);
        level.getEntitiesOfClass(ItemEntity.class, box).forEach(Entity::discard);
    }

    /**
     * Puts the viewer at {@code view}, clears and levels the ground in front of it and builds {@code scene} there. The
     * picture can be taken when this returns.
     */
    public void arrive(GalleryView view, GalleryKit kit, Consumer<ServerPlayer> scene) {
        onServer(viewer -> {
            kit.equip(viewer);
            view.place(viewer);
        });
        look(view, CameraType.FIRST_PERSON);
        settle();
        // An entity made before the viewer is there is saved with its chunk and comes back as another entity.
        onServer(viewer -> {
            ServerLevel level = viewer.level();
            // An animal that walks by pushes the viewer.
            level.getEntitiesOfClass(Mob.class, AABB.ofSize(
                            view.position(), 2 * ANIMAL_RADIUS, 2 * ANIMAL_RADIUS, 2 * ANIMAL_RADIUS))
                    .forEach(Entity::discard);
            view.place(viewer);
            BlockPos feet = BlockPos.containing(view.position());
            GalleryCamp.levelGround(level, feet.relative(Direction.fromYRot(view.yaw()), GROUND_AHEAD),
                    level.getBlockState(feet.below()));
            scene.accept(viewer);
        });
        settle();
        context.waitTicks(ITEM_NAME_TICKS);
        ClientGameTestCommands.clearChat(context);
    }

    public void look(GalleryView view, CameraType camera) {
        waitForViewer(view.position());
        // The server does not send the selected slot.
        int slot = server.computeOnServer(
                minecraftServer -> viewer(minecraftServer).getInventory().getSelectedSlot());
        context.runOnClient(client -> {
            client.options.setCameraType(camera);
            client.player.getInventory().setSelectedSlot(slot);
        });
        turnClient(view);
    }

    public void turnClient(GalleryView view) {
        context.runOnClient(client -> {
            client.player.setYRot(view.yaw());
            client.player.yRotO = view.yaw();
            client.player.setYHeadRot(view.yaw());
            client.player.yHeadRotO = view.yaw();
            client.player.setYBodyRot(view.yaw());
            client.player.yBodyRotO = view.yaw();
            client.player.setXRot(view.pitch());
            client.player.xRotO = view.pitch();
        });
    }

    public void cameraDistance(double blocks) {
        onServer(viewer -> viewer.getAttribute(Attributes.CAMERA_DISTANCE).setBaseValue(blocks));
        context.runOnClient(client -> client.player.getAttribute(Attributes.CAMERA_DISTANCE).setBaseValue(blocks));
    }

    /** Turns the viewer to the entity where the client draws it, this far above its feet. */
    public void aimAt(Entity target, double height) {
        int id = target.getId();
        context.waitFor(client -> client.level.getEntity(id) != null, SYNC_TIMEOUT_TICKS);
        GalleryView aim = context.computeOnClient(client -> {
            Vec3 eye = client.player.getEyePosition();
            Vec3 point = client.level.getEntity(id).position().add(0.0D, height, 0.0D);
            return new GalleryView(client.player.position(),
                    GalleryView.yawTowards(eye, point), GalleryView.pitchTowards(eye, point));
        });
        turnClient(aim);
        onServer(viewer -> {
            viewer.setYRot(aim.yaw());
            viewer.setYHeadRot(aim.yaw());
            viewer.setXRot(aim.pitch());
        });
    }

    public void waitForViewer(Vec3 position) {
        for (int tick = 0; tick < SYNC_TIMEOUT_TICKS; tick++) {
            if (context.computeOnClient(client -> client.player != null
                    && client.player.position().distanceTo(position) < ARRIVAL_DISTANCE)) {
                return;
            }
            context.waitTick();
        }
        throw new AssertionError("The viewer did not reach " + position + ": " + context.computeOnClient(client ->
                client.player == null ? "no player" : client.player.position() + ", health " + client.player.getHealth()
                        + ", screen " + client.gui.screen()));
    }

    /** Fails when the viewer has moved from this view, so a pair of pictures shares one camera. */
    public void requireViewer(GalleryView view) {
        context.runOnClient(client -> ClientGameTestScenes.require(
                client.player.position().distanceTo(view.position()) <= CAMERA_DRIFT
                        && Math.abs(Mth.wrapDegrees(client.player.getYRot() - view.yaw())) <= CAMERA_DRIFT
                        && Math.abs(client.player.getXRot() - view.pitch()) <= CAMERA_DRIFT,
                "The camera moved from " + view + " to " + client.player.position()));
    }

    public void waitForHands() {
        record Hand(int entityId, Tag item) {
        }
        List<Hand> hands = server.computeOnServer(_ -> bots.stream()
                .filter(bot -> !bot.player().isSpectator())
                .peek(GalleryBot::sync)
                .map(GalleryBot::player)
                .map(player -> new Hand(player.getId(), saved(player)))
                .toList());
        context.waitFor(client -> hands.stream().allMatch(hand ->
                client.level.getEntity(hand.entityId()) instanceof AbstractClientPlayer player
                        && saved(player).equals(hand.item())), SYNC_TIMEOUT_TICKS);
    }

    /** Server and client have their own enchantment registries, so only the saved form of an item compares. */
    private static Tag saved(Player player) {
        return ItemStack.OPTIONAL_CODEC.encodeStart(
                player.registryAccess().createSerializationContext(NbtOps.INSTANCE), player.getMainHandItem())
                .getOrThrow();
    }

    public void settle() {
        ClientGameTestWaits.waitForWholeView(context, RENDER_IDLE_TICKS, VIEW_TIMEOUT_TICKS);
        context.waitTicks(SETTLE_TICKS);
    }

    public void clearHud() {
        context.runOnClient(client -> {
            client.gui.hud.getChat().clearMessages(false);
            client.gui.hud.setOverlayMessage(Component.empty(), false);
            client.gui.toastManager().clear();
        });
        context.waitTick();
    }

    public void capture(String name) {
        Map<Integer, Integer> targets = server.computeOnServer(
                minecraftServer -> GalleryAim.targets(viewer(minecraftServer).level()));
        context.computeOnClient(client -> GalleryAim.faults(client, targets))
                .forEach(fault -> misaimed.add(name + ": " + fault));
        context.takeScreenshot(TestScreenshotOptions.of(name)
                .disableCounterPrefix()
                .withSize(ShowcaseStandard.SHOWCASE_WIDTH, ShowcaseStandard.SHOWCASE_HEIGHT)
                .withDestinationDir(outputDir));
        missingShots.remove(name);
    }

    public void hideHud(boolean hidden) {
        context.runOnClient(client -> {
            if (client.gui.hud.isHidden() != hidden) {
                client.gui.hud.toggle();
            }
        });
    }

    private void waitForSkins() {
        context.waitFor(client -> {
            ClientPacketListener connection = client.getConnection();
            return connection.getPlayerInfo(roster.owner().name()) != null
                    && bots.stream().allMatch(bot -> connection.getPlayerInfo(bot.player().getUUID()) != null)
                    && connection.getOnlinePlayers().stream().allMatch(NaturalGallery::hasSignedSkin);
        }, SKIN_TIMEOUT_TICKS);
    }

    // DefaultPlayerSkin marks its own skins secure too, so only a downloaded texture proves the player's skin.
    private static boolean hasSignedSkin(PlayerInfo player) {
        PlayerSkin skin = player.getSkin();
        return skin.secure() && skin.body() instanceof ClientAsset.DownloadedTexture;
    }

    private void slimArms() {
        context.runOnClient(client -> {
            for (PlayerInfo player : client.getConnection().getOnlinePlayers()) {
                PlayerSkin skin = player.getSkin();
                if (player.getProfile().name().equals(SLIM_ARMED_PLAYER) && skin.model() != PlayerModelType.SLIM) {
                    PlayerSkin slim = new PlayerSkin(
                            skin.body(), skin.cape(), skin.elytra(), PlayerModelType.SLIM, skin.secure());
                    Supplier<PlayerSkin> lookup = () -> slim;
                    ((PlayerInfoAccessor) player).minecraftmodconventions$setSkinLookup(lookup);
                }
            }
        });
    }

    /** An advancement earned during a shot adds experience to the level the shot asked for. */
    private static void grantAdvancements(ServerPlayer player) {
        for (AdvancementHolder advancement : player.level().getServer().getAdvancements().getAllAdvancements()) {
            for (String criterion : advancement.value().criteria().keySet()) {
                player.getAdvancements().award(advancement, criterion);
            }
        }
    }

    private static void applyOptions(ClientGameTestContext context) {
        context.runOnClient(client -> {
            GalleryPreset.apply(client.options);
            client.options.autoSuggestions().set(false);
            client.options.notificationDisplayTime().set(ClientGameTestScenes.SHORTEST_NOTIFICATION);
            client.options.particles().set(ParticleStatus.ALL);
            client.smartCull = false;
            if (client.getConnection() != null) {
                client.options.broadcastOptions();
            }
        });
    }

    private static void naturalWorld(WorldCreationUiState state, String seed, Difficulty difficulty) {
        state.setWorldType(new WorldCreationUiState.WorldTypeEntry(state.getSettings()
                .worldgenLoadContext()
                .lookupOrThrow(Registries.WORLD_PRESET)
                .getOrThrow(WorldPresets.NORMAL)));
        state.setSeed(seed);
        state.setGenerateStructures(true);
        state.setDifficulty(difficulty);
    }

    /**
     * Trees and pools depend on the order chunks generate in, so a new world differs from run to run. The test
     * framework has just deleted the old world, and starts the server after this.
     */
    private static void copyPregenerated(Path overworld) {
        Path world = Path.of("world", "dimensions", "minecraft", "overworld");
        try {
            for (String kind : List.of("region", "entities", "poi")) {
                FileUtils.copyDirectory(overworld.resolve(kind).toFile(), world.resolve(kind).toFile());
            }
        } catch (IOException exception) {
            throw new UncheckedIOException("Failed to copy the pregenerated world " + overworld, exception);
        }
    }

    private static Properties serverProperties(String seed, Difficulty difficulty) {
        Properties properties = new Properties();
        properties.setProperty("server-port", Integer.toString(ClientGameTestServers.findAvailablePort()));
        properties.setProperty("level-type", WorldPresets.NORMAL.identifier().toString());
        properties.setProperty("level-seed", seed);
        properties.setProperty("generate-structures", "true");
        properties.setProperty("spawn-protection", "0");
        // The viewer joins with the real UUID that carries the skin, which the test framework does not whitelist.
        properties.setProperty("white-list", "false");
        properties.setProperty("server-ip", "127.0.0.1");
        properties.setProperty("difficulty", difficulty.getSerializedName());
        properties.setProperty("max-players", Integer.toString(MAX_PLAYERS));
        // The watchdog would stop the server while the client compiles a long frame.
        properties.setProperty("max-tick-time", "-1");
        GalleryPreset.applyServerProperties(properties);
        return properties;
    }

    private static GalleryView prepareServer(
            MinecraftServer server, String seed, GalleryRoster roster, Function<ServerLevel, GalleryView> prepare) {
        ServerLevel level = server.overworld();
        ClientGameTestScenes.require(!level.isFlat() && level.getSeed() == Long.parseLong(seed),
                "Wrong gallery world: seed " + level.getSeed() + ", flat " + level.isFlat());
        // An offline login that matches this profile takes it over, signed skin included.
        server.setSingleplayerProfile(roster.owner());
        ClientGameTestScenes.runCommand(server, GalleryPreset.TimeOfDay.DAYTIME.command());
        ClientGameTestScenes.runCommand(server, "weather clear");
        GameRules rules = server.getGameRules();
        rules.set(GameRules.ADVANCE_TIME, false, server);
        rules.set(GameRules.ADVANCE_WEATHER, false, server);
        rules.set(GameRules.SPAWN_MOBS, false, server);
        rules.set(GameRules.PVP, true, server);
        rules.set(GameRules.SHOW_ADVANCEMENT_MESSAGES, false, server);
        rules.set(GameRules.RESPAWN_RADIUS, 0, server);
        rules.set(GameRules.NATURAL_HEALTH_REGENERATION, false, server);
        rules.set(GameRules.LOCATOR_BAR, false, server);
        GalleryView start = prepare.apply(level);
        server.setRespawnData(LevelData.RespawnData.of(
                level.dimension(), BlockPos.containing(start.position()), start.yaw(), start.pitch()));
        return start;
    }

    private static void importTerrain(ClientGameTestContext context) {
        ServiceLoader.load(FabricClientGameTest.class).stream()
                .filter(provider -> provider.type().getName().equals(TERRAIN_IMPORT))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "No " + TERRAIN_IMPORT + ": run with scripts/gallery.init.gradle"))
                .get()
                .runTest(context);
    }

    private static String property(String key) {
        String value = System.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing " + key + ": run with scripts/gallery.init.gradle");
        }
        return value;
    }
}
