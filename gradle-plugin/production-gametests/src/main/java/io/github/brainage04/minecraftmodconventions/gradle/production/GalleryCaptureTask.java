package io.github.brainage04.minecraftmodconventions.gradle.production;

import net.fabricmc.loom.task.prod.ClientProductionRunTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.tasks.Classpath;
import org.gradle.process.ExecSpec;
import org.gradle.work.DisableCachingByDefault;

/**
 * Not a {@link ClientGameTestProductionRunTask}, because runAllGameTests runs every task of that type.
 */
@DisableCachingByDefault(because = "Takes gallery pictures with a production Minecraft client.")
public abstract class GalleryCaptureTask extends ClientProductionRunTask {
    public GalleryCaptureTask() {
        getOutputs().upToDateWhen(_ -> false);
    }

    @Classpath
    public abstract ConfigurableFileCollection getRuntimeLibraries();

    public final void includeRuntimeLibrariesInClasspath() {
        getClasspath().from(getRuntimeLibraries());
    }

    @Override
    protected void configureCommand(ExecSpec exec) {
        super.configureCommand(exec);
        ClientLaunchEnvironment.selectVideoDriver(exec);
        exec.environment("ALSOFT_DRIVERS", "null");
    }
}
