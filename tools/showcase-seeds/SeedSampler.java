import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

/** Minecraft's own overworld biome source and noise router for one world seed, read straight from the server jar. */
final class SeedSampler {
    static final int MIN_Y = -64;
    static final int WORLD_HEIGHT = 384;
    static final int SEA_LEVEL_Y = 63;
    private static final Holder<NoiseGeneratorSettings> SETTINGS;
    @SuppressWarnings("rawtypes")
    private static final HolderGetter NOISES;
    private static final MultiNoiseBiomeSource SOURCE;
    private static final NoiseBasedChunkGenerator GENERATOR;
    private static final LevelHeightAccessor HEIGHT = LevelHeightAccessor.create(MIN_Y, WORLD_HEIGHT);
    private static final Map<Holder<Biome>, Short> ID_OF = new IdentityHashMap<>();
    private static final String[] NAMES;

    static {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        HolderLookup.Provider lookup = VanillaRegistries.createWorldLookup();
        SETTINGS = lookup.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD);
        NOISES = lookup.lookupOrThrow(Registries.NOISE);
        Holder<MultiNoiseBiomeSourceParameterList> preset = lookup
                .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
        SOURCE = MultiNoiseBiomeSource.createFromPreset(preset);
        GENERATOR = new NoiseBasedChunkGenerator(SOURCE, SETTINGS);
        List<Holder<Biome>> biomes = new ArrayList<>(SOURCE.possibleBiomes());
        biomes.sort(Comparator.comparing(SeedSampler::pathOf));
        NAMES = new String[biomes.size()];
        for (int index = 0; index < biomes.size(); index++) {
            ID_OF.put(biomes.get(index), (short) index);
            NAMES[index] = pathOf(biomes.get(index));
        }
    }

    private final RandomState state;
    private final BiomeResolver resolver;

    @SuppressWarnings("unchecked")
    SeedSampler(long seed) {
        this.state = RandomState.create(NOISES, seed, SETTINGS.value());
        this.resolver = SOURCE.createUncachedResolver(state);
    }

    private static String pathOf(Holder<Biome> biome) {
        return biome.unwrapKey().orElseThrow().identifier().getPath();
    }

    static int biomeCount() {
        return NAMES.length;
    }

    static String name(short id) {
        return NAMES[id];
    }

    static short id(String name) {
        for (int index = 0; index < NAMES.length; index++) {
            if (NAMES[index].equals(name)) {
                return (short) index;
            }
        }
        throw new IllegalArgumentException("Unknown overworld biome \"" + name + "\"");
    }

    short biome(int x, int y, int z) {
        return ID_OF.get(resolver.getNoiseBiome(x >> 2, y >> 2, z >> 2));
    }

    /** First free block above the terrain, water counted as ground (WORLD_SURFACE_WG). */
    int surface(int x, int z) {
        return GENERATOR.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, HEIGHT, state);
    }

    /** The biome of the topmost block of the column. */
    short surfaceBiome(int x, int z) {
        return biome(x, Math.max(MIN_Y, surface(x, z) - 1), z);
    }

    /**
     * True where the sea surface of a frozen ocean freezes: the surface biome is a frozen ocean and
     * {@code Biome#coldEnoughToSnow} holds at the top water block. The frozen-ocean temperature noise is a fixed
     * noise of the coordinates, so the pattern of ice and open water does not depend on the world seed.
     */
    boolean iceTop(int x, int z) {
        Holder<Biome> biome = resolver.getNoiseBiome(x >> 2, SEA_LEVEL_Y >> 2, z >> 2);
        short id = ID_OF.get(biome);
        String name = NAMES[id];
        return (name.equals("frozen_ocean") || name.equals("deep_frozen_ocean"))
                && biome.value().coldEnoughToSnow(new BlockPos(x, SEA_LEVEL_Y - 1, z), SEA_LEVEL_Y + 1);
    }
}
