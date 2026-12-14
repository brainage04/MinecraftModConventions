package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.Project;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;

import java.util.Set;

public final class FilmSettingsCheck {
    public static final String TASK_NAME = "checkFilmSettings";

    private static final Set<String> FILM_SOURCE_SETS = Set.of("recording", "gallery", "gametest");

    private FilmSettingsCheck() {
    }

    public static void register(Project project) {
        project.getPluginManager().withPlugin("java", _ -> {
            if (project.getTasks().getNames().contains(TASK_NAME)) {
                return;
            }
            Provider<Boolean> strictQuality = JavaQualityConventionsPlugin.strictQuality(project);
            TaskProvider<CheckFilmSettingsTask> check = project.getTasks().register(
                    TASK_NAME,
                    CheckFilmSettingsTask.class,
                    task -> {
                        task.setGroup("verification");
                        task.setDescription("Fails on a write to a locked film setting in recording, gallery or "
                                + "client GameTest code that has no reason.");
                        task.getRootDirectory().set(project.getRootDir().getAbsolutePath());
                        task.onlyIf(_ -> strictQuality.get());
                    }
            );
            project.getExtensions().getByType(SourceSetContainer.class)
                    .matching(sourceSet -> FILM_SOURCE_SETS.contains(sourceSet.getName()))
                    .all(sourceSet -> check.configure(task -> task.getSources().from(sourceSet.getJava())));
            project.getTasks().named("check").configure(task -> task.dependsOn(check));
        });
    }
}
