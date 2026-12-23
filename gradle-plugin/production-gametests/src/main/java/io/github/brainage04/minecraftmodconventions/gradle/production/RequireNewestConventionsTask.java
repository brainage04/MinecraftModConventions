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

/** Stops a film or gallery of a mod on an old version, since the newest film checks would not run on it. */
@DisableCachingByDefault(because = "Asks Maven Central for the newest version.")
public abstract class RequireNewestConventionsTask extends DefaultTask {
    public static final String TASK_NAME = "requireNewestConventions";
    static final String VERSION_PROPERTY = "minecraftmodconventions_version";
    private static final String METADATA =
            "https://repo1.maven.org/maven2/io/github/brainage04/minecraftmodconventions/maven-metadata.xml";
    private static final int TIMEOUT_MILLIS = 30_000;
    private static final Pattern RELEASE = Pattern.compile("<release>([^<]+)</release>");
    private static final Pattern VERSION = Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+)");

    @Input
    public abstract Property<String> getUsedVersion();

    @Input
    public abstract Property<URI> getMetadata();

    /** Does nothing in a project without the version property, such as this repo's own fixtures. */
    public static void requireFor(Project project, TaskProvider<? extends Task> pictures) {
        Object used = project.findProperty(VERSION_PROPERTY);
        if (used == null) {
            return;
        }
        if (!project.getTasks().getNames().contains(TASK_NAME)) {
            project.getTasks().register(TASK_NAME, RequireNewestConventionsTask.class, task -> {
                task.setDescription("Fails if the mod is not on the newest MinecraftModConventions.");
                task.getUsedVersion().set(used.toString());
                task.getMetadata().convention(URI.create(METADATA));
            });
        }
        pictures.configure(task -> task.dependsOn(TASK_NAME));
    }

    @TaskAction
    public void check() {
        String newest = newest();
        String used = getUsedVersion().get();
        if (isOlder(used, newest)) {
            throw new GradleException("This mod is on MinecraftModConventions " + used + ", and " + newest
                    + " is out. Move " + VERSION_PROPERTY + " to " + newest + " before you film or take pictures.");
        }
    }

    private String newest() {
        try {
            URLConnection connection = getMetadata().get().toURL().openConnection();
            connection.setConnectTimeout(TIMEOUT_MILLIS);
            connection.setReadTimeout(TIMEOUT_MILLIS);
            try (InputStream stream = connection.getInputStream()) {
                Matcher release = RELEASE.matcher(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                if (release.find()) {
                    return release.group(1);
                }
            }
        } catch (IOException exception) {
            throw new GradleException("Can't read the newest version from " + getMetadata().get(), exception);
        }
        throw new GradleException(getMetadata().get() + " names no release");
    }

    static boolean isOlder(String used, String newest) {
        Matcher left = parse(used);
        Matcher right = parse(newest);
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
