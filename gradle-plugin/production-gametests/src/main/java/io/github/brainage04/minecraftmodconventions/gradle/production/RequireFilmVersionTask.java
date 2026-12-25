package io.github.brainage04.minecraftmodconventions.gradle.production;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.work.DisableCachingByDefault;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stops a film or gallery that a recording fault of its version would make useless. The oldest usable version is read
 * from main, because a mod's own pinned plugin can't know of later faults. {@code scripts/film_version.py} asks for the
 * newest version, before the job waits in a queue.
 */
@DisableCachingByDefault(because = "Asks GitHub for the oldest usable version.")
public abstract class RequireFilmVersionTask extends DefaultTask {
    public static final String TASK_NAME = "requireFilmVersion";
    static final String VERSION_PROPERTY = "minecraftmodconventions_version";
    private static final String OLDEST_FILM_VERSION =
            "https://raw.githubusercontent.com/brainage04/MinecraftModConventions/main/scripts/oldest-film-version";
    private static final int TIMEOUT_MILLIS = 30_000;
    private static final Pattern VERSION = Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+)");

    @Input
    public abstract Property<String> getUsedVersion();

    @Input
    public abstract Property<URI> getOldestVersion();

    /** Does nothing in a project without the version property, such as this repo's own fixtures. */
    public static void requireFor(Project project, TaskProvider<? extends Task> pictures) {
        Object used = project.findProperty(VERSION_PROPERTY);
        if (used == null) {
            return;
        }
        if (!project.getTasks().getNames().contains(TASK_NAME)) {
            project.getTasks().register(TASK_NAME, RequireFilmVersionTask.class, task -> {
                task.setDescription("Fails if films of the mod's MinecraftModConventions are no longer usable.");
                task.getUsedVersion().set(used.toString());
                task.getOldestVersion().convention(URI.create(OLDEST_FILM_VERSION));
            });
        }
        pictures.configure(task -> task.dependsOn(TASK_NAME));
    }

    @TaskAction
    public void check() {
        String oldest = oldest();
        String used = getUsedVersion().get();
        if (isOlder(used, oldest)) {
            throw new GradleException("This mod is on MinecraftModConventions " + used + ", and films need " + oldest
                    + " or newer. Move " + VERSION_PROPERTY + " to the newest version.");
        }
    }

    private String oldest() {
        try {
            URLConnection connection = getOldestVersion().get().toURL().openConnection();
            connection.setConnectTimeout(TIMEOUT_MILLIS);
            connection.setReadTimeout(TIMEOUT_MILLIS);
            try (InputStream stream = connection.getInputStream()) {
                return new String(stream.readAllBytes(), StandardCharsets.UTF_8).strip();
            }
        } catch (IOException exception) {
            throw new GradleException("Can't read the oldest usable version from " + getOldestVersion().get(), exception);
        }
    }

    static boolean isOlder(String used, String oldest) {
        Matcher left = parse(used);
        Matcher right = parse(oldest);
        for (int part = 1; part <= left.groupCount(); part++) {
            int order = Integer.compare(Integer.parseInt(left.group(part)), Integer.parseInt(right.group(part)));
            if (order != 0) {
                return order < 0;
            }
        }
        return false;
    }

    private static Matcher parse(String version) {
        Matcher matcher = VERSION.matcher(version);
        if (!matcher.matches()) {
            throw new GradleException("Not a version such as 3.11.0: " + version);
        }
        return matcher;
    }
}
