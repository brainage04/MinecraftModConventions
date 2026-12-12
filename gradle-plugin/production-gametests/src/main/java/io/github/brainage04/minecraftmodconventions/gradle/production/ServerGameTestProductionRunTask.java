package io.github.brainage04.minecraftmodconventions.gradle.production;

import net.fabricmc.loom.task.prod.ServerProductionRunTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.tasks.Classpath;
import org.gradle.work.DisableCachingByDefault;

import javax.inject.Inject;

@DisableCachingByDefault(because = "Runs a production Minecraft server process.")
public abstract class ServerGameTestProductionRunTask extends ServerProductionRunTask {
    public ServerGameTestProductionRunTask() {
        getOutputs().upToDateWhen(task -> false);
    }

    @Classpath
    public abstract ConfigurableFileCollection getRuntimeLibraries();

    @Inject
    protected abstract FileSystemOperations getFileSystemOperations();

    public final void resetWorld() {
        getFileSystemOperations().delete(spec -> spec.delete(getRunDir().dir("world")));
    }

    public final void includeRuntimeLibrariesInClasspath() {
        getClasspath().from(getRuntimeLibraries());
    }

}
