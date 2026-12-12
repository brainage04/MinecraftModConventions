package io.github.brainage04.minecraftmodconventions.gradle.quality;

import com.diffplug.gradle.spotless.SpotlessExtension;
import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.file.RegularFile;
import org.gradle.api.plugins.quality.Checkstyle;
import org.gradle.api.plugins.quality.CheckstyleExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.compile.JavaCompile;
import org.openrewrite.gradle.RewriteExtension;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Predicate;

public final class JavaQualityConventionsPlugin implements Plugin<Project> {
    public static final String PLUGIN_ID = "io.github.brainage04.java-quality-conventions";
    static final boolean DEFAULT_STRICT_QUALITY = true;
    static final boolean DEFAULT_STRICT_UNCHECKED = true;
    static final String STRICT_QUALITY_PROPERTY = "strictQuality";
    public static final String FIX_STYLE_TASK = "fixStyle";
    public static final String FIX_STYLE_RESIDUAL_TASK = "fixStyleResidual";
    private static final String FIX_STYLE_CHECK_PREFIX = "fixStyleCheck";
    private static final String MAGIC_NUMBER_IGNORES = "-1, 0, 1, 2";
    static final String PRODUCTION_SEVERITY_PROPERTY = "production_severity";
    private static final String ERROR_SEVERITY = "error";
    private static final String IGNORED_SEVERITY = "ignore";

