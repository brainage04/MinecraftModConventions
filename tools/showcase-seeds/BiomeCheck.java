import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.SplittableRandom;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

/** Compares the biome the scanner's biome source predicts with the biome stored in the generated chunks. */
final class BiomeCheck {
    private static final int SECTION = 16;
    private static final int CELLS_PER_AXIS = 4;

    private BiomeCheck() {
    }

    /** Returns {checked, matching} for random surface columns within the radius of the centre. */
    static int[] run(long seed, Path dimensionDir, int centerX, int centerZ, int count) throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        SeedSampler sampler = new SeedSampler(seed);
        SplittableRandom random = new SplittableRandom(seed);
        int reach = Scanner.RADIUS_BLOCKS - SECTION;
        Path regionDir = dimensionDir.resolve("region");
        int matching = 0;
        for (int index = 0; index < count; index++) {
            int x = centerX + random.nextInt(-reach, reach + 1);
            int z = centerZ + random.nextInt(-reach, reach + 1);
            int y = sampler.surface(x, z) - 1;
            String predicted = "minecraft:" + SeedSampler.name(sampler.biome(x, y, z));
            String stored = stored(regionDir, x, y, z);
            if (predicted.equals(stored)) {
                matching++;
            } else {
                System.err.println("differs at " + x + " " + y + " " + z + ": predicted " + predicted + ", stored " + stored);
            }
        }
        return new int[] {count, matching};
    }

    private static String stored(Path regionDir, int x, int y, int z) throws IOException {
        ChunkPos pos = new ChunkPos(Math.floorDiv(x, SECTION), Math.floorDiv(z, SECTION));
        Path file = regionDir.resolve("r." + Math.floorDiv(pos.x(), 32) + "." + Math.floorDiv(pos.z(), 32) + ".mca");
        if (!Files.exists(file)) {
            return "<no region file>";
        }
        try (RegionFile region = new RegionFile(new RegionStorageInfo("check", Level.OVERWORLD, "chunk"), file, regionDir, false);
                DataInputStream in = region.getChunkDataInputStream(pos)) {
            if (in == null) {
                return "<no chunk>";
            }
            CompoundTag chunk = NbtIo.read(in);
            int minSection = chunk.getIntOr("yPos", -4);
            CompoundTag section = chunk.getListOrEmpty("sections").getCompoundOrEmpty(Math.floorDiv(y, SECTION) - minSection);
            CompoundTag biomes = section.getCompoundOrEmpty("biomes");
            ListTag palette = biomes.getListOrEmpty("palette");
            if (palette.size() == 1) {
                return palette.getString(0).orElse("<none>");
            }
            long[] data = biomes.getLongArray("data").orElseThrow();
            int bits = Math.max(1, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
            int perLong = 64 / bits;
            int cell = (Math.floorMod(y, SECTION) >> 2) * CELLS_PER_AXIS * CELLS_PER_AXIS
                    + (Math.floorMod(z, SECTION) >> 2) * CELLS_PER_AXIS + (Math.floorMod(x, SECTION) >> 2);
            int entry = (int) ((data[cell / perLong] >>> ((cell % perLong) * bits)) & ((1L << bits) - 1));
            return palette.getString(entry).orElse("<none>");
        }
    }
}
