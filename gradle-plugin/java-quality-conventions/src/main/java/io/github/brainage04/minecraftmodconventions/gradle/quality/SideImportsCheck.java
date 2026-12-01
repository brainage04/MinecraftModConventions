package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.Project;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;

import java.util.List;

/**
 * Registers {@value #TASK_NAME} on a mod project under {@code check}. It fails when the {@code main} sources,
 * which a dedicated server loads, import or name client-only classes outside client code. A mod whose
 * {@code mod_side} is {@code client} is client code from end to end, so the task skips it.
 */
public final class SideImportsCheck {
    public static final String TASK_NAME = "checkSideImports";

    private static final String MAIN_SOURCE_SET = "main";
    private static final String MAVEN_GROUP_PROPERTY = "maven_group";
    private static final String SOURCE_DIRECTORY = "src";
    /**
     * Mixin configs that ship in the mod: the {@code main} and {@code client} resources; the name is
     * conventionally {@code *.mixins.json}. GameTest and recording configs never ship, so they exempt nothing.
     */
    private static final List<String> MIXIN_CONFIG_PATTERNS =
            List.of("main/resources/**/*mixin*.json", "client/resources/**/*mixin*.json");

    private SideImportsCheck() {
    }

    /**
     * Idempotent, so the Fabric and multi-loader conventions can both call it.
     *
     * @param clientOnlyMod whether {@code mod_side} is {@code client}
     */
    public static void register(Project project, boolean clientOnlyMod) {
        project.getPluginManager().withPlugin("java", _ -> {
            if (project.getTasks().getNames().contains(TASK_NAME)) {
                return;
            }
            Provider<Boolean> strictQuality = JavaQualityConventionsPlugin.strictQuality(project);
            TaskProvider<CheckSideImportsTask> check = project.getTasks().register(
                    TASK_NAME,
                    CheckSideImportsTask.class,
                    task -> {
                        task.setGroup("verification");
                        task.setDescription("Fails on client-only imports in the main sources, which a dedicated "
                                + "server loads, outside client code.");
                        task.getRootDirectory().set(project.getRootDir().getAbsolutePath());
                        task.getOwnPackagePrefix().set(project.getProviders().gradleProperty(MAVEN_GROUP_PROPERTY));
                        // A mixin in common is listed by the mixin config of a loader module, so read them all.
                        for (Project module : project.getRootProject().getAllprojects()) {
                            task.getMixinConfigs().from(module.fileTree(
                                    module.file(SOURCE_DIRECTORY), tree -> tree.include(MIXIN_CONFIG_PATTERNS)));
                        }
                        // The switch that turns the rest of the strict policy off turns this off too.
                        task.onlyIf(_ -> strictQuality.get() && !clientOnlyMod);
                    }
            );
            project.getExtensions().getByType(SourceSetContainer.class)
                    .matching(sourceSet -> MAIN_SOURCE_SET.equals(sourceSet.getName()))
                    .all(sourceSet -> check.configure(task -> task.getSources().from(sourceSet.getJava())));
            project.getTasks().named("check").configure(task -> task.dependsOn(check));
        });
    }
}