    private static final String GOOGLE_JAVA_FORMAT_VERSION = "1.36.1";
    private static final String CHECKSTYLE_VERSION = "13.9.0";
    private static final String REWRITE_RECIPES_DEPENDENCY = "org.openrewrite.recipe:rewrite-static-analysis:2.41.1";
    private static final List<String> REWRITE_RECIPES = List.of(
            "org.openrewrite.staticanalysis.ExplicitThis",
            "org.openrewrite.staticanalysis.FinalizeLocalVariables",
            "org.openrewrite.staticanalysis.FinalizeMethodArguments",
            "org.openrewrite.staticanalysis.FinalizePrivateFields",
            "org.openrewrite.staticanalysis.NeedBraces",
            "org.openrewrite.java.RemoveUnusedImports");
    private static final String IMPORT_STYLE_NAME = "io.github.brainage04.minecraftmodconventions.ImportLayout";
    private static final String IMPORT_STYLE = """
            type: specs.openrewrite.org/v1beta/style
            name: %s
            styleConfigs:
              - org.openrewrite.java.style.ImportLayoutStyle:
                  classCountToUseStarImport: %d
                  nameCountToUseStarImport: %d
                  layout:
                    - import static all other imports
                    - <blank line>
                    - import all other imports
            """.formatted(IMPORT_STYLE_NAME, Integer.MAX_VALUE, Integer.MAX_VALUE);
    private static final String MEMBER_NAME_FORMAT =
            "^([a-z][a-zA-Z0-9]*|[a-z_][a-zA-Z0-9_]*[$][a-zA-Z0-9_$]+)$";
    private static final String CONSTANT_NAME_FORMAT = "^([a-z_][a-z0-9_]*[$])?[A-Z][A-Z0-9]*(_[A-Z0-9]+)*$";
    private static final String ILLEGAL_NULLNESS_PACKAGES = String.join(",",
            "org.jspecify", "org.checkerframework", "androidx.annotation", "edu.umd.cs.findbugs.annotations",
            "org.eclipse.jdt.annotation");
    private static final String ILLEGAL_NULLNESS_CLASSES = String.join(",",
            "javax.annotation.Nullable", "javax.annotation.Nonnull", "javax.annotation.CheckForNull",
            "jakarta.annotation.Nullable", "jakarta.annotation.Nonnull");
    private static final String CHECKSTYLE_CONFIG = """
            <?xml version="1.0"?>
            <!DOCTYPE module PUBLIC
                    "-//Checkstyle//DTD Checkstyle Configuration 1.3//EN"
                    "https://checkstyle.org/dtds/configuration_1_3.dtd">
            <module name="Checker">
                <property name="charset" value="UTF-8"/>
                <property name="fileExtensions" value="java"/>
                <property name="localeLanguage" value="en"/>
                <property name="localeCountry" value="US"/>
                <module name="TreeWalker">
                    <module name="AvoidStarImport"/>
                    <module name="EmptyStatement"/>
                    <module name="EqualsHashCode"/>
                    <module name="FallThrough"/>
                    <module name="OneStatementPerLine"/>
                    <module name="RedundantImport"/>
                    <module name="UnusedImports"/>
                    <module name="MethodName">
                        <property name="format" value="%1$s"/>
                    </module>

                    <module name="FinalParameters">
                    </module>
                    <module name="FinalLocalVariable">
                    </module>
                    <module name="RequireThis">
                        <property name="validateOnlyOverlapping" value="false"/>
                    </module>
                    <module name="NeedBraces">
                    </module>
                    <module name="IllegalImport">
                        <property name="illegalPkgs" value="%2$s"/>
                        <property name="illegalClasses" value="%3$s"/>
                    </module>
                    <module name="MemberName">
                        <property name="format" value="%1$s"/>
                    </module>
                    <module name="StaticVariableName">
                        <property name="format" value="%1$s"/>
                    </module>
                    <module name="ConstantName">
                        <property name="format" value="%4$s"/>
                        <property name="applyToProtected" value="false"/>
                        <property name="applyToPackage" value="false"/>
                        <property name="applyToPrivate" value="false"/>
                    </module>
                    <module name="SuppressionXpathSingleFilter">
                        <property name="checks" value="TypeName"/>
                        <property name="query" value="//ENUM_DEF[not(OBJBLOCK/ENUM_CONSTANT_DEF)]/IDENT"/>
                    </module>
                    <module name="SuppressionXpathSingleFilter">
                        <property name="checks" value="FinalParameters"/>
                        <property name="query" value="//INTERFACE_DEF/OBJBLOCK/METHOD_DEF/PARAMETERS/PARAMETER_DEF"/>
                    </module>
                    <module name="MagicNumber">
                        <property name="severity" value="${production_severity}"/>
                        <property name="ignoreNumbers" value="%5$s"/>
                        <property name="ignoreHashCodeMethod" value="true"/>
                        <property name="ignoreAnnotation" value="true"/>
                    </module>
                    <module name="IllegalToken">
                        <property name="severity" value="${production_severity}"/>
                        <property name="tokens" value="LITERAL_ASSERT"/>
                        <message key="illegal.token"
                                 value="assert is skipped unless the JVM runs with -ea; check the input and throw instead"/>
                    </module>
                    <module name="TypeName">
                        <property name="tokens" value="ENUM_DEF"/>
                        <property name="format" value="^Enum[A-Z][a-zA-Z0-9]*$"/>
                    </module>
                    <module name="TypeName">
                        <property name="tokens" value="INTERFACE_DEF"/>
                        <property name="format" value="^(I[A-Z][a-zA-Z0-9]*|[A-Z][a-zA-Z0-9]*(Extension|Mixin))$"/>
                    </module>
                </module>
            </module>
            """.formatted(MEMBER_NAME_FORMAT, ILLEGAL_NULLNESS_PACKAGES, ILLEGAL_NULLNESS_CLASSES, CONSTANT_NAME_FORMAT,
                    MAGIC_NUMBER_IGNORES);

    @Override
    public void apply(Project root) {
        if (root != root.getRootProject()) {
            throw new GradleException(PLUGIN_ID + " must be applied to the root project.");
        }
        Provider<Boolean> strictQuality = strictQuality(root);
        Provider<Boolean> strictUnchecked = root.getProviders()
                .gradleProperty("strictUnchecked")
                .map(Boolean::parseBoolean)
                .orElse(strictQuality.map(quality -> uncheckedDefault(quality)));
        root.allprojects(project -> project.getPluginManager().withPlugin(
                "java",
                applied -> configureJavaProject(project, strictQuality, strictUnchecked)
        ));
    }

