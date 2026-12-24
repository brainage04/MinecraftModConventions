package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.NativeImage;
import io.github.brainage04.minecraftmodconventions.UiLayout.Box;
import io.github.brainage04.minecraftmodconventions.UiRules.Finding;
import io.github.brainage04.minecraftmodconventions.UiRules.Rule;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.Util;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** What {@link UiChecks} found: one entry and one picture per fault, however many window sizes show it. */
public final class UiReport {
    private static final int MARK = 0xFFFF2828;
    private static final Pattern MOD_ID = Pattern.compile("[a-z][a-z0-9_-]*");

    private final String modId;
    private final Path directory;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<String, String> skipped = new LinkedHashMap<>();
    private final Map<String, Seen> seen = new LinkedHashMap<>();
    private final Map<String, String> listed;
    private final long started = Util.getMillis();

    UiReport(String modId, Map<String, String> listed) {
        this.listed = listed;
        if (!MOD_ID.matcher(modId).matches()) {
            throw new IllegalArgumentException("\"" + modId + "\" is not a mod id");
        }
        this.modId = modId;
        this.directory = FabricLoader.getInstance().getGameDir().resolve("ui-checks").resolve(modId).toAbsolutePath().normalize();
        try {
            Files.createDirectories(directory);
            try (DirectoryStream<Path> pictures = Files.newDirectoryStream(directory, "[0-9][0-9]-*.png")) {
                for (Path picture : pictures) {
                    Files.delete(picture);
                }
            }
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not prepare " + directory, exception);
        }
    }

    private record Entry(Rule rule, String place, String message, String picture, List<String> views) {
        @Override
        public String toString() {
            return "%s: %s: %s (%s)".formatted(place, rule.title, message, String.join(", ", views));
        }
    }

    /** The most that one window size showed, so that a screen or HUD element that never drew anything stands out. */
    private record Seen(int widgets, int texts) {
        Seen max(Seen other) {
            return new Seen(Math.max(widgets, other.widgets), Math.max(texts, other.texts));
        }
    }

    public Path directory() {
        return directory;
    }

    /** One line per fault, with its numbers and the window sizes that show it. */
    public List<String> findings() {
        return entries.values().stream().map(Entry::toString).toList();
    }

    /** What fails a mod: a finding without a reason, and a listed finding that is gone. */
    List<String> failures() {
        List<String> failures = new ArrayList<>(findings().stream().filter(finding -> listed.keySet().stream().noneMatch(finding::startsWith)).toList());
        listed.keySet().stream().filter(start -> findings().stream().noneMatch(finding -> finding.startsWith(start)))
                .forEach(start -> failures.add("no finding starts with \"" + start + "\" any more, so take it off the list"));
        return failures;
    }

    void skip(String place, String reason) {
        skipped.put(place, reason);
    }

    void saw(String place, long widgets, long texts) {
        seen.merge(place, new Seen((int) widgets, (int) texts), Seen::max);
    }

    void add(ClientGameTestContext context, String place, String view, List<Finding> findings) {
        Path screenshot = null;
        for (Finding finding : findings) {
            String key = place + "\n" + finding.rule() + "\n" + finding.subject();
            Entry known = entries.get(key);
            if (known != null) {
                if (!known.views.contains(view)) {
                    known.views.add(view);
                }
                continue;
            }
            if (screenshot == null) {
                screenshot = context.takeScreenshot(TestScreenshotOptions.of("unmarked").disableCounterPrefix().withDestinationDir(directory));
            }
            String picture = "%02d-%s.png".formatted(entries.size() + 1,
                    finding.rule().name().toLowerCase(Locale.ROOT).replace('_', '-'));
            mark(screenshot, directory.resolve(picture), finding.boxes(),
                    context.computeOnClient(client -> client.getWindow().getGuiScale()));
            entries.put(key, new Entry(finding.rule(), place, finding.message(), picture, new ArrayList<>(List.of(view))));
        }
        if (screenshot != null) {
            try {
                Files.delete(screenshot);
            } catch (IOException exception) {
                throw new UncheckedIOException("Could not delete " + screenshot, exception);
            }
        }
    }

    void write() {
        StringBuilder text = new StringBuilder("# UI findings in ").append(modId).append("\n\nSizes are in GUI units.\n");
        for (Entry entry : entries.values()) {
            text.append("\n## ").append(entry.place).append(": ").append(entry.rule.title).append("\n\n")
                    .append(entry.message).append("\n\nSeen in: ").append(String.join(", ", entry.views))
                    .append(listed.entrySet().stream().filter(known -> entry.toString().startsWith(known.getKey()))
                            .map(known -> "\n\nListed: " + known.getValue()).findFirst().orElse(""))
                    .append("\n\n![](").append(entry.picture).append(")\n");
            MinecraftModConventions.LOGGER.warn("UI check of {}: {}", modId, entry);
        }
        text.append("\n## Checked\n\n");
        seen.forEach((place, most) -> text.append("- ").append(place).append(": ").append(most.widgets).append(" widgets, ")
                .append(most.texts).append(" texts\n"));
        skipped.forEach((place, reason) -> text.append("- ").append(place).append(": skipped, because ").append(reason).append("\n"));
        Path file = directory.resolve("report.md");
        try {
            Files.writeString(file, text);
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not write " + file, exception);
        }
        MinecraftModConventions.LOGGER.info("UI check of {}: {} findings in {} s, report in {}", modId, entries.size(),
                (Util.getMillis() - started) / 1000, file);
    }

    String summary() {
        return failures().size() + " UI findings without a reason, report in " + directory + ":\n" + String.join("\n", failures());
    }

    private static void mark(Path screenshot, Path target, List<Box> boxes, int scale) {
        try (NativeImage image = NativeImage.read(Files.readAllBytes(screenshot))) {
            for (Box box : boxes) {
                int left = box.x() * scale;
                int top = box.y() * scale;
                int right = box.right() * scale;
                int bottom = box.bottom() * scale;
                fill(image, left - 2, top - 2, right + 2, top);
                fill(image, left - 2, bottom, right + 2, bottom + 2);
                fill(image, left - 2, top, left, bottom);
                fill(image, right, top, right + 2, bottom);
            }
            image.writeToFile(target);
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not mark " + target, exception);
        }
    }

    private static void fill(NativeImage image, int left, int top, int right, int bottom) {
        int fromX = Math.clamp(left, 0, image.getWidth());
        int fromY = Math.clamp(top, 0, image.getHeight());
        image.fillRect(fromX, fromY, Math.clamp(right, 0, image.getWidth()) - fromX, Math.clamp(bottom, 0, image.getHeight()) - fromY, MARK);
    }
}
