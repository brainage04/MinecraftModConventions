import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Generates a radius of chunks around a centre with the real dedicated server, driven through its console. */
final class Pregen implements AutoCloseable {
    static final int FORCELOAD_BATCH_CHUNKS = 16;
    private static final int BLOCKS_PER_CHUNK = 16;
    private static final long START_TIMEOUT_SECONDS = 180;
    private static final long BATCH_TIMEOUT_SECONDS = 600;
    private static final long SAVE_TIMEOUT_SECONDS = 600;
    private static final long STOP_TIMEOUT_SECONDS = 120;

    private final Process process;
    private final BufferedWriter console;
    private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();

    private Pregen(Process process) {
        this.process = process;
        this.console = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
    }

    /** Starts the server in {@code serverDir} (eula, properties and world are created there) and waits until it accepts commands. */
    static Pregen start(Path serverDir, String classpath, long seed, int heapMegabytes) throws IOException, InterruptedException {
        Files.createDirectories(serverDir);
        Files.writeString(serverDir.resolve("eula.txt"), "eula=true\n");
        Files.writeString(serverDir.resolve("server.properties"), String.join("\n",
                "level-seed=" + seed,
                "online-mode=false",
                "server-port=" + freePort(),
                "view-distance=2",
                "simulation-distance=2",
                "spawn-monsters=false",
                "spawn-animals=false",
                "spawn-npcs=false",
                "generate-structures=true",
                "difficulty=peaceful",
                "sync-chunk-writes=false",
                "max-tick-time=-1",
                "") + "\n");
        Process process = new ProcessBuilder("java", "-Xmx" + heapMegabytes + "M", "-cp", classpath, "net.minecraft.server.Main", "nogui")
                .directory(serverDir.toFile()).redirectErrorStream(true).start();
        Pregen server = new Pregen(process);
        Thread reader = new Thread(() -> server.pump(), "server-console");
        reader.setDaemon(true);
        reader.start();
        server.await("Done (", START_TIMEOUT_SECONDS);
        return server;
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private void pump() {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                lines.add(line);
            }
        } catch (IOException exception) {
            lines.add("console reader failed: " + exception);
        }
        lines.add("<console closed>");
    }

    private void send(String command) throws IOException {
        console.write(command);
        console.newLine();
        console.flush();
    }

    /** Waits for a console line containing {@code needle}; a line with "Incorrect argument" or "Unknown" fails at once. */
    private String await(String needle, long seconds) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (true) {
            String line = lines.poll(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (line == null) {
                throw new IllegalStateException("Timed out after " + seconds + " s waiting for \"" + needle + "\"");
            }
            if (line.contains(needle)) {
                return line;
            }
            if (line.contains("Incorrect argument") || line.contains("Unknown or incomplete command") || line.contains("Too many chunks")
                    || line.equals("<console closed>")) {
                throw new IllegalStateException("Server refused a command (" + line + ") while waiting for \"" + needle + "\"");
            }
        }
    }

    /** Generates every chunk within {@code radius} chunks of the centre chunk, as full chunks, in the given dimension. */
    void generate(String dimension, int centerChunkX, int centerChunkZ, int radius) throws IOException, InterruptedException {
        int first = -radius;
        int last = radius;
        int batches = 0;
        int total = (int) Math.pow(Math.ceil((2.0 * radius + 1) / FORCELOAD_BATCH_CHUNKS), 2);
        long started = System.nanoTime();
        for (int dz = first; dz <= last; dz += FORCELOAD_BATCH_CHUNKS) {
            for (int dx = first; dx <= last; dx += FORCELOAD_BATCH_CHUNKS) {
                int x1 = (centerChunkX + dx) * BLOCKS_PER_CHUNK;
                int z1 = (centerChunkZ + dz) * BLOCKS_PER_CHUNK;
                int x2 = (centerChunkX + Math.min(last, dx + FORCELOAD_BATCH_CHUNKS - 1) + 1) * BLOCKS_PER_CHUNK - 1;
                int z2 = (centerChunkZ + Math.min(last, dz + FORCELOAD_BATCH_CHUNKS - 1) + 1) * BLOCKS_PER_CHUNK - 1;
                send("execute in " + dimension + " run forceload add " + x1 + " " + z1 + " " + x2 + " " + z2);
                await("to be force loaded", BATCH_TIMEOUT_SECONDS);
                send("execute in " + dimension + " run forceload remove all");
                await("Unmarked all", BATCH_TIMEOUT_SECONDS);
                batches++;
                if (batches % 10 == 0) {
                    System.err.printf("%s: %d/%d batches, %.0f s%n", dimension, batches, total, (System.nanoTime() - started) / 1e9);
                }
            }
        }
    }

    void setWorldSpawn(int x, int y, int z) throws IOException, InterruptedException {
        send("setworldspawn " + x + " " + y + " " + z);
        await("Set the world spawn point", START_TIMEOUT_SECONDS);
    }

    /** Flushes every loaded chunk to disk and stops the server. */
    @Override
    public void close() {
        try {
            send("save-all flush");
            await("Saved the game", SAVE_TIMEOUT_SECONDS);
            send("stop");
            if (!process.waitFor(STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Server did not stop within " + STOP_TIMEOUT_SECONDS + " s");
            }
        } catch (IOException | InterruptedException exception) {
            process.destroyForcibly();
            throw new IllegalStateException("Could not stop the server cleanly", exception);
        }
    }

}
