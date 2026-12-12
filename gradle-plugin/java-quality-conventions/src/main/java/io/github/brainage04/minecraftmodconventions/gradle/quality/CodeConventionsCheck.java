package io.github.brainage04.minecraftmodconventions.gradle.quality;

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
                "Checks the mixin member, callback, id and Fastutil conventions in the "
                        + "mod's main and client sources.",
                CheckCodeConventionsTask::getSources,
                task -> {
                    Provider<Boolean> strictQuality = JavaQualityConventionsPlugin.strictQuality(project);
                    task.getProjectDirectory().set(project.getProjectDir().getAbsolutePath());
                    task.getModId().set(project.getProviders().gradleProperty(MOD_ID_PROPERTY));
                    task.getReport().set(project.getLayout().getBuildDirectory().file(REPORT_PATH));
                    task.onlyIf(_ -> strictQuality.get());
                }
        );
    }
}
