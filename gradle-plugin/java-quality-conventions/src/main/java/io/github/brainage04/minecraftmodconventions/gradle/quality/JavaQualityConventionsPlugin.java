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
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.compile.JavaCompile;
import org.openrewrite.gradle.RewriteExtension;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Configures one staged Java quality policy across every Java project in a build. */
public final class JavaQualityConventionsPlugin implements Plugin<Project> {
    public static final String PLUGIN_ID = "io.github.brainage04.java-quality-conventions";
    /**
     * The default of {@code -PstrictQuality}: formatting, Checkstyle, and deprecation, unchecked and
     * rawtypes warnings as errors. {@code -PstrictQuality=false} turns all of it off.
     */
    static final boolean DEFAULT_STRICT_QUALITY = true;
    /**
     * The default of {@code -PstrictUnchecked} while strict quality is on: whether unchecked and
     * rawtypes warnings are errors too. {@code -PstrictUnchecked=false} keeps formatting, Checkstyle
     * and the deprecation group while leaving those two as warnings, which is the finer opt-out.
     */
    static final boolean DEFAULT_STRICT_UNCHECKED = true;
    /** The Gradle property that turns the whole strict policy, and the deprecated API check, off. */
    static final String STRICT_QUALITY_PROPERTY = "strictQuality";
    /**
     * The default of {@code -PstrictStyle}: whether the style checks count every finding. Off, a project tolerates the
     * findings its {@value StyleBaseline#FILE_NAME} lists and fails on any other; on, the baseline is ignored.
     */
    static final boolean DEFAULT_STRICT_STYLE = false;
    static final String STRICT_STYLE_PROPERTY = "strictStyle";
    /** The Checkstyle property the style modules read their severity from: {@code error} or {@code info}. */
    static final String STYLE_SEVERITY_PROPERTY = "style_severity";
    /** The task that adds {@code final}, {@code this.} and braces to the sources, then reformats them. */
    public static final String FIX_STYLE_TASK = "fixStyle";
    /** The task that inserts the final and this. that Checkstyle reports after the OpenRewrite recipes ran. */
    public static final String FIX_STYLE_RESIDUAL_TASK = "fixStyleResidual";
    private static final String FIX_STYLE_CHECK_PREFIX = "fixStyleCheck";
    static final String PRUNE_BASELINE_TASK = "pruneStyleBaseline";
    /** The Checkstyle modules whose findings a project may tolerate through its baseline. */
    static final Set<String> BASELINED_CHECKS = Set.of(
            "FinalParameters", "FinalLocalVariable", "RequireThis", "NeedBraces", "IllegalImport", "MemberName",
            "StaticVariableName", "ConstantName", "TypeName", "MagicNumber", "IllegalToken");
    static final String BASELINE_GUIDANCE = """
            Fix the new findings. ./gradlew fixStyle adds final, this. and braces. Do not raise the counts in \
            style-baseline.txt; a finding that cannot be fixed is a decision for the project's owner.""";
    /** Numbers that need no name, as the project's rules allow: minus one, zero, one and two. */
    private static final String MAGIC_NUMBER_IGNORES = "-1, 0, 1, 2";
    /** The Checkstyle property that MagicNumber and IllegalToken read: the style severity, or ignore outside production. */
    static final String PRODUCTION_SEVERITY_PROPERTY = "production_severity";
    private static final String IGNORED_SEVERITY = "ignore";

    private static final String GOOGLE_JAVA_FORMAT_VERSION = "1.36.1";
    private static final String CHECKSTYLE_VERSION = "13.9.0";
    /** OpenRewrite recipes that rewrite the sources the way the style checks want them. */
    private static final String REWRITE_RECIPES_DEPENDENCY = "org.openrewrite.recipe:rewrite-static-analysis:2.41.1";
    private static final List<String> REWRITE_RECIPES = List.of(
            "org.openrewrite.staticanalysis.ExplicitThis",
            "org.openrewrite.staticanalysis.FinalizeLocalVariables",
            "org.openrewrite.staticanalysis.FinalizeMethodArguments",
            "org.openrewrite.staticanalysis.FinalizePrivateFields",
            "org.openrewrite.staticanalysis.NeedBraces");
    /**
     * A name with a {@code $} is a mixin member ({@code modid$name}) or callback ({@code target$purpose}, with
     * {@code __init__$tail} for a constructor); the {@code checkCodeConventions} task checks its shape. Anything else
     * is lower camel case.
     */
    private static final String MEMBER_NAME_FORMAT =
            "^([a-z][a-zA-Z0-9]*|[a-z_][a-zA-Z0-9_]*[$][a-zA-Z0-9_$]+)$";
    /** An uppercase constant, which a mixin may give the {@code modid$} prefix. */
    private static final String CONSTANT_NAME_FORMAT = "^([a-z_][a-z0-9_]*[$])?[A-Z][A-Z0-9]*(_[A-Z0-9]+)*$";
    /** Nullability annotations come from {@code org.jetbrains.annotations}; every other library's are rejected. */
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

