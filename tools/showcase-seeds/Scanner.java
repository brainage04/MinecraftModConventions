import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds showcase sites. The coarse pass samples Minecraft's biome source on a {@link #STEP}-block grid at six heights
 * and scores every grid cell as a cache centre with summed-area tables. The fine pass samples true surface heights
 * and surface biomes around the best centres.
 */
final class Scanner {
    static final int STEP = 32;
    static final int HALF = 3072;
    static final int CELLS = 2 * HALF / STEP;
    static final int RADIUS_CHUNKS = 64;
    static final int RADIUS_BLOCKS = RADIUS_CHUNKS * 16;
    static final int RADIUS_CELLS = RADIUS_BLOCKS / STEP;
    private static final int[] LAYER_Y = {63, 72, 100, 140, 190, 40};
    private static final int SEA = 0;
    private static final int LOW = 1;
    private static final int MID = 2;
    private static final int HIGH = 3;
    private static final int PEAK = 4;
    private static final int UNDER = 5;
    private static final int[] ABOVE_GROUND = {LOW, MID, HIGH, PEAK};
    private static final int[] MID_UP = {LOW, MID, HIGH, PEAK};
    private static final int MAX_SQUARE_CELLS = 24;
    private static final int KEEP_PER_ARCHETYPE = 3;

    static final String FROZEN = "frozen";
    static final String CLEARING = "clearing";
    static final String CLIFFS = "cliffs";
    static final String MEADOW_COAST = "meadow-coast";
    static final List<String> ARCHETYPES = List.of(FROZEN, CLEARING, CLIFFS, MEADOW_COAST);

    private static final Set<String> FROZEN_OCEANS = Set.of("frozen_ocean", "deep_frozen_ocean");
    private static final Set<String> LAWN = Set.of("plains", "sunflower_plains");
    private static final Set<String> DRAMA = Set.of("cherry_grove", "jagged_peaks", "meadow", "river");
    private static final Set<String> PEAKS = Set.of("jagged_peaks", "frozen_peaks", "stony_peaks", "snowy_slopes", "grove");
    private static final Set<String> EXPOSED_ROCK = Set.of("windswept_hills", "windswept_gravelly_hills",
            "windswept_forest", "stony_peaks", "jagged_peaks", "frozen_peaks", "snowy_slopes", "badlands",
            "eroded_badlands", "wooded_badlands", "stony_shore");
    private static final Set<String> OCEANS = Set.of("ocean", "deep_ocean", "cold_ocean", "deep_cold_ocean",
            "lukewarm_ocean", "deep_lukewarm_ocean", "warm_ocean", "beach");

    private Scanner() {
    }

    /** Coarse pass for one seed: the best few centres for each archetype. */
    static List<Candidate> scanSeed(long seed) {
        SeedSampler sampler = new SeedSampler(seed);
        short[][] layers = new short[LAYER_Y.length][CELLS * CELLS];
        for (int layer = 0; layer < LAYER_Y.length; layer++) {
            for (int j = 0; j < CELLS; j++) {
                for (int i = 0; i < CELLS; i++) {
                    layers[layer][j * CELLS + i] = sampler.biome(cellX(i), LAYER_Y[layer], cellX(j));
                }
            }
        }
        List<Candidate> all = new ArrayList<>();
        all.addAll(top(frozen(seed, layers)));
        all.addAll(top(clearing(seed, layers)));
        all.addAll(top(cliffs(seed, layers)));
        all.addAll(top(meadowCoast(seed, layers)));
        return all;
    }

    private static int cellX(int index) {
        return -HALF + index * STEP;
    }

    private static List<Candidate> top(List<Candidate> found) {
        found.sort(Comparator.comparingDouble(Candidate::score).reversed());
        List<Candidate> kept = new ArrayList<>();
        for (Candidate candidate : found) {
            boolean apart = true;
            for (Candidate other : kept) {
                if (Math.abs(other.x() - candidate.x()) < RADIUS_BLOCKS && Math.abs(other.z() - candidate.z()) < RADIUS_BLOCKS) {
                    apart = false;
                    break;
                }
            }
            if (apart) {
                kept.add(candidate);
                if (kept.size() == KEEP_PER_ARCHETYPE) {
                    break;
                }
            }
        }
        return kept;
    }

