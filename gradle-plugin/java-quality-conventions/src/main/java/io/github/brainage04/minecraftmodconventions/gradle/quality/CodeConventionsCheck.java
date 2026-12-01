package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.Project;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;

import java.util.Set;

/**
 * Registers {@value #TASK_NAME} on a mod project, over its {@code main} and {@code client} sources, under
 * {@code check}. A finding beyond the project's {@value StyleBaseline#FILE_NAME} fails the build, and
 * {@code -PstrictQuality=false} turns the task off with the rest of the strict policy.
 */
public final class CodeConventionsCheck {
    public static final String TASK_NAME = "checkCodeConventions";

    private static final String MOD_ID_PROPERTY = "mod_id";
    static final Set<String> MOD_SOURCE_SETS = Set.of("main", "client");

    private CodeConventionsCheck() {
    }

    /** Idempotent, so the Fabric and multi-loader conventions can both call it. */
    public static void register(Project project) {
        project.getPluginManager().withPlugin("java", _ -> {
            if (project.getTasks().getNames().contains(TASK_NAME)) {
                return;
            }
            Provider<Boolean> strictQuality = JavaQualityConventionsPlugin.strictQuality(project);
            TaskProvider<CheckCodeConventionsTask> check = project.getTasks().register(
                    TASK_NAME,
                    CheckCodeConventionsTask.class,
                    task -> {
                        task.setGroup("verification");
                        task.setDescription("Checks the mixin member, callback, id and Fastutil conventions in the "
                                + "mod's main and client sources.");
                        task.getProjectDirectory().set(project.getProjectDir().getAbsolutePath());
                        task.getBaseline().from(project.getLayout().getProjectDirectory().file(StyleBaseline.FILE_NAME));
                        task.dependsOn(project.getTasks().matching(
                                other -> other.getName().equals(JavaQualityConventionsPlugin.PRUNE_BASELINE_TASK)));
                        task.getUpdateBaseline().set(JavaQualityConventionsPlugin.updateBaseline(project));
                        task.getScannedPaths().set(project.provider(() -> task.getSources().getAsFileTree().getFiles()
                                .stream()
                                .filter(file -> file.getName().endsWith(".java"))
                                .map(file -> StyleBaseline.relative(project.getProjectDir().toPath(), file.toPath()))
                                .sorted()
                                .toList()));
                        task.getOutputs().upToDateWhen(self -> !((CheckCodeConventionsTask) self).getUpdateBaseline().get());
                        task.getModId().set(project.getProviders().gradleProperty(MOD_ID_PROPERTY));
                        task.getStrictStyle().set(JavaQualityConventionsPlugin.strictStyle(project));
                        task.getReport().set(
                                project.getLayout().getBuildDirectory().file("reports/code-conventions.txt"));
                        task.onlyIf(_ -> strictQuality.get());
                    }
            );
            project.getExtensions().getByType(SourceSetContainer.class)
                    .matching(sourceSet -> MOD_SOURCE_SETS.contains(sourceSet.getName()))
                    .all(sourceSet -> check.configure(task -> task.getSources().from(sourceSet.getJava())));
            project.getTasks().named("check").configure(task -> task.dependsOn(check));
        });
    }
}