    static Provider<Boolean> strictQuality(Project project) {
        return project.getProviders()
                .gradleProperty(STRICT_QUALITY_PROPERTY)
                .map(Boolean::parseBoolean)
                .orElse(DEFAULT_STRICT_QUALITY);
    }

    static boolean uncheckedDefault(boolean strictQuality) {
        return strictQuality && DEFAULT_STRICT_UNCHECKED;
    }

    private static void configureJavaProject(
            Project project, Provider<Boolean> strictQuality, Provider<Boolean> strictUnchecked) {
        project.getPluginManager().apply("com.diffplug.spotless");
        project.getPluginManager().apply("checkstyle");

        SpotlessExtension spotless = project.getExtensions().getByType(SpotlessExtension.class);
        spotless.java(java -> {
            java.target("src/**/*.java");
            java.googleJavaFormat(GOOGLE_JAVA_FORMAT_VERSION).aosp();
            java.removeUnusedImports();
            java.trimTrailingWhitespace();
            java.endWithNewline();
        });

        CheckstyleExtension checkstyle = project.getExtensions().getByType(CheckstyleExtension.class);
        checkstyle.setToolVersion(CHECKSTYLE_VERSION);
        checkstyle.setConfig(project.getResources().getText().fromString(CHECKSTYLE_CONFIG));
        checkstyle.setConfigProperties(Map.of(PRODUCTION_SEVERITY_PROPERTY, ERROR_SEVERITY));
        project.getTasks().withType(Checkstyle.class)
                .matching(task -> !task.getName().startsWith(FIX_STYLE_CHECK_PREFIX))
                .configureEach(task -> {
                    task.onlyIf(spec -> strictQuality.get());
                    if (!isProductionTask(task)) {
                        task.setConfigProperties(Map.of(PRODUCTION_SEVERITY_PROPERTY, IGNORED_SEVERITY));
                    }
                });
        project.getTasks().matching(task ->
                        task.getName().startsWith("spotless") && task.getName().endsWith("Check"))
                .configureEach(task -> task.onlyIf(spec -> strictQuality.get()));

        configureFixStyle(project);

        List<String> lintArguments = lintArguments(strictQuality.get(), strictUnchecked.get());
        project.getTasks().withType(JavaCompile.class).configureEach(task ->
                task.getOptions().getCompilerArgs().addAll(lintArguments));
    }

    private static boolean isProductionTask(Checkstyle task) {
        return SourceCheckSupport.MOD_SOURCE_SETS.stream()
                .anyMatch(name -> task.getName().equals("checkstyle" + Character.toUpperCase(name.charAt(0))
                        + name.substring(1)));
    }

    private static void configureFixStyle(Project project) {
        project.getPluginManager().apply("org.openrewrite.rewrite");
        RewriteExtension rewrite = project.getExtensions().findByType(RewriteExtension.class);
        Project root = project.getRootProject();
        TaskProvider<Task> rewriteRun = (rewrite == null ? root : project).getTasks().named("rewriteRun");
        TaskProvider<FixCheckstyleViolationsTask> residual = registerResidualFix(project, rewriteRun);
        TaskProvider<Task> spotlessApply = project.getTasks().named("spotlessApply");
        orderFixStyleAcrossProjects(project);
        if (rewrite == null) {
            root.getTasks().matching(task -> task.getName().equals(FIX_STYLE_TASK))
                    .configureEach(task -> task.dependsOn(residual, spotlessApply));
            return;
        }
        project.getDependencies().add("rewrite", REWRITE_RECIPES_DEPENDENCY);
        rewrite.activeRecipe(REWRITE_RECIPES.toArray(String[]::new));
        rewrite.activeStyle(IMPORT_STYLE_NAME);
        rewrite.setConfigFile(project.getResources().getText().fromString(
                withImportStyle(rewrite.getConfigFile())).asFile());
        project.getTasks().register(FIX_STYLE_TASK, task -> {
            task.setGroup("formatting");
            task.setDescription("Adds final, this. and braces to the sources with OpenRewrite and Checkstyle's own "
                    + "findings, then formats them with Spotless.");
            task.dependsOn(rewriteRun, residual, spotlessApply);
        });
    }

