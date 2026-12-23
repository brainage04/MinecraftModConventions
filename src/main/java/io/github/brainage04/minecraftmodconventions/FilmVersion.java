package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.RecordingPerformanceStats.OverlayLine;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.metadata.ModMetadata;

import java.util.List;
import java.util.Properties;
import java.util.function.ToIntFunction;

/** What a film shows: the mod, the loader and the game that run, read from their own metadata. */
record FilmVersion(String mod, String version, String loader, String minecraft, String recorder) {
    private static final String MOD_ID_PROPERTY = "minecraftmodconventions.clientGameTestRecorder.modId";
    private static final String NAME = "Version";

    static FilmVersion ofRunningGame() {
        String modId = System.getProperty(MOD_ID_PROPERTY, "");
        if (modId.isBlank()) {
            throw new IllegalStateException("A recording needs mod_id in gradle.properties, to show the mod's version");
        }
        ModMetadata mod = metadata(modId);
        return new FilmVersion(mod.getName(), mod.getVersion().getFriendlyString(), "Fabric",
                metadata("minecraft").getVersion().getFriendlyString(),
                metadata(MinecraftModConventions.MOD_ID).getVersion().getFriendlyString());
    }

    private static ModMetadata metadata(String id) {
        return FabricLoader.getInstance().getModContainer(id)
                .orElseThrow(() -> new IllegalStateException("The recorded game has no mod " + id))
                .getMetadata();
    }

    /** One line, or two when one would be wider than {@code mostWidth}. */
    List<OverlayLine> lines(ToIntFunction<String> textWidth, int mostWidth) {
        String modAndVersion = mod + " " + version;
        String game = loader + " " + minecraft;
        OverlayLine line = OverlayLine.fixed(NAME, modAndVersion + ", " + game);
        return line.width(textWidth) <= mostWidth
                ? List.of(line)
                : List.of(OverlayLine.fixed(NAME, modAndVersion), OverlayLine.fixed("", game));
    }

    Properties evidence() {
        Properties evidence = new Properties();
        evidence.setProperty("filmMod", mod);
        evidence.setProperty("filmModVersion", version);
        evidence.setProperty("filmLoader", loader);
        evidence.setProperty("filmMinecraft", minecraft);
        evidence.setProperty("filmRecorder", recorder);
        return evidence;
    }
}