                    <!-- Style modules: ${style_severity} is info, which the baseline task of the project compares, until
                         a project sets -PstrictStyle=true. -->
                    <module name="FinalParameters">
                        <property name="severity" value="${style_severity}"/>
                    </module>
                    <module name="FinalLocalVariable">
                        <property name="severity" value="${style_severity}"/>
                    </module>
                    <module name="RequireThis">
                        <property name="severity" value="${style_severity}"/>
                        <property name="validateOnlyOverlapping" value="false"/>
                    </module>
                    <module name="NeedBraces">
                        <property name="severity" value="${style_severity}"/>
                    </module>
                    <module name="IllegalImport">
                        <property name="severity" value="${style_severity}"/>
                        <property name="illegalPkgs" value="%2$s"/>
                        <property name="illegalClasses" value="%3$s"/>
                    </module>
                    <module name="MemberName">
                        <property name="severity" value="${style_severity}"/>
                        <property name="format" value="%1$s"/>
                    </module>
                    <module name="StaticVariableName">
                        <property name="severity" value="${style_severity}"/>
                        <property name="format" value="%1$s"/>
                    </module>
                    <module name="ConstantName">
                        <property name="severity" value="${style_severity}"/>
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
                        <property name="severity" value="${style_severity}"/>
                        <property name="tokens" value="ENUM_DEF"/>
                        <property name="format" value="^Enum[A-Z][a-zA-Z0-9]*$"/>
                    </module>
                    <module name="TypeName">
                        <property name="severity" value="${style_severity}"/>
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

    /** The {@code strictQuality} switch of this build, with the plugin's default when it is not set. */
    static Provider<Boolean> strictQuality(Project project) {
        return project.getProviders()
                .gradleProperty(STRICT_QUALITY_PROPERTY)
                .map(Boolean::parseBoolean)
                .orElse(DEFAULT_STRICT_QUALITY);
    }

    static Provider<Boolean> strictStyle(Project project) {
        return project.getProviders()
                .gradleProperty(STRICT_STYLE_PROPERTY)
                .map(Boolean::parseBoolean)
                .orElse(DEFAULT_STRICT_STYLE);
    }

    static Provider<Boolean> updateBaseline(Project project) {
        return project.getProviders()
                .gradleProperty(StyleBaseline.UPDATE_PROPERTY)
                .map(Boolean::parseBoolean)
                .orElse(false);
    }

    /** The Checkstyle severity of the style modules: errors under {@code strictStyle}, otherwise the baseline decides. */
    static String styleSeverity(boolean strictStyle) {
        return strictStyle ? "error" : "info";
    }

