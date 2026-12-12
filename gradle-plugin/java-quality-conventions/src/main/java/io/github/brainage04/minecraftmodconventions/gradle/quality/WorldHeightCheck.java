package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.Project;

public final class WorldHeightCheck {
    public static final String TASK_NAME = "checkWorldHeight";
    private static final String REPORT_PATH = "reports/world-height.txt";

    private WorldHeightCheck() {
    }

    public static void register(Project project) {
        SourceCheckSupport.registerModSourceCheck(
                project,
                TASK_NAME,
                CheckWorldHeightTask.class,
                "Reports literal overworld build limits in the mod's main and client sources.",
                CheckWorldHeightTask::getSources,
                task -> {
                    task.getRootDirectory().set(project.getRootDir().getAbsolutePath());
                    task.getReport().set(project.getLayout().getBuildDirectory().file(REPORT_PATH));
                }
        );
    }
}
