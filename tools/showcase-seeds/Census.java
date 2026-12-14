import com.google.gson.GsonBuilder;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

/** Counts what a pre-generated cache really contains, by reading its region files, so no archetype is claimed on biome data alone. */
final class Census {
    private static final byte AIR = 0;
    private static final byte WATER = 1;
    private static final byte LAVA = 2;
    private static final byte ORE = 3;
    private static final byte LOG = 4;
    private static final byte LEAVES = 5;
    private static final byte ICE = 6;
    private static final byte SNOW = 7;
    private static final byte LUSH = 8;
    private static final byte SOLID = 9;
    private static final int SECTION = 16;
    private static final int HEIGHTMAP_BITS = 9;
    private static final int ORE_WINDOW_BELOW_SURFACE = 24;
    private static final int LUSH_WINDOW_BELOW_SURFACE = 20;
    private static final int SEA_LEVEL_TOP = 64;
    private static final int FLAT_CHUNK_RELIEF = 3;
    private static final int ROLLING_CHUNK_RELIEF = 8;
    private static final int NEAR_CENTRE_CHUNKS = 12;

    private static final class Chunk {
        boolean present;
        boolean full;
        int minSurface = Integer.MAX_VALUE;
        int maxSurface = Integer.MIN_VALUE;
        int logs;
        int leaves;
        int iceTop;
        int waterTop;
        int surfaceAboveSea;
        int ores;
        int exposedOres;
        int lushNearSurface;
        final Map<String, Integer> oreNames = new TreeMap<>();
        final Map<String, Integer> topBlocks = new TreeMap<>();
        final Map<String, Integer> counted = new TreeMap<>();
        final Map<String, Integer> structureStarts = new TreeMap<>();
    }

    private static final Map<String, Byte> CLASS_OF = new ConcurrentHashMap<>();

    private static byte classify(String id) {
        return CLASS_OF.computeIfAbsent(id, name -> {
            String path = name.substring(name.indexOf(':') + 1);
            if (path.equals("air") || path.equals("cave_air") || path.equals("void_air")) {
                return AIR;
            }
            if (path.equals("water") || path.equals("bubble_column") || path.equals("kelp") || path.equals("kelp_plant")
                    || path.equals("seagrass") || path.equals("tall_seagrass")) {
                return WATER;
            }
            if (path.equals("lava")) {
                return LAVA;
            }
            if (path.endsWith("_ore")) {
                return ORE;
            }
            if (path.endsWith("_log") || path.endsWith("_wood") || path.endsWith("_stem") || path.equals("mangrove_roots")) {
                return LOG;
            }
            if (path.endsWith("_leaves") || path.equals("nether_wart_block") || path.equals("warped_wart_block")
                    || path.equals("shroomlight")) {
                return LEAVES;
            }
            if (path.equals("ice") || path.equals("packed_ice") || path.equals("blue_ice") || path.equals("frosted_ice")) {
                return ICE;
            }
            if (path.equals("snow") || path.equals("snow_block") || path.equals("powder_snow")) {
                return SNOW;
            }
            if (path.equals("moss_block") || path.equals("moss_carpet") || path.contains("azalea") || path.equals("cave_vines")
                    || path.equals("cave_vines_plant") || path.equals("spore_blossom") || path.equals("big_dripleaf")
                    || path.equals("big_dripleaf_stem") || path.equals("small_dripleaf") || path.equals("glow_lichen")) {
                return LUSH;
            }
            return SOLID;
        });
    }

