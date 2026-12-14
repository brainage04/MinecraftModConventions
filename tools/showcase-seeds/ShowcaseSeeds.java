import com.google.gson.Gson;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ForkJoinPool;
import java.util.stream.LongStream;

/** Command line entry: {@code scan}, {@code refine}, {@code pregen}, {@code census}. See README.md. */
public final class ShowcaseSeeds {
    private static final Gson GSON = new Gson();

    private ShowcaseSeeds() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            throw new IllegalArgumentException(usage());
        }
        switch (args[0]) {
            case "scan" -> scan(Long.parseLong(args[1]), Long.parseLong(args[2]), Path.of(args[3]), Integer.parseInt(args[4]));
            case "refine" -> refine(Path.of(args[1]), Path.of(args[2]), Integer.parseInt(args[3]));
            case "pregen" -> pregen(args);
            case "census" -> census(args);
            case "probe" -> probe(Long.parseLong(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]), Integer.parseInt(args[4]));
            case "points" -> points(Long.parseLong(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]), Integer.parseInt(args[4]));
            case "checkbiomes" -> {
                int[] result = BiomeCheck.run(Long.parseLong(args[1]), Path.of(args[2]), Integer.parseInt(args[3]), Integer.parseInt(args[4]), Integer.parseInt(args[5]));
                print(result[1] + " of " + result[0] + " sampled surface columns have the predicted biome");
            }
            case "biomemix" -> biomeMix(Long.parseLong(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]));
            case "icerank" -> iceRank(Path.of(args[1]), Path.of(args[2]));
            case "biome" -> biome(Long.parseLong(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]), Integer.parseInt(args[4]));
            default -> throw new IllegalArgumentException(usage());
        }
    }

    private static String usage() {
        return """
                scan <firstSeed> <endSeedExclusive> <out.jsonl> <threads>
                refine <in.jsonl> <out.jsonl> <perArchetype>
                pregen <cacheRoot> <archetype> <seed> <heapMegabytes> <provenance.json> <dimension:centerX:centerZ>...
                census <dimensionDir> <centerX> <centerZ>
                probe <seed> <centerX> <centerZ> <radiusChunks>   (generate a small overworld area in a temporary server and print its census)
                points <seed> <centerX> <centerZ> <count>   (prints "x y z biome" for random surface columns within 64 chunks of the centre)
                checkbiomes <seed> <overworldDimensionDir> <centerX> <centerZ> <count>   (needs a writable copy of the dimension)
                biomemix <seed> <centerX> <centerZ>   (surface biome shares within 64 chunks of the centre, 32-block grid)
                icerank <in.jsonl> <out.jsonl>   (frozen candidates only: share of the sea surface that freezes)
                biome <seed> <x> <y> <z>""";
    }

    private static void scan(long first, long end, Path out, int threads) throws Exception {
        try (PrintWriter writer = new PrintWriter(Files.newBufferedWriter(out, StandardCharsets.UTF_8))) {
            ForkJoinPool pool = new ForkJoinPool(threads);
            long started = System.nanoTime();
            long[] done = {0};
            pool.submit(() -> LongStream.range(first, end).parallel().forEach(seed -> {
                List<Candidate> found = Scanner.scanSeed(seed);
                synchronized (writer) {
                    for (Candidate candidate : found) {
                        writer.println(GSON.toJson(candidate));
                    }
                    writer.flush();
                    done[0]++;
                    if (done[0] % 20 == 0) {
                        System.err.printf("%d/%d seeds, %.1f s%n", done[0], end - first, (System.nanoTime() - started) / 1e9);
                    }
                }
            })).get();
            pool.shutdown();
        }
    }

    private static void refine(Path in, Path out, int perArchetype) throws IOException {
        List<Candidate> coarse = new ArrayList<>();
        for (String line : Files.readAllLines(in)) {
            coarse.add(GSON.fromJson(line, Candidate.class));
        }
        List<Candidate> fine = new ArrayList<>();
        for (String archetype : Scanner.ARCHETYPES) {
            List<Candidate> best = coarse.stream().filter(candidate -> candidate.archetype().equals(archetype))
                    .sorted(Comparator.comparingDouble(Candidate::score).reversed()).limit(perArchetype).toList();
            fine.addAll(best.parallelStream().map(Scanner::refine).toList());
        }
        List<String> lines = new ArrayList<>();
        for (Candidate candidate : fine) {
            lines.add(GSON.toJson(candidate));
        }
        Files.write(out, lines);
    }

    private static void pregen(String[] args) throws Exception {
        List<CacheBuilder.Area> areas = new ArrayList<>();
        for (int index = 6; index < args.length; index++) {
            String[] part = args[index].split(":");
            areas.add(new CacheBuilder.Area(part[0] + ":" + part[1], Integer.parseInt(part[2]), Integer.parseInt(part[3])));
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> provenance = GSON.fromJson(Files.readString(Path.of(args[5])), Map.class);
        Path built = CacheBuilder.build(Path.of(args[1]), args[2], Long.parseLong(args[3]), areas, Integer.parseInt(args[4]),
                System.getProperty("java.class.path"), provenance);
        print(built.toString());
    }

    private static void census(String[] args) throws IOException {
        int centerX = Integer.parseInt(args[2]);
        int centerZ = Integer.parseInt(args[3]);
        print(Census.toJson(Census.run(Path.of(args[1]), Math.floorDiv(centerX, 16), Math.floorDiv(centerZ, 16), Scanner.RADIUS_CHUNKS)));
    }

    private static void biome(long seed, int x, int y, int z) {
        print(SeedSampler.name(new SeedSampler(seed).biome(x, y, z)));
    }

    private static void iceRank(Path in, Path out) throws IOException {
        List<Candidate> frozen = new ArrayList<>();
        for (String line : Files.readAllLines(in)) {
            Candidate candidate = GSON.fromJson(line, Candidate.class);
            if (candidate.archetype().equals(Scanner.FROZEN)) {
                frozen.add(candidate);
            }
        }
        List<String> lines = new ArrayList<>();
        for (Candidate ranked : frozen.parallelStream().map(Scanner::iceRank).toList()) {
            lines.add(GSON.toJson(ranked));
        }
        Files.write(out, lines);
    }

    private static void probe(long seed, int centerX, int centerZ, int radius) throws Exception {
        Path directory = Files.createTempDirectory("showcase-probe");
        try (Pregen server = Pregen.start(directory.resolve("server"), System.getProperty("java.class.path"), seed, 3000)) {
            server.generate("minecraft:overworld", Math.floorDiv(centerX, 16), Math.floorDiv(centerZ, 16), radius);
        }
        Map<String, Object> census = Census.run(directory.resolve("server/world/dimensions/minecraft/overworld"),
                Math.floorDiv(centerX, 16), Math.floorDiv(centerZ, 16), radius);
        print(GSON.toJson(census));
        CacheBuilder.deleteTree(directory);
    }

    private static void points(long seed, int centerX, int centerZ, int count) {
        SeedSampler sampler = new SeedSampler(seed);
        java.util.SplittableRandom random = new java.util.SplittableRandom(seed);
        int reach = Scanner.RADIUS_BLOCKS - 16;
        for (int index = 0; index < count; index++) {
            int x = centerX + random.nextInt(-reach, reach + 1);
            int z = centerZ + random.nextInt(-reach, reach + 1);
            int y = sampler.surface(x, z) - 1;
            print(x + " " + y + " " + z + " minecraft:" + SeedSampler.name(sampler.biome(x, y, z)));
        }
    }

    private static void biomeMix(long seed, int centerX, int centerZ) {
        SeedSampler sampler = new SeedSampler(seed);
        Map<String, Integer> counts = new java.util.TreeMap<>();
        int total = 0;
        for (int dz = -Scanner.RADIUS_BLOCKS; dz <= Scanner.RADIUS_BLOCKS; dz += Scanner.STEP) {
            for (int dx = -Scanner.RADIUS_BLOCKS; dx <= Scanner.RADIUS_BLOCKS; dx += Scanner.STEP) {
                counts.merge(SeedSampler.name(sampler.surfaceBiome(centerX + dx, centerZ + dz)), 1, Integer::sum);
                total++;
            }
        }
        StringBuilder text = new StringBuilder();
        final int columns = total;
        counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(entry -> text.append(String.format(java.util.Locale.ROOT, "%s %.1f%%, ", entry.getKey(), 100.0 * entry.getValue() / columns)));
        print(text.toString());
    }

    /** Minecraft's bootstrap redirects System.out into its log, so results go to the real standard output. */
    private static void print(String text) {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        out.println(text);
    }
}
