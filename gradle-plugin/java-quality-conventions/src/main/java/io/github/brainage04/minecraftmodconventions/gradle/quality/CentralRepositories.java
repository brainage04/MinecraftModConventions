package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.artifacts.dsl.RepositoryHandler;
import org.gradle.api.artifacts.repositories.MavenArtifactRepository;

import java.net.URI;
import java.util.List;

/** Keeps the loaders' files off Maven Central, whose download limit counts every question. */
public final class CentralRepositories {
    private static final URI CENTRAL = URI.create(RepositoryHandler.MAVEN_CENTRAL_URL);
    // Each of these has its own Maven host with every version.
    private static final List<String> LOADER_GROUPS = List.of("net.fabricmc", "net.neoforged", "dev.architectury");

    private CentralRepositories() {
    }

    /** Covers the Central repository that Loom adds later, too. */
    public static void leaveLoadersOut(RepositoryHandler repositories) {
        repositories.withType(MavenArtifactRepository.class).configureEach(repository -> {
            if (CENTRAL.equals(repository.getUrl())) {
                repository.content(content -> LOADER_GROUPS.forEach(content::excludeGroupAndSubgroups));
            }
        });
    }
}
