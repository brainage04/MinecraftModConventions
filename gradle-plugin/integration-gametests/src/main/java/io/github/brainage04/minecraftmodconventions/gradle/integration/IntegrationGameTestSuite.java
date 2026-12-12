package io.github.brainage04.minecraftmodconventions.gradle.integration;

import org.gradle.api.Named;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

import javax.inject.Inject;

public abstract class IntegrationGameTestSuite implements Named {
    private final String name;

    @Inject
    public IntegrationGameTestSuite(String name) {
        this.name = name;
    }

    @Override
    public String getName() {
        return name;
    }

    public abstract Property<String> getFilter();

    public abstract ListProperty<String> getMods();

    public abstract ListProperty<GitMod> getGitMods();

    public abstract ConfigurableFileCollection getSourceRoots();

    public void gitMod(String repository, String commit) {
        getGitMods().add(new GitMod(repository, commit));
    }

    public String getModsConfigurationName() {
        return name + "Mods";
    }

    public String getJarTaskName() {
        return name + "GameTestJar";
    }

    public String getRunName() {
        return name + "GameTest";
    }

    public String getRunTaskName() {
        return "run" + capitalized() + "GameTest";
    }

    public String getProductionRunTaskName() {
        return "runProduction" + capitalized() + "GameTest";
    }

    private String capitalized() {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
