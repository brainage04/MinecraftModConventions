package io.github.brainage04.minecraftmodconventions.gradle.multiloader;

import io.github.brainage04.minecraftmodconventions.gradle.integration.GitMod;
import org.gradle.api.Named;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

import javax.inject.Inject;

public abstract class MultiLoaderIntegrationGameTestSuite implements Named {
    private final String name;

    @Inject
    public MultiLoaderIntegrationGameTestSuite(String name) {
        this.name = name;
    }

    @Override
    public String getName() {
        return name;
    }

    public abstract Property<String> getFilter();

    public abstract ListProperty<String> getFabricMods();

    public abstract ListProperty<String> getNeoForgeMods();

    public abstract ListProperty<String> getForgeMods();

    public abstract ListProperty<GitMod> getGitMods();

    public void gitMod(String repository, String commit) {
        getGitMods().add(new GitMod(repository, commit));
    }
}