    private static boolean[] mask(short[][] layers, int[] use, Set<String> names) {
        boolean[] member = new boolean[SeedSampler.biomeCount()];
        for (String name : names) {
            member[SeedSampler.id(name)] = true;
        }
        boolean[] mask = new boolean[CELLS * CELLS];
        for (int layer : use) {
            for (int cell = 0; cell < mask.length; cell++) {
                mask[cell] |= member[layers[layer][cell]];
            }
        }
        return mask;
    }

    private static int[] sat(boolean[] mask) {
        int[] table = new int[(CELLS + 1) * (CELLS + 1)];
        for (int j = 0; j < CELLS; j++) {
            int row = 0;
            for (int i = 0; i < CELLS; i++) {
                row += mask[j * CELLS + i] ? 1 : 0;
                table[(j + 1) * (CELLS + 1) + i + 1] = table[j * (CELLS + 1) + i + 1] + row;
            }
        }
        return table;
    }

    /** Cells of the table inside the half-open square [i0, i1) x [j0, j1). */
    private static int count(int[] table, int i0, int j0, int i1, int j1) {
        int stride = CELLS + 1;
        return table[j1 * stride + i1] - table[j0 * stride + i1] - table[j1 * stride + i0] + table[j0 * stride + i0];
    }

    /** Largest half-width in cells whose square around (i, j) holds at least {@code share} of the mask. */
    private static int largestSquare(int[] table, int i, int j, double share) {
        int best = 0;
        for (int half = 1; half <= MAX_SQUARE_CELLS; half++) {
            int cells = count(table, i - half, j - half, i + half, j + half);
            if (cells < share * (2 * half) * (2 * half)) {
                break;
            }
            best = half;
        }
        return best;
    }