    private static String withImportStyle(File projectConfig) {
        if (!projectConfig.isFile()) {
            return IMPORT_STYLE;
        }
        try {
            return Files.readString(projectConfig.toPath()) + "\n---\n" + IMPORT_STYLE;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + projectConfig, e);
        }
    }

    private static void orderFixStyleAcrossProjects(Project project) {
        project.getTasks().matching(task -> task.getName().startsWith("spotless") && !task.getName().endsWith("Check"))
                .configureEach(format -> format.mustRunAfter(
                        tasksNamed(project, other -> true, "rewriteRun", FIX_STYLE_RESIDUAL_TASK)));
    }

    private static List<Project> projectsBefore(Project project) {
        List<Project> projects = new ArrayList<>(project.getRootProject().getAllprojects());
        return projects.subList(0, projects.indexOf(project));
    }

    private static Callable<List<Task>> tasksNamed(
            Project project, Predicate<Project> projects, String... names) {
        return () -> project.getRootProject().getAllprojects().stream()
                .filter(projects)
                .flatMap(other -> Arrays.stream(names).map(other.getTasks()::findByName))
                .filter(Objects::nonNull)
                .toList();
    }

    private static TaskProvider<FixCheckstyleViolationsTask> registerResidualFix(
            Project project, TaskProvider<Task> rewriteRun) {
        TaskProvider<FixCheckstyleViolationsTask> residual = project.getTasks().register(
                FIX_STYLE_RESIDUAL_TASK,
                FixCheckstyleViolationsTask.class,
                task -> {
                    task.setGroup("formatting");
                    task.setDescription("Inserts the final and this. that Checkstyle still reports after the "
                            + "OpenRewrite recipes.");
                    task.mustRunAfter(rewriteRun);
                }
        );
        project.getExtensions().getByType(SourceSetContainer.class).all(sourceSet -> {
            String name = FIX_STYLE_CHECK_PREFIX + Character.toUpperCase(sourceSet.getName().charAt(0))
                    + sourceSet.getName().substring(1);
            Provider<RegularFile> report = project.getLayout().getBuildDirectory()
                    .file("reports/checkstyle-fix/" + sourceSet.getName() + ".xml");
            TaskProvider<Checkstyle> check = project.getTasks().register(name, Checkstyle.class, task -> {
                task.setDescription("Runs Checkstyle on the " + sourceSet.getName() + " sources for fixStyle.");
                task.setSource(sourceSet.getAllJava());
                task.setClasspath(project.files());
                task.setIgnoreFailures(true);
                task.setShowViolations(false);
                task.getReports().getHtml().getRequired().set(false);
                task.getReports().getXml().getRequired().set(true);
                task.getReports().getXml().getOutputLocation().set(report);
                task.mustRunAfter(rewriteRun);
                task.mustRunAfter(tasksNamed(project, other -> true, "rewriteRun"));
                task.mustRunAfter(tasksNamed(project, other -> projectsBefore(project).contains(other),
                        FIX_STYLE_RESIDUAL_TASK));
            });
            residual.configure(task -> {
                task.dependsOn(check);
                task.getReports().from(report);
            });
        });
        return residual;
    }

    static List<String> lintArguments(boolean strictQuality, boolean strictUnchecked) {
        List<String> arguments = new ArrayList<>();
        if (strictQuality || !strictUnchecked) {
            arguments.add("-Xlint:deprecation");
        }
        if (strictUnchecked || !strictQuality) {
            arguments.add("-Xlint:unchecked");
            arguments.add("-Xlint:rawtypes");
        }
        if (strictQuality || strictUnchecked) {
            arguments.add("-Werror");
        }
        return arguments;
    }
}
