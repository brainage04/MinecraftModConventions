package io.github.brainage04.minecraftmodconventions;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.advancements.Advancement;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket;

final class FilmAdvancements {
    private static final String PROPERTY = "minecraftmodconventions.clientGameTestRecorder.advancements";
    private static final Map<Component, String> pending = new IdentityHashMap<>();
    private static final Map<String, Long> announcements = new HashMap<>();
    private static final Map<String, String> completed = new HashMap<>();
    private static Set<String> required = Set.of();

    private FilmAdvancements() {}

    static void reset() {
        pending.clear();
        announcements.clear();
        completed.clear();
        final String ids = System.getProperty(PROPERTY);
        if (ids == null) {
            throw new IllegalStateException("Recorder did not supply the mod advancement list: " + PROPERTY);
        }
        required = ids.isEmpty() ? Set.of() : Set.of(ids.split(","));
    }

    static void required(final RecordingEventLog log, final long time) {
        log.textEvent("advancements", time, String.join(",", required));
    }

    static void chat(final Component message) {
        if (required.isEmpty() || !(message.getContents() instanceof TranslatableContents text)
                || !text.getKey().startsWith("chat.type.advancement.")) {
            return;
        }
        final Object[] args = text.getArgs();
        final var client = Minecraft.getInstance();
        if (args.length == 2 && args[0] instanceof Component who && args[1] instanceof Component title
                && client.player != null && who.getString().equals(client.player.getDisplayName().getString())) {
            pending.put(message, title.getString());
        }
    }

    static boolean pending() {
        return !pending.isEmpty();
    }

    static void drawn(final RecordingEventLog log, final Component message, final long time) {
        final String name = pending.remove(message);
        if (name != null) {
            announcements.put(name, time);
            match(log, name);
        }
    }

    static void progress(final RecordingEventLog log, final ClientboundUpdateAdvancementsPacket packet) {
        if (required.isEmpty()) {
            return;
        }
        final var tree = Minecraft.getInstance().getConnection().getAdvancements().tree();
        packet.progress().forEach((id, progress) -> {
            if (!progress.isDone()) {
                return;
            }
            if (required.contains("!" + id)) {
                RecordingEvents.award(id.toString());
            } else if (required.contains(id.toString())) {
                final var node = tree.get(id);
                if (node != null) {
                    final String name = Advancement.name(node.holder()).getString();
                    completed.put(name, id.toString());
                    match(log, name);
                }
            }
        });
    }

    private static void match(final RecordingEventLog log, final String name) {
        if (completed.containsKey(name) && announcements.containsKey(name)) {
            log.textEvent("earned", announcements.remove(name), completed.remove(name));
        }
    }
}