    private static Map<String, Double> metrics(Object... pairs) {
        Map<String, Double> metrics = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            metrics.put((String) pairs[index], ((Number) pairs[index + 1]).doubleValue());
        }
        return metrics;
    }

    private static Candidate candidate(String archetype, long seed, int i, int j, double score, Map<String, Double> metrics) {
        return new Candidate(archetype, seed, cellX(i), cellX(j), score, false, metrics);
    }

    private static List<Candidate> frozen(long seed, short[][] layers) {
        int[] frozen = sat(mask(layers, new int[] {SEA}, FROZEN_OCEANS));
        List<Candidate> found = new ArrayList<>();
        for (int j = RADIUS_CELLS; j < CELLS - RADIUS_CELLS; j++) {
            for (int i = RADIUS_CELLS; i < CELLS - RADIUS_CELLS; i++) {
                int half = largestSquare(frozen, i, j, 0.99);
                if (half >= 6) {
                    double window = count(frozen, i - RADIUS_CELLS, j - RADIUS_CELLS, i + RADIUS_CELLS, j + RADIUS_CELLS)
                            / (4.0 * RADIUS_CELLS * RADIUS_CELLS);
                    found.add(candidate(FROZEN, seed, i, j, half + window,
                            metrics("frozenSquareHalfBlocks", half * STEP, "frozenShareOfR64", window)));
                }
            }
        }
        return found;
    }

    private static List<Candidate> clearing(long seed, short[][] layers) {
        int[] lawn = sat(mask(layers, new int[] {LOW}, LAWN));
        Map<String, int[]> drama = new LinkedHashMap<>();
        for (String name : DRAMA) {
            drama.put(name, sat(mask(layers, new int[] {SEA, LOW, MID, HIGH, PEAK}, Set.of(name))));
        }
        List<Candidate> found = new ArrayList<>();
        for (int j = RADIUS_CELLS; j < CELLS - RADIUS_CELLS; j++) {
            for (int i = RADIUS_CELLS; i < CELLS - RADIUS_CELLS; i++) {
                int half = largestSquare(lawn, i, j, 0.97);
                if (half < 3) {
                    continue;
                }
                int present = 0;
                for (int[] table : drama.values()) {
                    if (count(table, i - RADIUS_CELLS, j - RADIUS_CELLS, i + RADIUS_CELLS, j + RADIUS_CELLS) >= 4) {
                        present++;
                    }
                }
                if (present >= 3) {
                    found.add(candidate(CLEARING, seed, i, j, present * 100 + half,
                            metrics("lawnSquareHalfBlocks", half * STEP, "dramaticBiomesPresent", present)));
                }
            }
        }
        return found;
    }

    private static List<Candidate> cliffs(long seed, short[][] layers) {
        int near = 8;
        int[] rock = sat(mask(layers, ABOVE_GROUND, EXPOSED_ROCK));
        int[] lush = sat(mask(layers, new int[] {UNDER}, Set.of("lush_caves")));
        List<Candidate> found = new ArrayList<>();
        for (int j = RADIUS_CELLS; j < CELLS - RADIUS_CELLS; j++) {
            for (int i = RADIUS_CELLS; i < CELLS - RADIUS_CELLS; i++) {
                int rockCells = count(rock, i - near, j - near, i + near, j + near);
                int lushCells = count(lush, i - near, j - near, i + near, j + near);
                double area = 4.0 * near * near;
                if (rockCells >= 0.4 * area && lushCells >= 0.15 * area) {
                    found.add(candidate(CLIFFS, seed, i, j, rockCells / area + lushCells / area,
                            metrics("exposedRockShareR256", rockCells / area, "lushCavesShareR256", lushCells / area)));
                }
            }
        }
        return found;
    }

    private static List<Candidate> meadowCoast(long seed, short[][] layers) {
        int near = 8;
        int far = 24;
        int[] meadow = sat(mask(layers, MID_UP, Set.of("meadow")));
        int[] peaks = sat(mask(layers, new int[] {HIGH, PEAK}, PEAKS));
        int[] sea = sat(mask(layers, new int[] {SEA}, OCEANS));
        List<Candidate> found = new ArrayList<>();
        for (int j = far; j < CELLS - far; j++) {
            for (int i = far; i < CELLS - far; i++) {
                double meadowShare = count(meadow, i - near, j - near, i + near, j + near) / (4.0 * near * near);
                if (meadowShare < 0.4) {
                    continue;
                }
                double area = 4.0 * far * far;
                double seaShare = count(sea, i - far, j - far, i + far, j + far) / area;
                double peakShare = count(peaks, i - far, j - far, i + far, j + far) / area;
                if (seaShare >= 0.1 && peakShare >= 0.05) {
                    found.add(candidate(MEADOW_COAST, seed, i, j, meadowShare + Math.min(seaShare, 0.3) + Math.min(peakShare, 0.3),
                            metrics("meadowShareR256", meadowShare, "seaShareR768", seaShare, "peakShareR768", peakShare)));
                }
            }
        }
        return found;
    }

    /** Share of the sea surface that freezes, around a frozen-ocean candidate, on an 8-block grid. */
    static Candidate iceRank(Candidate coarse) {
        SeedSampler sampler = new SeedSampler(coarse.seed());
        int arena = 384;
        int ice = 0;
        int total = 0;
        for (int dz = -arena; dz <= arena; dz += 8) {
            for (int dx = -arena; dx <= arena; dx += 8) {
                ice += sampler.iceTop(coarse.x() + dx, coarse.z() + dz) ? 1 : 0;
                total++;
            }
        }
        int region = 0;
        int regionTotal = 0;
        for (int dz = -RADIUS_BLOCKS; dz <= RADIUS_BLOCKS; dz += 16) {
            for (int dx = -RADIUS_BLOCKS; dx <= RADIUS_BLOCKS; dx += 16) {
                region += sampler.iceTop(coarse.x() + dx, coarse.z() + dz) ? 1 : 0;
                regionTotal++;
            }
        }
        return finish(coarse, coarse.passed(), metrics("arenaIceTopShare", ice / (double) total, "r64IceTopShare", region / (double) regionTotal));
    }

    /** Fine pass: true surface heights and surface biomes around a coarse candidate. */
    static Candidate refine(Candidate coarse) {
        SeedSampler sampler = new SeedSampler(coarse.seed());
        return switch (coarse.archetype()) {
            case FROZEN -> refineFrozen(coarse, sampler);
            case CLEARING -> refineClearing(coarse, sampler);
            case CLIFFS -> refineCliffs(coarse, sampler);
            case MEADOW_COAST -> refineMeadowCoast(coarse, sampler);
            default -> throw new IllegalArgumentException("Unknown archetype " + coarse.archetype());
        };
    }

    private static Candidate finish(Candidate coarse, boolean passed, Map<String, Double> fine) {
        Map<String, Double> all = new LinkedHashMap<>(coarse.metrics());
        all.putAll(fine);
        return new Candidate(coarse.archetype(), coarse.seed(), coarse.x(), coarse.z(), coarse.score(), passed, all);
    }

    private static boolean in(SeedSampler sampler, short biome, Set<String> names) {
        return names.contains(SeedSampler.name(biome));
    }

    private static Candidate refineFrozen(Candidate c, SeedSampler sampler) {
        int arena = 384;
        int frozen = 0;
        int open = 0;
        int total = 0;
        for (int dz = -arena; dz <= arena; dz += 16) {
            for (int dx = -arena; dx <= arena; dx += 16) {
                int x = c.x() + dx;
                int z = c.z() + dz;
                int surface = sampler.surface(x, z);
                frozen += in(sampler, sampler.surfaceBiome(x, z), FROZEN_OCEANS) ? 1 : 0;
                open += surface <= 64 ? 1 : 0;
                total++;
            }
        }
        double frozenShare = frozen / (double) total;
        double openShare = open / (double) total;
        return finish(c, frozenShare >= 0.99 && openShare >= 0.99,
                metrics("arenaHalfBlocks", arena, "arenaFrozenSurfaceShare", frozenShare, "arenaOpenWaterShare", openShare));
    }

    private static Candidate refineClearing(Candidate c, SeedSampler sampler) {
        int minDisc = Integer.MAX_VALUE;
        int maxDisc = Integer.MIN_VALUE;
        int lawnDisc = 0;
        int totalDisc = 0;
        for (int dz = -96; dz <= 96; dz += 8) {
            for (int dx = -96; dx <= 96; dx += 8) {
                if (dx * dx + dz * dz > 96 * 96) {
                    continue;
                }
                int surface = sampler.surface(c.x() + dx, c.z() + dz);
                minDisc = Math.min(minDisc, surface);
                maxDisc = Math.max(maxDisc, surface);
                lawnDisc += in(sampler, sampler.surfaceBiome(c.x() + dx, c.z() + dz), LAWN) ? 1 : 0;
                totalDisc++;
            }
        }
        int minSquare = Integer.MAX_VALUE;
        int maxSquare = Integer.MIN_VALUE;
        int lawnSquare = 0;
        int totalSquare = 0;
        for (int dz = -192; dz <= 192; dz += 16) {
            for (int dx = -192; dx <= 192; dx += 16) {
                int surface = sampler.surface(c.x() + dx, c.z() + dz);
                minSquare = Math.min(minSquare, surface);
                maxSquare = Math.max(maxSquare, surface);
                lawnSquare += in(sampler, sampler.surfaceBiome(c.x() + dx, c.z() + dz), LAWN) ? 1 : 0;
                totalSquare++;
            }
        }
        int minRegion = Integer.MAX_VALUE;
        int maxRegion = Integer.MIN_VALUE;
        for (int dz = -RADIUS_BLOCKS; dz <= RADIUS_BLOCKS; dz += 64) {
            for (int dx = -RADIUS_BLOCKS; dx <= RADIUS_BLOCKS; dx += 64) {
                int surface = sampler.surface(c.x() + dx, c.z() + dz);
                minRegion = Math.min(minRegion, surface);
                maxRegion = Math.max(maxRegion, surface);
            }
        }
        double lawnShareDisc = lawnDisc / (double) totalDisc;
        double lawnShareSquare = lawnSquare / (double) totalSquare;
        int reliefDisc = maxDisc - minDisc;
        int reliefSquare = maxSquare - minSquare;
        int reliefRegion = maxRegion - minRegion;
        boolean passed = lawnShareDisc >= 0.99 && lawnShareSquare >= 0.97 && reliefDisc <= 4 && reliefSquare <= 8
                && reliefRegion >= 80;
        return finish(c, passed, metrics("discLawnShareR96", lawnShareDisc, "discReliefR96", reliefDisc,
                "squareLawnShareR192", lawnShareSquare, "squareReliefR192", reliefSquare, "reliefR1024", reliefRegion));
    }

    private static Candidate refineCliffs(Candidate c, SeedSampler sampler) {
        int half = 512;
        int side = 2 * half / STEP + 1;
        int[][] height = new int[side][side];
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        int rock = 0;
        for (int j = 0; j < side; j++) {
            for (int i = 0; i < side; i++) {
                int x = c.x() - half + i * STEP;
                int z = c.z() - half + j * STEP;
                height[j][i] = sampler.surface(x, z);
                min = Math.min(min, height[j][i]);
                max = Math.max(max, height[j][i]);
                rock += in(sampler, sampler.surfaceBiome(x, z), EXPOSED_ROCK) ? 1 : 0;
            }
        }
        List<Integer> steps = new ArrayList<>();
        for (int j = 0; j < side; j++) {
            for (int i = 0; i + 1 < side; i++) {
                steps.add(Math.abs(height[j][i + 1] - height[j][i]));
            }
        }
        steps.sort(Comparator.naturalOrder());
        int slopeP90 = steps.get((int) (steps.size() * 0.9));
        int lush = 0;
        int lushTotal = 0;
        for (int dz = -256; dz <= 256; dz += STEP) {
            for (int dx = -256; dx <= 256; dx += STEP) {
                lush += SeedSampler.name(sampler.biome(c.x() + dx, 40, c.z() + dz)).equals("lush_caves") ? 1 : 0;
                lushTotal++;
            }
        }
        double rockShare = rock / (double) (side * side);
        double lushShare = lush / (double) lushTotal;
        int relief = max - min;
        return finish(c, relief >= 60 && slopeP90 >= 8 && rockShare >= 0.4 && lushShare >= 0.15,
                metrics("reliefR512", relief, "slopeP90Per32Blocks", slopeP90, "surfaceRockShareR512", rockShare,
                        "lushCavesAtY40ShareR256", lushShare));
    }

    private static Candidate refineMeadowCoast(Candidate c, SeedSampler sampler) {
        int half = 768;
        int centerHeight = sampler.surface(c.x(), c.z());
        int meadow = 0;
        int meadowTotal = 0;
        int sea = 0;
        int peak = 0;
        int total = 0;
        int highest = Integer.MIN_VALUE;
        for (int dz = -half; dz <= half; dz += STEP) {
            for (int dx = -half; dx <= half; dx += STEP) {
                int x = c.x() + dx;
                int z = c.z() + dz;
                int surface = sampler.surface(x, z);
                short biome = sampler.surfaceBiome(x, z);
                total++;
                sea += surface <= 64 ? 1 : 0;
                peak += in(sampler, biome, PEAKS) ? 1 : 0;
                highest = Math.max(highest, surface);
                if (Math.abs(dx) <= 256 && Math.abs(dz) <= 256) {
                    meadowTotal++;
                    meadow += SeedSampler.name(biome).equals("meadow") ? 1 : 0;
                }
            }
        }
        double meadowShare = meadow / (double) meadowTotal;
        double seaShare = sea / (double) total;
        double peakShare = peak / (double) total;
        int rise = highest - centerHeight;
        return finish(c, meadowShare >= 0.4 && seaShare >= 0.1 && peakShare >= 0.05 && rise >= 70,
                metrics("surfaceMeadowShareR256", meadowShare, "openWaterShareR768", seaShare,
                        "peakSurfaceShareR768", peakShare, "riseAboveCentre", rise, "centreHeight", centerHeight));
    }
}