    /** Reads every region file of one dimension and returns the census as a JSON-ready map. */
    static Map<String, Object> run(Path dimensionDir, int centerChunkX, int centerChunkZ, int radius) throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        int side = 2 * radius + 1;
        Chunk[] chunks = new Chunk[side * side];
        int minChunkX = centerChunkX - radius;
        int minChunkZ = centerChunkZ - radius;
        List<int[]> regions = new ArrayList<>();
        for (int rx = Math.floorDiv(minChunkX, 32); rx <= Math.floorDiv(minChunkX + side - 1, 32); rx++) {
            for (int rz = Math.floorDiv(minChunkZ, 32); rz <= Math.floorDiv(minChunkZ + side - 1, 32); rz++) {
                regions.add(new int[] {rx, rz});
            }
        }
        Path regionDir = dimensionDir.resolve("region");
        regions.parallelStream().forEach(region -> {
            Path file = regionDir.resolve("r." + region[0] + "." + region[1] + ".mca");
            if (!Files.exists(file)) {
                return;
            }
            try (RegionFile regionFile = new RegionFile(new RegionStorageInfo("census", Level.OVERWORLD, "chunk"), file, regionDir, false)) {
                for (int dz = 0; dz < 32; dz++) {
                    for (int dx = 0; dx < 32; dx++) {
                        int chunkX = region[0] * 32 + dx;
                        int chunkZ = region[1] * 32 + dz;
                        int column = chunkX - minChunkX;
                        int row = chunkZ - minChunkZ;
                        if (column < 0 || row < 0 || column >= side || row >= side) {
                            continue;
                        }
                        ChunkPos pos = new ChunkPos(chunkX, chunkZ);
                        if (!regionFile.hasChunk(pos)) {
                            continue;
                        }
                        try (DataInputStream in = regionFile.getChunkDataInputStream(pos)) {
                            chunks[row * side + column] = read(NbtIo.read(in));
                        }
                    }
                }
            } catch (IOException exception) {
                throw new IllegalStateException("Cannot read " + file, exception);
            }
        });

        int present = 0;
        int full = 0;
        Map<String, Long> totals = new TreeMap<>();
        Map<String, Long> oreTotals = new TreeMap<>();
        Map<String, Long> topTotals = new TreeMap<>();
        Map<String, Long> startTotals = new TreeMap<>();
        long ores = 0;
        long exposedOres = 0;
        long lushNear = 0;
        for (Chunk chunk : chunks) {
            if (chunk == null) {
                continue;
            }
            present++;
            full += chunk.full ? 1 : 0;
            chunk.structureStarts.forEach((name, value) -> startTotals.merge(name, (long) value, Long::sum));
            ores += chunk.ores;
            exposedOres += chunk.exposedOres;
            lushNear += chunk.lushNearSurface;
            chunk.counted.forEach((name, value) -> totals.merge(name, (long) value, Long::sum));
            chunk.oreNames.forEach((name, value) -> oreTotals.merge(name, (long) value, Long::sum));
            chunk.topBlocks.forEach((name, value) -> topTotals.merge(name, (long) value, Long::sum));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("radiusChunks", radius);
        result.put("expectedChunks", side * side);
        result.put("chunksPresent", present);
        result.put("chunksFullStatus", full);
        result.put("oreBlocks", ores);
        result.put("oreBlocksNextToAirWithin24OfSurface", exposedOres);
        result.put("lushBlocksWithin20OfSurface", lushNear);
        result.put("oreByName", oreTotals);
        result.put("structureStartsByType", startTotals);
        result.put("largestFlatOpenSeaSquare", largestSquare(chunks, side, minChunkX, minChunkZ, chunk ->
                chunk.full && chunk.iceTop + chunk.waterTop >= 0.99 * SECTION * SECTION && chunk.surfaceAboveSea == 0));
        long iceColumns = 0;
        long waterColumns = 0;
        for (Chunk chunk : chunks) {
            if (chunk != null) {
                iceColumns += chunk.iceTop;
                waterColumns += chunk.waterTop;
            }
        }
        result.put("iceTopColumns", iceColumns);
        result.put("waterTopColumns", waterColumns);
        result.put("topBlockByColumn", top(topTotals, 12));
        result.put("blockClassTotals", totals);
        result.put("largestTreeFreeFlatDrySquare", largestSquare(chunks, side, minChunkX, minChunkZ, chunk ->
                chunk.full && chunk.logs == 0 && chunk.leaves == 0 && chunk.waterTop == 0
                        && chunk.maxSurface - chunk.minSurface <= FLAT_CHUNK_RELIEF));
        result.put("largestTreeFreeDrySquare", largestSquare(chunks, side, minChunkX, minChunkZ, chunk ->
                chunk.full && chunk.logs == 0 && chunk.leaves == 0 && chunk.waterTop == 0));
        result.put("largestTreeFreeRollingDrySquare", largestSquare(chunks, side, minChunkX, minChunkZ, chunk ->
                chunk.full && chunk.logs == 0 && chunk.leaves == 0 && chunk.waterTop == 0
                        && chunk.maxSurface - chunk.minSurface <= ROLLING_CHUNK_RELIEF));
        int near = 0;
        int treeFreeNear = 0;
        for (int row = radius - NEAR_CENTRE_CHUNKS; row <= radius + NEAR_CENTRE_CHUNKS; row++) {
            for (int column = radius - NEAR_CENTRE_CHUNKS; column <= radius + NEAR_CENTRE_CHUNKS; column++) {
                Chunk chunk = chunks[row * side + column];
                near++;
                treeFreeNear += chunk != null && chunk.logs == 0 && chunk.leaves == 0 ? 1 : 0;
            }
        }
        result.put("treeFreeChunkShareWithin12OfCentre", treeFreeNear / (double) near);
        result.put("largestFlatIceSquare", largestSquare(chunks, side, minChunkX, minChunkZ, chunk ->
                chunk.full && chunk.iceTop >= 0.99 * SECTION * SECTION && chunk.surfaceAboveSea == 0));
        return result;
    }

