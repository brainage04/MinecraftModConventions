package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.RecordingPerformanceStats.OverlayLine;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.metadata.ModMetadata;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.function.ToIntFunction;

/** What a film shows: the mod, the loader and the game that run, read from their own metadata. */
record FilmVersion(
        String mod, String version, List<String> loaderParts, String minecraft, String recorder) {
    private static final String MOD_ID_PROPERTY = "minecraftmodconventions.clientGameTestRecorder.modId";

    static String recordedModId() {
        final String modId = System.getProperty(MOD_ID_PROPERTY, "");
        if (modId.isBlank()) {
            throw new IllegalStateException("A recording needs mod_id in gradle.properties, to show the mod's version");
        }
        return modId;
    }

    static FilmVersion ofRunningGame() {
        ModMetadata mod = metadata(recordedModId());
        return new FilmVersion(mod.getName(), mod.getVersion().getFriendlyString(),
                List.of(nameAndVersion("fabricloader"), nameAndVersion("fabric-api")),
                metadata("minecraft").getVersion().getFriendlyString(),
                metadata(MinecraftModConventions.MOD_ID).getVersion().getFriendlyString());
    }

    private static String nameAndVersion(String id) {
        ModMetadata metadata = metadata(id);
        return metadata.getName() + " " + metadata.getVersion().getFriendlyString();
    }

    private static ModMetadata metadata(String id) {
        return FabricLoader.getInstance().getModContainer(id)
                .orElseThrow(() -> new IllegalStateException("The recorded game has no mod " + id))
                .getMetadata();
    }

    /** Each value wraps inside its own column, so that no line is wider than {@code mostWidth}. */
    List<OverlayLine> lines(ToIntFunction<String> textWidth, int mostWidth) {
        List<OverlayLine> lines = new ArrayList<>();
        row(lines, "Mod", List.of(mod + " " + version), textWidth, mostWidth);
        row(lines, "Modloader", loaderParts, textWidth, mostWidth);
        row(lines, "Minecraft Version", List.of("Minecraft " + minecraft), textWidth, mostWidth);
        return lines;
    }

    private static void row(List<OverlayLine> lines, String name, List<String> values,
            ToIntFunction<String> textWidth, int mostWidth) {
        int mostValueWidth = mostWidth - OverlayLine.fixed(name, "").width(textWidth);
        String shownName = name;
        for (String value : values) {
            for (String part : ClientGameTestRecordingHud.wrap(
                    value, mostValueWidth, ClientGameTestRecordingHud.MAX_BLOCK_LINES, textWidth)) {
                lines.add(OverlayLine.fixed(shownName, part));
                shownName = "";
            }
        }
    }

    Properties evidence() {
        Properties evidence = new Properties();
        evidence.setProperty("filmMod", mod);
        evidence.setProperty("filmModVersion", version);
        evidence.setProperty("filmLoader", String.join(", ", loaderParts));
        evidence.setProperty("filmMinecraft", minecraft);
        evidence.setProperty("filmRecorder", recorder);
        return evidence;
    }
}
