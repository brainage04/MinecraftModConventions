package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShowcaseWorldTest {
    private static final long SEED = 587L;
    private static final String VERSION = "26.3";
    private static final int RADIUS = 64;
    private static final byte[] REGION = {1, 2, 3, 4};

    @TempDir
    Path root;

    private Path buildCache(String manifestSeed) throws Exception {
        Path cache = root.resolve("frozen-" + SEED + "-r" + RADIUS);
        Path region = cache.resolve("world/dimensions/minecraft/overworld/region/r.0.0.mca");
        Files.createDirectories(region.getParent());
        Files.write(region, REGION);
        Files.writeString(cache.resolve("world/level.dat"), "level");
        Files.writeString(cache.resolve("manifest.json"), """
                {"schema":1,"archetype":"frozen","seed":%s,"minecraftVersion":"26.3","radiusChunks":64,
                 "areas":[{"dimension":"minecraft:overworld","centerX":-32,"centerZ":160}]}
                """.formatted(manifestSeed));
        StringBuilder sums = new StringBuilder();
        for (String relative : new String[] {"manifest.json", "world/level.dat", "world/dimensions/minecraft/overworld/region/r.0.0.mca"}) {
            sums.append(sha256(cache.resolve(relative))).append("  ").append(relative).append('\n');
        }
        Files.writeString(cache.resolve("SHA256SUMS"), sums.toString());
        Files.writeString(cache.resolve("COMPLETE"), "");
        return cache;
    }

    private static String sha256(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }

    @Test
    void mountsTheChunkStorageAndLeavesTheCacheAndTheRunsLevelDatAlone() throws Exception {
        Path cache = buildCache(Long.toString(SEED));
        Path world = Files.createDirectories(root.resolve("run/world"));
        Files.writeString(world.resolve("level.dat"), "from the world creation screen");

        ShowcaseWorld showcase = ShowcaseWorld.open(root, "frozen", SEED, RADIUS, VERSION);
        showcase.verifyChecksums();
        showcase.mountInto(world, SEED);

        Path mounted = world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca");
        assertArrayEquals(REGION, Files.readAllBytes(mounted));
        assertEquals("from the world creation screen", Files.readString(world.resolve("level.dat")));
        Files.write(mounted, new byte[] {9});
        assertArrayEquals(REGION, Files.readAllBytes(cache.resolve("world/dimensions/minecraft/overworld/region/r.0.0.mca")));
        assertEquals(-32, showcase.area("minecraft:overworld").centerX());
        assertEquals(160, showcase.area("minecraft:overworld").centerZ());
    }

    @Test
    void refusesAMountWhoseWorldWasCreatedWithAnotherSeed() throws Exception {
        buildCache(Long.toString(SEED));
        ShowcaseWorld showcase = ShowcaseWorld.open(root, "frozen", SEED, RADIUS, VERSION);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> showcase.mountInto(Files.createDirectories(root.resolve("run/world")), SEED + 1));

        assertTrue(failure.getMessage().contains("seed"));
    }

    @Test
    void refusesToMountIntoAWorldThatAlreadyHasChunkStorage() throws Exception {
        buildCache(Long.toString(SEED));
        Path world = Files.createDirectories(root.resolve("run/world/dimensions"));
        ShowcaseWorld showcase = ShowcaseWorld.open(root, "frozen", SEED, RADIUS, VERSION);

        assertThrows(IllegalStateException.class, () -> showcase.mountInto(world.getParent(), SEED));
    }

    @Test
    void refusesAnUnfinishedCacheAndAnotherMinecraftVersion() throws Exception {
        Path cache = buildCache(Long.toString(SEED));

        assertThrows(IllegalStateException.class, () -> ShowcaseWorld.open(root, "frozen", SEED, RADIUS, "26.2"));
        Files.delete(cache.resolve("COMPLETE"));
        assertThrows(IllegalStateException.class, () -> ShowcaseWorld.open(root, "frozen", SEED, RADIUS, VERSION));
    }

    @Test
    void refusesAManifestWhoseSeedDiffersFromItsDirectoryName() throws Exception {
        buildCache("588");

        assertThrows(IllegalStateException.class, () -> ShowcaseWorld.open(root, "frozen", SEED, RADIUS, VERSION));
    }

    @Test
    void checksumVerificationCatchesAChangedRegionFile() throws Exception {
        Path cache = buildCache(Long.toString(SEED));
        Path region = cache.resolve("world/dimensions/minecraft/overworld/region/r.0.0.mca");
        ShowcaseWorld showcase = ShowcaseWorld.open(root, "frozen", SEED, RADIUS, VERSION);
        showcase.verifyChecksums();

        Files.write(region, new byte[] {7});

        assertThrows(IllegalStateException.class, showcase::verifyChecksums);
    }

    @Test
    void anAreaThatTheManifestDoesNotListIsAnError() throws Exception {
        buildCache(Long.toString(SEED));
        ShowcaseWorld showcase = ShowcaseWorld.open(root, "frozen", SEED, RADIUS, VERSION);

        assertFalse(showcase.areas().isEmpty());
        assertThrows(IllegalStateException.class, () -> showcase.area("minecraft:the_end"));
    }
}
