package io.github.brainage04.minecraftmodconventions.gradle.modpublishing;

import org.gradle.api.provider.Property;

public abstract class PublishingDestination {

    public abstract Property<Boolean> getEnabled();

    public abstract Property<String> getToken();
}