    private static Map<String, Long> top(Map<String, Long> values, int limit) {
        Map<String, Long> sorted = new LinkedHashMap<>();
        values.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(limit)
                .forEach(entry -> sorted.put(entry.getKey(), entry.getValue()));
        return sorted;
    }

    private interface ChunkTest {
        boolean test(Chunk chunk);
    }

    /** Largest square of whole chunks that all pass the test, as centre block position and half-width in blocks. */
    private static Map<String, Integer> largestSquare(Chunk[] chunks, int side, int minChunkX, int minChunkZ, ChunkTest test) {
        int[][] best = new int[side][side];
        int bestSize = 0;
        int bestRow = 0;
        int bestColumn = 0;
        for (int row = 0; row < side; row++) {
            for (int column = 0; column < side; column++) {
                Chunk chunk = chunks[row * side + column];
                if (chunk == null || !test.test(chunk)) {
                    continue;
                }
                best[row][column] = row == 0 || column == 0 ? 1
                        : 1 + Math.min(best[row - 1][column], Math.min(best[row][column - 1], best[row - 1][column - 1]));
                if (best[row][column] > bestSize) {
                    bestSize = best[row][column];
                    bestRow = row;
                    bestColumn = column;
                }
            }
        }
        Map<String, Integer> square = new LinkedHashMap<>();
        int firstColumn = bestColumn - bestSize + 1;
        int firstRow = bestRow - bestSize + 1;
        square.put("halfWidthBlocks", bestSize * SECTION / 2);
        square.put("centreX", (minChunkX + firstColumn) * SECTION + bestSize * SECTION / 2);
        square.put("centreZ", (minChunkZ + firstRow) * SECTION + bestSize * SECTION / 2);
        return square;
    }

