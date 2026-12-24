package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.Project;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.TaskProvider;

/** Fails a mod that draws a screen or a HUD element without a client GameTest that gives it to UiChecks. */
public final class UiRegistrationCheck {
    public static final String TASK_NAME = "checkUiRegistration";

    private static final String SOURCE_DIRECTORY = "src";
    private static final String TEST_SOURCES = "gametest/java/**";

    private UiRegistrationCheck() {
    }

    /** One project of the mod runs it for all of them, because the client GameTests of one loader cover the shared code. */
    public static void register(Project project) {
        project.getPluginManager().withPlugin("java", _ -> {
            if (project.getTasks().getNames().contains(TASK_NAME)) {
                return;
            }
            Provider<Boolean> strictQuality = JavaQualityConventionsPlugin.strictQuality(project);
            TaskProvider<CheckUiRegistrationTask> check = project.getTasks().register(
                    TASK_NAME,
                    CheckUiRegistrationTask.class,
                    task -> {
                        task.setGroup("verification");
                        task.setDescription("Fails on a screen or HUD element that no client GameTest gives to UiChecks.");
                        task.getRootDirectory().set(project.getRootDir().getAbsolutePath());
                        for (Project module : project.getRootProject().getAllprojects()) {
                            task.getTests().from(module.fileTree(module.file(SOURCE_DIRECTORY), tree -> tree.include(TEST_SOURCES)));
                            for (String sourceSet : SourceCheckSupport.MOD_SOURCE_SETS) {
                                task.getSources().from(module.fileTree(
                                        module.file(SOURCE_DIRECTORY), tree -> tree.include(sourceSet + "/java/**")));
                            }
                        }
                        task.onlyIf(_ -> strictQuality.get());
                    }
            );
            project.getTasks().named("check").configure(task -> task.dependsOn(check));
        });
    }
}
