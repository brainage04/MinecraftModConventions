package io.github.brainage04.minecraftmodconventions.gradle.production;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.tools.ToolProvider;

class TestServerAgentTest {
    @TempDir
    Path directory;

    @Test
    void onlyTheGameTestServerStopsWaitingForTheDisk() throws Exception {
        source("net/minecraft/server/MinecraftServer", """
                package net.minecraft.server;
                public class MinecraftServer {
                    public boolean forceSynchronousWrites() { return true; }
                }
                """);
        source("net/minecraft/server/dedicated/DedicatedServer", """
                package net.minecraft.server.dedicated;
                public class DedicatedServer extends net.minecraft.server.MinecraftServer {
                    public boolean forceSynchronousWrites() { return true; }
                }
                """);
        source("net/minecraft/gametest/framework/GameTestServer", """
                package net.minecraft.gametest.framework;
                public class GameTestServer extends net.minecraft.server.MinecraftServer {
                    public static void main(String[] arguments) {
                        System.out.print(new GameTestServer().forceSynchronousWrites() + " "
                                + new net.minecraft.server.dedicated.DedicatedServer().forceSynchronousWrites());
                    }
                }
                """);
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                directory.resolve("net/minecraft/server/MinecraftServer.java").toString(),
                directory.resolve("net/minecraft/server/dedicated/DedicatedServer.java").toString(),
                directory.resolve("net/minecraft/gametest/framework/GameTestServer.java").toString()));

        Files.writeString(directory.resolve(MessageCollector.CLASSES_FILE), "");
        Files.writeString(directory.resolve(MessageCollector.TRANSLATIONS_FILE), "");
        assertEquals("true true", serverOutput(List.of()));
        assertEquals("false true", serverOutput(List.of("-javaagent:" + agentJar() + "=" + directory)));
    }

    private File agentJar() throws IOException {
        WriteTestServerAgentTask task = ProjectBuilder.builder().build().getTasks()
                .create("agent", WriteTestServerAgentTask.class);
        File jar = directory.resolve("agent.jar").toFile();
        task.getAgentJar().set(jar);
        task.write();
        return jar;
    }

    private void source(String name, String content) throws IOException {
        Path file = directory.resolve(name + ".java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private String serverOutput(List<String> jvmArguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        command.addAll(jvmArguments);
        command.addAll(List.of("-cp", directory.toString(), "net.minecraft.gametest.framework.GameTestServer"));
        Path output = directory.resolve("output.txt");
        Process process = new ProcessBuilder(command).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(1, TimeUnit.MINUTES));
        } finally {
            process.destroyForcibly();
        }
        assertEquals(0, process.exitValue());
        return Files.readString(output);
    }
}