    private static Chunk read(CompoundTag tag) {
        Chunk chunk = new Chunk();
        chunk.present = true;
        chunk.full = tag.getStringOr("Status", "").equals("minecraft:full");
        int minSection = tag.getIntOr("yPos", -4);
        CompoundTag starts = tag.getCompoundOrEmpty("structures").getCompoundOrEmpty("starts");
        for (String key : starts.keySet()) {
            if (!starts.getCompoundOrEmpty(key).getStringOr("id", "INVALID").equals("INVALID")) {
                chunk.structureStarts.merge(key, 1, Integer::sum);
            }
        }
        int minY = minSection * SECTION;
        ListTag sections = tag.getListOrEmpty("sections");
        int height = sections.size() * SECTION;
        byte[] classes = new byte[height * SECTION * SECTION];
        String[] topName = new String[SECTION * SECTION];
        for (int index = 0; index < sections.size(); index++) {
            CompoundTag section = sections.getCompoundOrEmpty(index);
            int baseY = (section.getIntOr("Y", minSection + index) - minSection) * SECTION;
            CompoundTag states = section.getCompoundOrEmpty("block_states");
            ListTag palette = states.getListOrEmpty("palette");
            if (palette.isEmpty() || baseY < 0 || baseY + SECTION > height) {
                continue;
            }
            String[] names = new String[palette.size()];
            byte[] paletteClass = new byte[palette.size()];
            for (int entry = 0; entry < names.length; entry++) {
                Tag element = palette.get(entry);
                names[entry] = element instanceof CompoundTag compound ? compound.getStringOr("Name", compound.getStringOr("id", "minecraft:air"))
                        : element.asString().orElse("minecraft:air");
                paletteClass[entry] = classify(names[entry]);
            }
            long[] data = states.getLongArray("data").orElse(null);
            int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(names.length - 1));
            int perLong = 64 / bits;
            long mask = (1L << bits) - 1;
            for (int cell = 0; cell < SECTION * SECTION * SECTION; cell++) {
                int entry = 0;
                if (data != null) {
                    entry = (int) ((data[cell / perLong] >>> ((cell % perLong) * bits)) & mask);
                }
                int y = cell >> 8;
                int z = (cell >> 4) & 15;
                int x = cell & 15;
                classes[((baseY + y) * SECTION + z) * SECTION + x] = paletteClass[entry];
                if (paletteClass[entry] == ORE) {
                    chunk.ores++;
                    chunk.oreNames.merge(names[entry].substring(names[entry].indexOf(':') + 1), 1, Integer::sum);
                }
                String counted = switch (paletteClass[entry]) {
                    case LOG -> "logs";
                    case LEAVES -> "leaves";
                    case ICE -> names[entry].substring(names[entry].indexOf(':') + 1);
                    case SNOW -> "snow";
                    default -> null;
                };
                if (counted != null) {
                    chunk.counted.merge(counted, 1, Integer::sum);
                }
                if (paletteClass[entry] == LOG) {
                    chunk.logs++;
                } else if (paletteClass[entry] == LEAVES) {
                    chunk.leaves++;
                }
                if (paletteClass[entry] != AIR) {
                    topName[z * SECTION + x] = names[entry];
                }
            }
        }
        long[] surfaceData = tag.getCompoundOrEmpty("Heightmaps").getLongArray("WORLD_SURFACE").orElse(null);
        for (int z = 0; z < SECTION; z++) {
            for (int x = 0; x < SECTION; x++) {
                int surface = surfaceData == null ? minY : minY + unpack(surfaceData, z * SECTION + x);
                int topIndex = Math.max(0, Math.min(height - 1, surface - 1 - minY));
                byte top = classes[(topIndex * SECTION + z) * SECTION + x];
                chunk.minSurface = Math.min(chunk.minSurface, surface);
                chunk.maxSurface = Math.max(chunk.maxSurface, surface);
                chunk.iceTop += top == ICE ? 1 : 0;
                chunk.waterTop += top == WATER ? 1 : 0;
                chunk.surfaceAboveSea += surface > SEA_LEVEL_TOP ? 1 : 0;
                chunk.topBlocks.merge(topName[z * SECTION + x] == null ? "none" : topName[z * SECTION + x], 1, Integer::sum);
                for (int y = Math.max(1, surface - minY - ORE_WINDOW_BELOW_SURFACE); y < Math.min(height - 1, surface - minY + 1); y++) {
                    byte block = classes[(y * SECTION + z) * SECTION + x];
                    if (block == ORE && touchesAir(classes, x, y, z)) {
                        chunk.exposedOres++;
                    } else if (block == LUSH && y >= surface - minY - LUSH_WINDOW_BELOW_SURFACE) {
                        chunk.lushNearSurface++;
                    }
                }
            }
        }
        return chunk;
    }

    private static boolean touchesAir(byte[] classes, int x, int y, int z) {
        return classes[((y + 1) * SECTION + z) * SECTION + x] == AIR || classes[((y - 1) * SECTION + z) * SECTION + x] == AIR
                || x > 0 && classes[(y * SECTION + z) * SECTION + x - 1] == AIR
                || x < SECTION - 1 && classes[(y * SECTION + z) * SECTION + x + 1] == AIR
                || z > 0 && classes[(y * SECTION + z - 1) * SECTION + x] == AIR
                || z < SECTION - 1 && classes[(y * SECTION + z + 1) * SECTION + x] == AIR;
    }

    private static int unpack(long[] data, int index) {
        int perLong = 64 / HEIGHTMAP_BITS;
        return (int) ((data[index / perLong] >>> ((index % perLong) * HEIGHTMAP_BITS)) & ((1L << HEIGHTMAP_BITS) - 1));
    }

    static String toJson(Map<String, Object> census) {
        return new GsonBuilder().setPrettyPrinting().create().toJson(census);
    }
}
