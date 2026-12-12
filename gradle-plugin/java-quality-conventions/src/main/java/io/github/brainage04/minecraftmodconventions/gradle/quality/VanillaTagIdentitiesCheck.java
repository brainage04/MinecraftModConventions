package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.Project;

public final class VanillaTagIdentitiesCheck {
    public static final String TASK_NAME = "checkVanillaTagIdentities";

    private VanillaTagIdentitiesCheck() {
    }

    public static void register(Project project, Object minecraftJars) {
        SourceCheckSupport.registerModSourceCheck(
                project,
                TASK_NAME,
                CheckVanillaTagIdentitiesTask.class,
                "Reports vanilla block, item and biome identities a vanilla tag lists in "
                        + "the mod's main and client sources.",
                CheckVanillaTagIdentitiesTask::getSources,
                task -> {
                    task.getRootDirectory().set(project.getRootDir().getAbsolutePath());
                    task.getReport().set(project.getLayout().getBuildDirectory()
                            .file("reports/vanilla-tag-identities.txt"));
                    task.getMinecraftJars().from(minecraftJars);
                }
        );
    }
}
