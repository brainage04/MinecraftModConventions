package io.github.brainage04.minecraftmodconventions.gradle.quality;

import com.diffplug.gradle.spotless.SpotlessExtension;
import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.plugins.quality.Checkstyle;
import org.gradle.api.plugins.quality.CheckstyleExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.compile.JavaCompile;
import org.openrewrite.gradle.RewriteExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
     * The default of {@code -PstrictStyle}: whether the style checks that existing mods still break (final
     * parameters and locals, {@code this.}, braces, JSpecify imports, type and constant names, and the mixin naming
     * rules) fail the build. Off, they are warnings. The checks no mod of the fleet breaks fail either way.
     */
    static final boolean DEFAULT_STRICT_STYLE = false;
    static final String STRICT_STYLE_PROPERTY = "strictStyle";
    /** The Checkstyle property the style modules read their severity from: {@code error} or {@code warning}. */
    static final String STYLE_SEVERITY_PROPERTY = "style_severity";
    /** The task that adds {@code final}, {@code this.} and braces to the sources, then reformats them. */
    public static final String FIX_STYLE_TASK = "fixStyle";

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
     * A name with a {@code $} is a mixin member ({@code modid$name}) or callback ({@code target$purpose}); the
     * {@code checkCodeConventions} task checks its shape. Anything else is lower camel case, with the leading and
     * trailing underscores of {@code __init__$tail} allowed.
     */
    private static final String MEMBER_NAME_FORMAT =
            "^(_{0,2}[a-z][a-zA-Z0-9]*_{0,2}|[a-z_][a-zA-Z0-9_]*[$][a-zA-Z0-9_$]+)$";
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

                    <!-- Style modules: ${style_severity} is warning until a project sets -PstrictStyle=true. -->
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
                    <module name="ConstantName">
                        <property name="severity" value="${style_severity}"/>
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
            """.formatted(MEMBER_NAME_FORMAT, ILLEGAL_NULLNESS_PACKAGES, ILLEGAL_NULLNESS_CLASSES);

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

    /** The {@code strictStyle} switch of this build, with the plugin's default when it is not set. */
    static Provider<Boolean> strictStyle(Project project) {
        return project.getProviders()
                .gradleProperty(STRICT_STYLE_PROPERTY)
                .map(Boolean::parseBoolean)
                .orElse(DEFAULT_STRICT_STYLE);
    }

    /** The Checkstyle severity of the style modules: errors under {@code strictStyle}, warnings otherwise. */
    static String styleSeverity(boolean strictStyle) {
        return strictStyle ? "error" : "warning";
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
        checkstyle.setConfigProperties(Map.of(STYLE_SEVERITY_PROPERTY, styleSeverity(strictStyle(project).get())));
        // The style modules are warnings until strictStyle is on, and the other modules are errors, so the
        // warning count must not fail the build.
        checkstyle.setMaxWarnings(Integer.MAX_VALUE);
        checkstyle.setIgnoreFailures(false);
        project.getTasks().withType(Checkstyle.class).configureEach(task ->
                task.onlyIf(spec -> strictQuality.get()));
        project.getTasks().matching(task ->
                        task.getName().startsWith("spotless") && task.getName().endsWith("Check"))
                .configureEach(task -> task.onlyIf(spec -> strictQuality.get()));

        configureFixStyle(project);

        List<String> lintArguments = lintArguments(strictQuality.get(), strictUnchecked.get());
        project.getTasks().withType(JavaCompile.class).configureEach(task ->
                task.getOptions().getCompilerArgs().addAll(lintArguments));
    }

    /**
     * {@value #FIX_STYLE_TASK} rewrites the sources with OpenRewrite recipes so the final and {@code this.} checks
     * hold, then runs {@code spotlessApply} to reformat what the recipes touched. The OpenRewrite plugin and the
     * recipe module resolve only when the task runs.
     */
    private static void configureFixStyle(Project project) {
        project.getPluginManager().apply("org.openrewrite.rewrite");
        project.getDependencies().add("rewrite", REWRITE_RECIPES_DEPENDENCY);
        RewriteExtension rewrite = project.getExtensions().getByType(RewriteExtension.class);
        rewrite.activeRecipe(REWRITE_RECIPES.toArray(String[]::new));
        project.getTasks().named("spotlessApply").configure(task -> task.mustRunAfter("rewriteRun"));
        project.getTasks().register(FIX_STYLE_TASK, task -> {
            task.setGroup("formatting");
            task.setDescription("Adds final, this. and braces to the sources with OpenRewrite, then formats them with "
                    + "Spotless.");
            task.dependsOn("rewriteRun", "spotlessApply");
        });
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
