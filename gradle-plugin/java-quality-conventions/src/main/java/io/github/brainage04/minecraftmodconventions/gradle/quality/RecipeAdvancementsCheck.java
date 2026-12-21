package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.Project;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;

import java.io.File;

public final class RecipeAdvancementsCheck {
    public static final String TASK_NAME = "checkRecipeAdvancements";
    public static final String ENABLED_PROPERTY = "minecraftmodconventions.recipeAdvancements";

    private static final String MOD_ID_PROPERTY = "mod_id";
    private static final String REPORT_PATH = "reports/recipe-advancements.txt";

    private RecipeAdvancementsCheck() {
    }

    public static void register(Project project) {
        project.getPluginManager().withPlugin("java", _ -> {
            if (project.getTasks().getNames().contains(TASK_NAME)) {
                return;
            }
            final Provider<Boolean> enabled = project.getProviders().gradleProperty(ENABLED_PROPERTY)
                    .map(value -> !value.equalsIgnoreCase("false"))
                    .orElse(true);
            final TaskProvider<CheckRecipeAdvancementsTask> check = project.getTasks().register(
                    TASK_NAME,
                    CheckRecipeAdvancementsTask.class,
                    task -> {
                        task.setGroup("verification");
                        task.setDescription("Fails when a craftable recipe lacks an all-ingredient recipe-unlock "
                                + "advancement or the mod has no visible progression advancement.");
                        task.getModId().set(project.getProviders().gradleProperty(MOD_ID_PROPERTY));
                        task.getProjectDirectory().set(project.getProjectDir().getAbsolutePath());
                        task.getReport().set(project.getLayout().getBuildDirectory().file(REPORT_PATH));
                        task.onlyIf(_ -> enabled.get());
                    }
            );
            project.getExtensions().getByType(SourceSetContainer.class)
                    .matching(sourceSet -> SourceCheckSupport.MOD_SOURCE_SETS.contains(sourceSet.getName()))
                    .all(sourceSet -> check.configure(task -> {
                        for (final File resourceDir : sourceSet.getResources().getSrcDirs()) {
                            task.getDataFiles().from(project.fileTree(
                                    resourceDir,
                                    spec -> spec.include("data/**/*.json")
                            ));
                        }
                    }));
            project.getTasks().named("check").configure(task -> task.dependsOn(check));
        });
    }
}
