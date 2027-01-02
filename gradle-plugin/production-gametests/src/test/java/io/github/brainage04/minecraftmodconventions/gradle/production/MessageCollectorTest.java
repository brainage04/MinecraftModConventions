package io.github.brainage04.minecraftmodconventions.gradle.production;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import javax.tools.ToolProvider;

/** Runs the agent on stand-ins that have the names and signatures of the 26.4.1 classes. */
class MessageCollectorTest {
    @TempDir
    Path directory;

    @Test
    void writesWhatTheModSendsAndNothingElse() throws Exception {
        source("net/minecraft/network/chat/Component", """
                package net.minecraft.network.chat;
                public record Component(Object getContents, java.util.List<Component> getSiblings, String getString, Style getStyle) {
                    public record Style(TextColor getColor) {}
                    public record TextColor(int getValue) {}
                    public Component(Object contents, java.util.List<Component> siblings, String text) {
                        this(contents, siblings, text, new Style(null));
                    }
                    public static Component of(String text) { return new Component("literal{" + text + "}", java.util.List.of(), text); }
                    public Component coloured(int value) {
                        return new Component(getContents, getSiblings, getString, new Style(new TextColor(value)));
                    }
                }
                """);
        source("net/minecraft/commands/CommandSource", """
                package net.minecraft.commands;
                public interface CommandSource { void sendSystemMessage(net.minecraft.network.chat.Component message); }
                """);
        source("net/minecraft/commands/CommandSourceStack", """
                package net.minecraft.commands;
                import net.minecraft.network.chat.Component;
                public class CommandSourceStack {
                    private final CommandSource source;
                    public CommandSourceStack(CommandSource source) { this.source = source; }
                    public void sendSuccess(java.util.function.Supplier<Component> message, boolean send) {
                        Component text = message.get();
                        if (send) { source.sendSystemMessage(text); }
                    }
                }
                """);
        source("net/minecraft/server/level/ServerPlayer", """
                package net.minecraft.server.level;
                import net.minecraft.network.chat.Component;
                public class ServerPlayer {
                    public String getPlainTextName() { return "spawnFriend"; }
                    public void sendSystemMessage(Component message, boolean overlay) {
                        if (overlay) { System.out.print(""); }
                    }
                    public final net.minecraft.commands.CommandSource commandSource = new net.minecraft.commands.CommandSource() {
                        public void sendSystemMessage(Component message) { ServerPlayer.this.sendSystemMessage(message, false); }
                    };
                }
                """);
        source("net/minecraft/network/Connection", "package net.minecraft.network; public class Connection {}");
        source("net/minecraft/server/network/CommonListenerCookie", "package net.minecraft.server.network; public class CommonListenerCookie {}");
        source("net/minecraft/server/players/PlayerList", """
                package net.minecraft.server.players;
                public class PlayerList {
                    public void placeNewPlayer(net.minecraft.network.Connection connection,
                            net.minecraft.server.level.ServerPlayer player, net.minecraft.server.network.CommonListenerCookie cookie) {}
                }
                """);
        source("com/mojang/authlib/GameProfile", "package com.mojang.authlib; public record GameProfile(String name) {}");
        source("net/minecraft/client/multiplayer/PlayerInfo", """
                package net.minecraft.client.multiplayer;
                public record PlayerInfo(com.mojang.authlib.GameProfile profile, boolean enforcesSecureChat) {}
                """);
        source("net/minecraft/network/protocol/game/ClientboundSetTitleTextPacket", """
                package net.minecraft.network.protocol.game;
                public record ClientboundSetTitleTextPacket(net.minecraft.network.chat.Component text) {}
                """);
        source("com/mojang/brigadier/ParseResults", """
                package com.mojang.brigadier;
                public record ParseResults(Runnable command) {}
                """);
        source("com/mojang/brigadier/CommandDispatcher", """
                package com.mojang.brigadier;
                public class CommandDispatcher {
                    public int execute(ParseResults parsed) { parsed.command().run(); return 1; }
                }
                """);
        source("mod/Mod", """
                package mod;
                import net.minecraft.network.chat.Component;
                public class Mod {
                    public static void pressKey() {
                        var player = new net.minecraft.server.level.ServerPlayer();
                        player.sendSystemMessage(Component.of("Two"), false);
                        new net.minecraft.commands.CommandSourceStack(player.commandSource).sendSuccess(() -> Component.of("lines"), true);
                        new net.minecraft.commands.CommandSourceStack(text -> {}).sendSuccess(() -> Component.of("Console"), true);
                    }
                    public static void run() {
                        var player = new net.minecraft.server.level.ServerPlayer();
                        player.sendSystemMessage(Component.of("One\\nline"), false);
                        player.sendSystemMessage(Component.of("Bar"), true);
                        new net.minecraft.server.level.ServerPlayer().sendSystemMessage(Component.of("Other"), false);
                        new net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket(Component.of("Title"));
                        Component game = new Component(new Translation("commands.time.set", 1), java.util.List.of(), "Time");
                        Component own = new Component(new Translation("mod.set", Component.of("Gap"), 1), java.util.List.of(), "mod.set");
                        player.sendSystemMessage(own, false);
                        player.sendSystemMessage(new Component(
                                new Translation("mod.set", Component.of("Gap").coloured(0xFFFFFF), 1),
                                java.util.List.of(Component.of("!"), Component.of("?").coloured(0x123456),
                                        new Component(new Translation("commands.time.set"), java.util.List.of(), "[A] B").coloured(0xFFFF55)),
                                "mod.set!?[A] B").coloured(0xAAAAAA), false);
                        player.sendSystemMessage(
                                new Component("literal{[Mod] }", java.util.List.of(own), "[Mod] mod.set"), false);
                        player.sendSystemMessage(new Component(
                                new Translation("mod.missing"), java.util.List.of(), "minecraft:stone"), false);
                        Component gold = new Component(new Translation("item.minecraft.clock"), java.util.List.of(), "Clock").coloured(0xFFAA00);
                        player.sendSystemMessage(new Component(new Translation("chat.type.announcement",
                                Component.of("Mod").coloured(0xFFFF55), new Component("empty", java.util.List.of(
                                        new Component(new Translation("chat.square_brackets", gold), java.util.List.of(), "[Clock]").coloured(0xFFFF55),
                                        new Component("empty", java.util.List.of(new Component(new Translation("item.minecraft.clock"),
                                                java.util.List.of(), "Clock")), "Clock").coloured(0xFFFF55)), "[Clock]Clock")),
                                java.util.List.of(), "[Mod] [Clock]Clock").coloured(0xAAAAAA), false);
                        player.sendSystemMessage(new Component(new Translation("chat.square_brackets", Component.of("Open")),
                                java.util.List.of(), "[Open]").coloured(0xFFFF55), false);
                        player.sendSystemMessage(new Component(new Translation("chat.square_brackets", "Shut"),
                                java.util.List.of(), "[Shut]").coloured(0xFFFF55), false);
                        player.sendSystemMessage(new Component("empty", java.util.List.of(new Component(
                                new Translation("item.minecraft.clock"), java.util.List.of(), "Clock").coloured(0xAAAAAA),
                                Component.of("!")), "Clock!"), false);
                        player.sendSystemMessage(new Component(new Translation("item.minecraft.clock"),
                                java.util.List.of(Component.of(" is broken")), "Clock is broken").coloured(0xFFFF55), false);
                        player.sendSystemMessage(new Component(new Translation("chat.square_brackets",
                                new Component(new Translation("item.minecraft.clock"), java.util.List.of(), "Clock")),
                                java.util.List.of(), "[Clock]").coloured(0xFFFFFF), false);
                        player.sendSystemMessage(new Component(new Translation("chat.square_brackets",
                                new Component(new Translation("item.mod.wand"), java.util.List.of(), "Wand")),
                                java.util.List.of(), "[Wand]").coloured(0xFFFF55), false);
                        player.sendSystemMessage(Component.of(" "), false);
                        player.sendSystemMessage(new Component(new Translation("chat.type.announcement",
                                Component.of("Mod"), Component.of("minecraft:stone")),
                                java.util.List.of(), "[Mod] minecraft:stone"), false);
                        player.sendSystemMessage(new Component(new Translation("chat.type.admin"),
                                java.util.List.of(), "[Player: Saved]"), false);
                        player.sendSystemMessage(new Component(new Translation("commands.time.set"),
                                java.util.List.of(Component.of(" minecraft:stone")), "Time minecraft:stone"), false);
                        new net.minecraft.commands.CommandSourceStack(player.commandSource).sendSuccess(
                                () -> new Component("empty", java.util.List.of(game), "Time"), true);
                    }
                }
                """);
        source("mod/Translation", """
                package mod;
                public record Translation(String getKey, Object... getArgs) {
                    public String toString() { return "translation{key='" + getKey + "'}"; }
                }
                """);
        Path language = directory.resolve("assets/minecraft/lang/en_us.json");
        Files.createDirectories(language.getParent());
        Files.writeString(language, """
                {"commands.time.set": "Time", "chat.type.announcement": "[%s] %s", "chat.type.admin": "[%s: %s]",
                 "chat.square_brackets": "[%s]", "item.minecraft.clock": "Clock"}
                """);
        source("test/Test", """
                package test;
                public class Test {
                    public static void main(String[] arguments) {
                        new net.minecraft.server.players.PlayerList().placeNewPlayer(null, new net.minecraft.server.level.ServerPlayer(), null);
                        new net.minecraft.client.multiplayer.PlayerInfo(new com.mojang.authlib.GameProfile("new_name"), false);
                        var dispatcher = new com.mojang.brigadier.CommandDispatcher();
                        dispatcher.execute(new com.mojang.brigadier.ParseResults(() -> {}));
                        dispatcher.execute(new com.mojang.brigadier.ParseResults(mod.Mod::run));
                        mod.Mod.pressKey();
                        new net.minecraft.server.level.ServerPlayer().sendSystemMessage(
                                net.minecraft.network.chat.Component.of("From the test"), false);
                    }
                }
                """);
        try (Stream<Path> files = Files.walk(directory)) {
            List<String> sources = files.map(Path::toString).filter(file -> file.endsWith(".java")).toList();
            assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, sources.toArray(String[]::new)));
        }
        Files.writeString(directory.resolve(MessageCollector.CLASSES_FILE), "mod.Mod\n");
        Files.writeString(directory.resolve(MessageCollector.TRANSLATIONS_FILE), "mod.set=%s is 100%% of %2$s\nitem.mod.wand=Wand");

        Process game = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-javaagent:" + agentJar() + "=" + directory, "-cp", directory.toString(), "test.Test")
                .inheritIO().start();
        assertEquals(0, game.waitFor());

        assertEquals(List.of(
                "player\t0\tspawnFriend\t",
                "player\t0\tnew_name\t",
                "chat\t1\tOne\\nline\t........",
                "action bar\t1\tBar\t...",
                "chat\t2\tOther\t.....",
                "title\t3\tTitle\t.....",
                "chat\t1\tGap is 100% of 1\t................",
                "chat\t1\tGap is 100% of 1!?[A] B\tfff77777777777777#*****",
                "chat\t1\t[Mod] Gap is 100% of 1\t......................",
                "chat\t1\tminecraft:stone\t...............",
                "chat\t1\t[Mod] [Clock]Clock\t7eee77************",
                "chat\t1\t[Open]\teeeeee",
                "chat\t1\t[Shut]\teeeeee",
                "chat\t1\tClock!\t77777.",
                "chat\t1\tClock is broken\t*****eeeeeeeeee",
                "chat\t1\t[Clock]\t*******",
                "chat\t1\t[Wand]\t******",
                "chat\t1\t \t.",
                "chat\t1\t[Mod] minecraft:stone\t.....................",
                "chat\t1\tTime minecraft:stone\t....................",
                "chat\t-4\tTwo\t...",
                "chat\t-4\tlines\t.....",
                "chat\t-5\tConsole\t......."), Files.readAllLines(directory.resolve(MessageCollector.MESSAGES_FILE)));
    }

    @Test
    void separatesAnswersAcrossPerformCommandAndContextChain() throws Exception {
        source("net/minecraft/network/chat/Component", """
                package net.minecraft.network.chat;
                public record Component(Object getContents, java.util.List<Component> getSiblings, String getString, Style getStyle) {
                    public record Style(TextColor getColor) {}
                    public record TextColor(int getValue) {}
                    public static Component of(String text) {
                        return new Component("literal{" + text + "}", java.util.List.of(), text, new Style(null));
                    }
                }
                """);
        source("net/minecraft/commands/CommandSource", """
                package net.minecraft.commands;
                public interface CommandSource { void sendSystemMessage(net.minecraft.network.chat.Component message); }
                """);
        source("net/minecraft/commands/CommandSourceStack", """
                package net.minecraft.commands;
                public class CommandSourceStack {}
                """);
        source("net/minecraft/commands/ParseBox", """
                package net.minecraft.commands;
                public class ParseBox {
                    public record Result(Runnable command) {}
                }
                """);
        source("net/minecraft/commands/Commands", """
                package net.minecraft.commands;
                public class Commands {
                    public static void performCommand(CommandSourceStack source, ParseBox.Result result, String input) {
                        result.command().run();
                    }
                }
                """);
        source("com/mojang/brigadier/ResultConsumer", """
                package com.mojang.brigadier;
                public interface ResultConsumer {}
                """);
        source("com/mojang/brigadier/context/ContextChain", """
                package com.mojang.brigadier.context;
                public class ContextChain {
                    private final Runnable command;
                    public ContextChain(Runnable command) { this.command = command; }
                    public int executeAll(Object source, com.mojang.brigadier.ResultConsumer consumer) {
                        command.run();
                        return 1;
                    }
                }
                """);
        source("net/minecraft/server/level/ServerPlayer", """
                package net.minecraft.server.level;
                import net.minecraft.network.chat.Component;
                public class ServerPlayer {
                    public void sendSystemMessage(Component message, boolean overlay) {}
                }
                """);
        source("mod/Mod", """
                package mod;
                import net.minecraft.network.chat.Component;
                import net.minecraft.server.level.ServerPlayer;
                public class Mod {
                    public static void reply(ServerPlayer player, String text) {
                        player.sendSystemMessage(Component.of(text), false);
                    }
                }
                """);
        Path language = directory.resolve("assets/minecraft/lang/en_us.json");
        Files.createDirectories(language.getParent());
        Files.writeString(language, "{}");
        source("test/PerformCommandTest", """
                package test;
                import com.mojang.brigadier.context.ContextChain;
                import net.minecraft.commands.CommandSourceStack;
                import net.minecraft.commands.Commands;
                import net.minecraft.commands.ParseBox;
                import net.minecraft.server.level.ServerPlayer;
                public class PerformCommandTest {
                    public static void main(String[] arguments) {
                        var player = new ServerPlayer();
                        var source = new CommandSourceStack();
                        Commands.performCommand(source, new ParseBox.Result(() -> mod.Mod.reply(player, "[Mod] First")), "mod");
                        Commands.performCommand(source, new ParseBox.Result(() -> mod.Mod.reply(player, "[Mod] Second")), "mod help");
                        new ContextChain(() -> mod.Mod.reply(player, "[Mod] Third")).executeAll(source, new com.mojang.brigadier.ResultConsumer() {});
                        new ContextChain(() -> mod.Mod.reply(player, "[Mod] Fourth")).executeAll(source, new com.mojang.brigadier.ResultConsumer() {});
                    }
                }
                """);
        try (Stream<Path> files = Files.walk(directory)) {
            List<String> sources = files.map(Path::toString).filter(file -> file.endsWith(".java")).toList();
            assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, sources.toArray(String[]::new)));
        }
        Files.writeString(directory.resolve(MessageCollector.CLASSES_FILE), "mod.Mod\n");
        Files.writeString(directory.resolve(MessageCollector.TRANSLATIONS_FILE), "");

        Process game = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-javaagent:" + agentJar() + "=" + directory, "-cp", directory.toString(), "test.PerformCommandTest")
                .inheritIO().start();
        assertEquals(0, game.waitFor());

        assertEquals(List.of(
                "chat\t1\t[Mod] First\t...........",
                "chat\t2\t[Mod] Second\t............",
                "chat\t3\t[Mod] Third\t...........",
                "chat\t4\t[Mod] Fourth\t............"), Files.readAllLines(directory.resolve(MessageCollector.MESSAGES_FILE)));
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
}
