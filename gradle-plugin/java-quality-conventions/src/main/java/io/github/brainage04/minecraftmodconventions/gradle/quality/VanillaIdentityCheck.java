package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.Project;

public final class VanillaIdentityCheck {
    public static final String TASK_NAME = "checkVanillaIdentity";

    private VanillaIdentityCheck() {
    }

    public static void register(Project project) {
        SourceCheckSupport.registerModSourceCheck(
                project,
                TASK_NAME,
                CheckVanillaIdentityTask.class,
                "Reports hardcoded vanilla dimension identities in the mod's main and client sources.",
                CheckVanillaIdentityTask::getSources,
                task -> {
                    task.getRootDirectory().set(project.getRootDir().getAbsolutePath());
                    task.getReport().set(project.getLayout().getBuildDirectory().file("reports/vanilla-identity.txt"));
                }
        );
    }
}
