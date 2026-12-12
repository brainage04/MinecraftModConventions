package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.gradle.StartParameter;
import org.gradle.api.Project;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class ChildBuildArguments {
    private static final Pattern SECRET_NAME = Pattern.compile("(?i).*(password|passwd|secret|token|key|credential).*");
    private static final String REDACTED = "<redacted>";

    private ChildBuildArguments() {
    }

    static List<String> from(Project project, String excludedProperty, String helperVersion) {
        StartParameter start = project.getGradle().getStartParameter();
        List<String> arguments = new ArrayList<>();
        if (start.isOffline()) {
            arguments.add("--offline");
        }
        if (start.isRefreshDependencies()) {
            arguments.add("--refresh-dependencies");
        }
        for (File initScript : start.getInitScripts()) {
            arguments.add("-I");
            arguments.add(initScript.getAbsolutePath());
        }
        if (start.getGradleUserHomeDir() != null) {
            arguments.add("-g");
            arguments.add(start.getGradleUserHomeDir().getAbsolutePath());
        }
        for (File included : start.getIncludedBuilds()) {
            arguments.add("--include-build");
            arguments.add(included.getAbsolutePath());
        }
        for (Map.Entry<String, String> property : start.getSystemPropertiesArgs().entrySet()) {
            arguments.add("-D" + property.getKey() + "=" + property.getValue());
        }
        Map<String, String> properties = new LinkedHashMap<>(start.getProjectProperties());
        properties.remove(excludedProperty);
        if (helperVersion != null) {
            properties.put(ClientGameTestRecorderPlugin.RUNTIME_HELPER_VERSION_PROPERTY, helperVersion);
        }
        for (Map.Entry<String, String> property : properties.entrySet()) {
            arguments.add("-P" + property.getKey() + "=" + property.getValue());
        }
        return arguments;
    }

    static List<String> redacted(List<String> arguments) {
        List<String> shown = new ArrayList<>();
        for (String argument : arguments) {
            int equals = argument.indexOf('=');
            boolean assignment = (argument.startsWith("-P") || argument.startsWith("-D")) && equals > 2;
            if (assignment && SECRET_NAME.matcher(argument.substring(2, equals)).matches()) {
                shown.add(argument.substring(0, equals + 1) + REDACTED);
            } else {
                shown.add(argument);
            }
        }
        return shown;
    }
}
