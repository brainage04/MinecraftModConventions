import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** Builds one immutable cache directory: pre-generated world, census, checksums and manifest. */
final class CacheBuilder {
    static final String CHECKSUMS = "SHA256SUMS";
    static final String MANIFEST = "manifest.json";
    static final String CENSUS = "census.json";
    static final String COMPLETE = "COMPLETE";
    static final int SCHEMA = 1;
    static final String MINECRAFT_VERSION = "26.3";

    record Area(String dimension, int centerX, int centerZ) {
        String directory() {
            return "dimensions/minecraft/" + dimension.substring(dimension.indexOf(':') + 1);
        }

        int chunkX() {
            return Math.floorDiv(centerX, 16);
        }

        int chunkZ() {
            return Math.floorDiv(centerZ, 16);
        }
    }

    private CacheBuilder() {
    }

    static String directoryName(String archetype, long seed) {
        return archetype + "-" + seed + "-r" + Scanner.RADIUS_CHUNKS;
    }

    static Path build(Path root, String archetype, long seed, List<Area> areas, int heapMegabytes, String classpath,
            Map<String, Object> provenance) throws Exception {
        Path finalDir = root.resolve(directoryName(archetype, seed));
        Path partial = root.resolve(directoryName(archetype, seed) + ".partial");
        if (Files.exists(finalDir) || Files.exists(partial)) {
            throw new IllegalStateException("Refusing to overwrite " + finalDir + " or " + partial + "; delete the old directory first");
        }
        Files.createDirectories(partial);
        Path serverDir = partial.resolve("server");
        try (Pregen server = Pregen.start(serverDir, classpath, seed, heapMegabytes)) {
            for (Area area : areas) {
                server.generate(area.dimension(), area.chunkX(), area.chunkZ(), Scanner.RADIUS_CHUNKS);
            }
            Area overworld = areas.getFirst();
            if (overworld.dimension().equals("minecraft:overworld")) {
                server.setWorldSpawn(overworld.centerX(), new SeedSampler(seed).surface(overworld.centerX(), overworld.centerZ()), overworld.centerZ());
            }
        }
        Path world = partial.resolve("world");
        Files.move(serverDir.resolve("world"), world);
        deleteTree(serverDir);
        Files.deleteIfExists(world.resolve("session.lock"));
        Files.deleteIfExists(world.resolve("level.dat_old"));
        deleteTree(world.resolve("players"));

        Map<String, Object> census = new LinkedHashMap<>();
        for (Area area : areas) {
            Map<String, Object> result = Census.run(world.resolve(area.directory()), area.chunkX(), area.chunkZ(), Scanner.RADIUS_CHUNKS);
            census.put(area.dimension(), result);
            int expected = (int) result.get("expectedChunks");
            if ((int) result.get("chunksFullStatus") != expected) {
                throw new IllegalStateException(area.dimension() + ": only " + result.get("chunksFullStatus") + " of " + expected + " chunks are full");
            }
        }
        Files.writeString(partial.resolve(CENSUS), Census.toJson(Map.of("areas", census)));

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("schema", SCHEMA);
        manifest.put("archetype", archetype);
        manifest.put("seed", seed);
        manifest.put("minecraftVersion", MINECRAFT_VERSION);
        manifest.put("radiusChunks", Scanner.RADIUS_CHUNKS);
        List<Map<String, Object>> areaList = new ArrayList<>();
        for (Area area : areas) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("dimension", area.dimension());
            entry.put("centerX", area.centerX());
            entry.put("centerZ", area.centerZ());
            areaList.add(entry);
        }
        manifest.put("areas", areaList);
        Map<String, Object> focus = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : census.entrySet()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> areaCensus = (Map<String, Object>) entry.getValue();
            Map<String, Object> squares = new LinkedHashMap<>();
            areaCensus.forEach((key, value) -> {
                if (key.startsWith("largest")) {
                    squares.put(key, value);
                }
            });
            focus.put(entry.getKey(), squares);
        }
        manifest.put("measuredFocus", focus);
        manifest.putAll(provenance);
        Files.writeString(partial.resolve(MANIFEST), new GsonBuilder().setPrettyPrinting().create().toJson(manifest));
        Files.writeString(partial.resolve(CHECKSUMS), checksums(partial));
        Files.writeString(partial.resolve(COMPLETE), "");
        makeReadOnly(partial);
        Files.setPosixFilePermissions(partial, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.move(partial, finalDir);
        Files.setPosixFilePermissions(finalDir, PosixFilePermissions.fromString("r-xr-xr-x"));
        return finalDir;
    }

    /** One "sha256  relative/path" line per file under world/, the manifest and the census, sorted by path. */
    static String checksums(Path directory) throws IOException {
        StringBuilder text = new StringBuilder();
        List<Path> files;
        try (Stream<Path> walk = Files.walk(directory)) {
            files = walk.filter(Files::isRegularFile).sorted().toList();
        }
        for (Path file : files) {
            String relative = directory.relativize(file).toString();
            if (relative.equals(CHECKSUMS) || relative.equals(COMPLETE)) {
                continue;
            }
            text.append(sha256(file)).append("  ").append(relative).append('\n');
        }
        return text.toString();
    }

    static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[1 << 16];
            for (int read; (read = in.read(buffer)) > 0;) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void makeReadOnly(Path directory) throws IOException {
        Set<PosixFilePermission> file = PosixFilePermissions.fromString("r--r--r--");
        Set<PosixFilePermission> folder = PosixFilePermissions.fromString("r-xr-xr-x");
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(directory)) {
            paths = walk.sorted(java.util.Comparator.reverseOrder()).toList();
        }
        for (Path path : paths) {
            Files.setPosixFilePermissions(path, Files.isDirectory(path) ? folder : file);
        }
    }

    static void deleteTree(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(directory)) {
            for (Path path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }
}
