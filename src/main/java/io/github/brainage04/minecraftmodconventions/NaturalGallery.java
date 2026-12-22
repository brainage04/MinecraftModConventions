package io.github.brainage04.minecraftmodconventions;

import com.mojang.authlib.GameProfile;
import io.github.brainage04.minecraftmodconventions.mixin.PlayerInfoAccessor;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.CameraType;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.ClientAsset;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Takes a mod's store pictures in the generated world and with the player skins that
 * {@code scripts/gallery.init.gradle} passes in. The mod supplies its places and its scenes.
 */
@SuppressWarnings("UnstableApiUsage")
public final class NaturalGallery {
    private static final String TERRAIN_IMPORT = "io.github.brainage04.gallery.GalleryTerrain";
    // Its texture is drawn for slim arms, but its Mojang profile says wide, which leaves black seams.
    private static final String SLIM_ARMED_PLAYER = "Deluxe_Dave";
    private static final int MAX_PLAYERS = 20;
    private static final int CHUNK_RADIUS = 12;
    private static final int CHUNK_TIMEOUT_TICKS = 1800;
    private static final int RENDER_IDLE_TICKS = 12;
    private static final int RENDER_TIMEOUT_TICKS = 600;
    private static final int SETTLE_TICKS = 10;
    private static final int SYNC_TIMEOUT_TICKS = 160;
    private static final int SKIN_TIMEOUT_TICKS = 400;
    private static final double ARRIVAL_DISTANCE = 1.2D;

    private final ClientGameTestContext context;
    private final TestDedicatedServerContext server;
    private final GalleryRoster roster;
    private final Path outputDir;
    private final List<String> requestedShots;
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
        String seed = property("gallery.seed");
        GalleryRoster roster = GalleryRoster.load(Path.of(property("gallery.roster")));
        context.runOnClient(_ -> HudElementRegistry.removeElement(ClientGameTestRecordingHud.HUD_ID));
        applyOptions(context);
        try (TestDedicatedServerContext server = context.worldBuilder()
                .setUseConsistentSettings(false)
                .adjustSettings(state -> naturalWorld(state, seed, difficulty))
                .createServer(serverProperties(seed, difficulty))) {
            server.runOnServer(minecraftServer -> prepareServer(minecraftServer, seed, roster, prepare));
            NaturalGallery gallery = new NaturalGallery(context, server, roster);
            try {
                ClientGameTestServers.connectToDedicatedServer(context, server, "Natural gallery");
                ClientGameTestServers.assertClientWorldAndPlayerAvailable(context);
                importTerrain(context);
                applyOptions(context);
                shots.accept(gallery);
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

    public boolean wants(String shot) {
        return requestedShots.isEmpty() || requestedShots.contains(shot);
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

    /** Waits for the viewer to stand at the view the server gave it and points its camera. */
    public void look(GalleryView view, CameraType camera) {
        waitForViewer(view.position());
        context.runOnClient(client -> {
            client.options.setCameraType(camera);
            client.player.setYRot(view.yaw());
            client.player.yRotO = view.yaw();
            client.player.setYHeadRot(view.yaw());
            client.player.setYBodyRot(view.yaw());
            client.player.yBodyRotO = view.yaw();
            client.player.setXRot(view.pitch());
            client.player.xRotO = view.pitch();
        });
    }

    public void waitForViewer(Vec3 position) {
        context.waitFor(client -> client.player != null
                && client.player.position().distanceTo(position) < ARRIVAL_DISTANCE, SYNC_TIMEOUT_TICKS);
    }

    /** Waits until the viewer sees what every bot holds. */
    public void waitForHands() {
        record Hand(int entityId, ItemStack stack) {
        }
        List<Hand> hands = server.computeOnServer(_ -> bots.stream()
                .map(GalleryBot::player)
                .map(player -> new Hand(player.getId(), player.getMainHandItem().copy()))
                .toList());
        context.waitFor(client -> hands.stream().allMatch(hand ->
                client.level.getEntity(hand.entityId()) instanceof AbstractClientPlayer player
                        && player.getMainHandItem().is(hand.stack().getItem())), SYNC_TIMEOUT_TICKS);
    }

    public void settle() {
        ClientGameTestWaits.waitForChunkWindow(context, CHUNK_RADIUS, CHUNK_TIMEOUT_TICKS);
        ClientGameTestWaits.waitForRenderSettled(context, RENDER_IDLE_TICKS, RENDER_TIMEOUT_TICKS);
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
        context.takeScreenshot(TestScreenshotOptions.of(name)
                .disableCounterPrefix()
                .withSize(ShowcaseStandard.SHOWCASE_WIDTH, ShowcaseStandard.SHOWCASE_HEIGHT)
                .withDestinationDir(outputDir));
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

    private static void applyOptions(ClientGameTestContext context) {
        context.runOnClient(client -> {
            GalleryPreset.apply(client.options);
            client.options.autoSuggestions().set(false);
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

    private static Properties serverProperties(String seed, Difficulty difficulty) {
        Properties properties = new Properties();
        properties.setProperty("server-port", Integer.toString(ClientGameTestServers.findAvailablePort()));
        properties.setProperty("level-type", WorldPresets.NORMAL.identifier().toString());
        properties.setProperty("level-seed", seed);
        properties.setProperty("generate-structures", "true");
        properties.setProperty("spawn-protection", "0");
        properties.setProperty("difficulty", difficulty.getSerializedName());
        properties.setProperty("max-players", Integer.toString(MAX_PLAYERS));
        // The watchdog would stop the server while the client compiles a long frame.
        properties.setProperty("max-tick-time", "-1");
        GalleryPreset.applyServerProperties(properties);
        return properties;
    }

    private static void prepareServer(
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