    /** Whether the unchecked group is on when only {@code strictQuality} decides: with it, and with the group. */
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
        // Update mode takes precedence over strictStyle: it has to see the findings as baseline findings to write them.
        String severity = styleSeverity(strictStyle(project).get() && !updateBaseline(project).get());
        checkstyle.setConfigProperties(Map.of(STYLE_SEVERITY_PROPERTY, severity, PRODUCTION_SEVERITY_PROPERTY, severity));
        // The baseline task action below fails the build on every error, and prints what it fails on, so Checkstyle
        // itself neither fails nor prints the findings the baseline tolerates.
        checkstyle.setIgnoreFailures(true);
        checkstyle.setShowViolations(false);
        Path projectDir = project.getProjectDir().toPath();
        Path baselineFile = projectDir.resolve(StyleBaseline.FILE_NAME);
        boolean ignoreBaseline = strictStyle(project).get();
        boolean updateBaseline = updateBaseline(project).get();
        TaskProvider<Task> prune = project.getTasks().register(PRUNE_BASELINE_TASK, task -> {
            task.setGroup("verification");
            task.setDescription("With -P" + StyleBaseline.UPDATE_PROPERTY + "=true, drops the baseline lines of files "
                    + "that no longer exist, which the checks cannot do when a project has no sources left.");
            task.onlyIf(spec -> updateBaseline);
            task.doLast(_ -> {
                try {
                    StyleBaseline.prune(baselineFile, projectDir);
                } catch (java.io.IOException failure) {
                    throw new GradleException("Could not prune " + baselineFile, failure);
                }
            });
        });
        project.getTasks().named("check").configure(task -> task.dependsOn(prune));
        project.getTasks().withType(Checkstyle.class)
                .matching(task -> !task.getName().startsWith(FIX_STYLE_CHECK_PREFIX))
                .configureEach(task -> {
                    task.dependsOn(prune);
                    task.onlyIf(spec -> strictQuality.get());
                    task.getInputs().files(baselineFile.toFile()).withPropertyName("styleBaseline")
                            .withPathSensitivity(PathSensitivity.NONE);
                    task.getInputs().property("ignoreStyleBaseline", ignoreBaseline);
                    task.getInputs().property("updateStyleBaseline", updateBaseline);
                    task.getInputs().property("styleBaselinePaths", project.provider(() -> task.getSource().getFiles()
                            .stream().map(file -> StyleBaseline.relative(projectDir, file.toPath())).sorted().toList()));
                    task.getOutputs().upToDateWhen(_ -> !updateBaseline);
                    task.getOutputs().doNotCacheIf("it updates the style baseline", _ -> updateBaseline);
                    if (!isProductionTask(task)) {
                        task.setConfigProperties(Map.of(STYLE_SEVERITY_PROPERTY, severity,
                                PRODUCTION_SEVERITY_PROPERTY, IGNORED_SEVERITY));
                    }
                    task.getReports().getXml().getRequired().set(true);
                    task.doLast(_ -> enforceBaseline(
                            task, projectDir, baselineFile, ignoreBaseline, updateBaseline));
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
        return CodeConventionsCheck.MOD_SOURCE_SETS.stream()
                .anyMatch(name -> task.getName().equals("checkstyle" + Character.toUpperCase(name.charAt(0))
                        + name.substring(1)));
    }

    private static void enforceBaseline(
            Checkstyle task, Path projectDir, Path baselineFile, boolean ignoreBaseline, boolean update) {
        try {
            File report = task.getReports().getXml().getOutputLocation().get().getAsFile();
            if (!task.getReports().getXml().getRequired().get() || !report.isFile()) {
                throw new GradleException("Checkstyle wrote no XML report at " + report + ", so the style baseline "
                        + "cannot be checked. Leave reports.xml.required on.");
            }
            List<String> errors = StyleBaseline.readCheckstyleReport(report, projectDir, BASELINED_CHECKS, true).stream()
                    .map(StyleBaseline.Hit::describe)
                    .toList();
            List<StyleBaseline.Hit> hits = StyleBaseline.readCheckstyleReport(report, projectDir, BASELINED_CHECKS, false);
            List<String> scanned = task.getSource().getFiles().stream()
                    .map(file -> StyleBaseline.relative(projectDir, file.toPath()))
                    .toList();
            StyleBaseline.enforce(baselineFile, projectDir, hits, BASELINED_CHECKS, scanned, update, ignoreBaseline,
                    errors, BASELINE_GUIDANCE, task.getLogger());
        } catch (GradleException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new GradleException("Could not compare the Checkstyle report with the style baseline", failure);
        }
    }

    /**
     * {@value #FIX_STYLE_TASK} rewrites the sources with OpenRewrite recipes, inserts what the recipes skipped and
     * Checkstyle still reports ({@value #FIX_STYLE_RESIDUAL_TASK}), then runs {@code spotlessApply} to reformat what
     * was touched. The recipe module resolves only when the task runs.
     *
     * <p>OpenRewrite 7.39.0 applied to the root project covers every subproject (RewritePlugin.java:58-61) and
     * leaves a Java subproject without a {@code rewrite} configuration or extension. Such a project gets no
     * {@value #FIX_STYLE_TASK} of its own: the root's runs its residual fix and its {@code spotlessApply}.
     */
    private static void configureFixStyle(Project project) {
        project.getPluginManager().apply("org.openrewrite.rewrite");
        RewriteExtension rewrite = project.getExtensions().findByType(RewriteExtension.class);
        Project root = project.getRootProject();
        TaskProvider<Task> rewriteRun = (rewrite == null ? root : project).getTasks().named("rewriteRun");
        TaskProvider<FixCheckstyleViolationsTask> residual = registerResidualFix(project, rewriteRun);
        TaskProvider<Task> spotlessApply = project.getTasks().named("spotlessApply");
        // spotlessApply only aggregates: the tasks that compute and write the formatting are named spotless<Format>
        // and spotless<Format>Apply, and they must see the residual edits too.
        project.getTasks().matching(task -> task.getName().startsWith("spotless") && !task.getName().endsWith("Check"))
                .configureEach(task -> task.mustRunAfter(residual));
        if (rewrite == null) {
            root.getTasks().matching(task -> task.getName().equals(FIX_STYLE_TASK))
                    .configureEach(task -> task.dependsOn(residual, spotlessApply));
            return;
        }
        project.getDependencies().add("rewrite", REWRITE_RECIPES_DEPENDENCY);
        rewrite.activeRecipe(REWRITE_RECIPES.toArray(String[]::new));
        project.getTasks().register(FIX_STYLE_TASK, task -> {
            task.setGroup("formatting");
            task.setDescription("Adds final, this. and braces to the sources with OpenRewrite and Checkstyle's own "
                    + "findings, then formats them with Spotless.");
            task.dependsOn(rewriteRun, residual, spotlessApply);
        });
    }

    /**
     * One Checkstyle run per source set, after the recipes and with the same configuration as {@code check}, and the
     * task that inserts what those runs report. The runs never fail and never print, because the sources are about
     * to be edited.
     */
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
            });
            residual.configure(task -> {
                task.dependsOn(check);
                task.getReports().from(report);
            });
        });
        return residual;
    }

    /**
     * The javac lint arguments of the two strict groups.
     *
     * <p>{@code -Werror} turns every enabled warning into an error, and javac cannot promote one
     * lint category alone, so the groups decide which lints are enabled: the deprecation group enables
     * {@code -Xlint:deprecation}, the unchecked group enables {@code -Xlint:unchecked} and
     * {@code -Xlint:rawtypes}, and only then does {@code -Werror} make them fail. With neither group
     * on, all three are warnings, which is where the fleet's counts come from.
     */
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
