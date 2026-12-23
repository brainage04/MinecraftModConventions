package io.github.brainage04.gallery;

import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;
import me.cortex.voxy.client.config.VoxyConfig;
import me.cortex.voxy.client.core.IVoxyRenderSystemHolder;
import me.cortex.voxy.commonImpl.VoxyCommon;
import me.cortex.voxy.commonImpl.WorldIdentifier;
import me.cortex.voxy.commonImpl.importers.WorldImporter;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.irisshaders.iris.Iris;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GalleryTerrain implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(GalleryTerrain.class);
    private static final int IMPORT_TIMEOUT_TICKS = 10 * 60 * SharedConstants.TICKS_PER_SECOND;
    private static final int CHUNKS_PER_SECTION = 32;
    private static final int RADIUS = Integer.getInteger("gallery.radius");
    private static final int LOD_CHUNKS = Integer.getInteger("gallery.lod_chunks");
    private static final String PACK = System.getProperty("gallery.shader");

    @Override
    public void runTest(ClientGameTestContext context) {
        AtomicInteger chunks = new AtomicInteger(-1);
        WorldImporter importer =
                context.computeOnClient(
                        client -> {
                            check(client);
                            var instance = VoxyCommon.getInstance();
                            return new WorldImporter(
                                    WorldIdentifier.ofEngine(client.level),
                                    client.level,
                                    instance.getServiceManager(),
                                    instance.savingServiceRateLimiter);
                        });
        try {
            importer.importRegionDirectoryAsync(new File(System.getProperty("gallery.region")));
            importer.runImport((loaded, total) -> {}, chunks::set);
            context.waitFor(client -> chunks.get() >= 0, IMPORT_TIMEOUT_TICKS);
            int side = 2 * RADIUS + 1;
            if (chunks.get() < side * side) {
                throw new IllegalStateException(
                        "Incomplete Voxy region: " + chunks.get() + " chunks");
            }
            context.runOnClient(
                    client -> {
                        check(client);
                        client.options.save();
                        client.gui.hud.getChat().clearMessages(true);
                    });
            LOGGER.info("Gallery: imported {} chunks, Voxy={} Iris={}", chunks, LOD_CHUNKS, PACK);
        } finally {
            importer.shutdown();
        }
    }

    private static void check(Minecraft client) {
        VoxyConfig config = VoxyConfig.CONFIG;
        if (!config.isRenderingEnabled()
                || IVoxyRenderSystemHolder.getNullable() == null
                || config.sectionRenderDistance * CHUNKS_PER_SECTION != LOD_CHUNKS
                || !"FOG_AND_FADE".equals(config.fogMode)) {
            throw new IllegalStateException("Voxy renderer, fog or LOD radius mismatch");
        }
        if (!Iris.isPackInUseQuick() || !PACK.equals(Iris.getCurrentPackName())) {
            throw new IllegalStateException(
                    "Expected active Iris shader " + PACK + ", got " + Iris.getCurrentPackName());
        }
        if (client.options.getEffectiveRenderDistance() != SharedConstants.MAX_RENDER_DISTANCE
                || client.options.chatWidth().get() != 1.0) {
            throw new IllegalStateException(
                    "Gallery render distance or chat width differs from preset");
        }
    }
}
