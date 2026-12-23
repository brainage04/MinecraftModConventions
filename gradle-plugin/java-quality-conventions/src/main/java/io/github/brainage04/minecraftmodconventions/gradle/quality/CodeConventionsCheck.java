package io.github.brainage04.minecraftmodconventions.gradle.quality;

import java.util.List;
import org.gradle.api.Project;
import org.gradle.api.provider.Provider;

public final class CodeConventionsCheck {
    public static final String TASK_NAME = "checkCodeConventions";

    private static final String MOD_ID_PROPERTY = "mod_id";
    private static final String REPORT_PATH = "reports/code-conventions.txt";

    private CodeConventionsCheck() {
    }

    public static void register(Project project) {
        SourceCheckSupport.registerModSourceCheck(
                project,
                TASK_NAME,
                CheckCodeConventionsTask.class,
                "Checks the mixin member, callback, id and Fastutil conventions and the player text in the "
                        + "mod's main and client sources.",
                CheckCodeConventionsTask::getSources,
                task -> {
                    Provider<Boolean> strictQuality = JavaQualityConventionsPlugin.strictQuality(project);
                    task.getProjectDirectory().set(project.getProjectDir().getAbsolutePath());
                    task.getModId().set(project.getProviders().gradleProperty(MOD_ID_PROPERTY));
                    for (String sourceSet : SourceCheckSupport.MOD_SOURCE_SETS) {
                        // A message in one loader's module can name a key of the config class in common.
                        project.getRootProject().getAllprojects().forEach(module -> {
                            task.getConfigSources().from(module.file("src/" + sourceSet + "/java"));
                            for (String resources : List.of("resources", "generated")) {
                                task.getLanguageFiles().from(module.fileTree("src/" + sourceSet + "/" + resources,
                                        tree -> tree.include("assets/*/lang/*.json")));
                            }
                        });
                    }
                    task.getReport().set(project.getLayout().getBuildDirectory().file(REPORT_PATH));
                    task.onlyIf(_ -> strictQuality.get());
                }
        );
    }
}
