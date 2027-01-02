package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.artifacts.dsl.RepositoryHandler;
import org.gradle.api.artifacts.repositories.MavenArtifactRepository;

import java.net.URI;
import java.util.List;

/** Asks each loader's own Maven host, not Maven Central, for that loader's files. */
public final class CentralRepositories {
    private static final URI CENTRAL = URI.create(RepositoryHandler.MAVEN_CENTRAL_URL);
    // Each of these has its own Maven host with every version.
    private static final List<String> LOADER_GROUPS = List.of(
            "net.fabricmc", "net.neoforged", "net.minecraftforge", "dev.architectury");

    private CentralRepositories() {
    }

    /** Covers the Central entry that Loom adds later, too. */
    public static void leaveLoadersOut(RepositoryHandler repositories) {
        repositories.withType(MavenArtifactRepository.class).configureEach(repository -> {
            if (CENTRAL.equals(repository.getUrl())) {
                repository.content(content -> LOADER_GROUPS.forEach(content::excludeGroupAndSubgroups));
            }
        });
    }
}
