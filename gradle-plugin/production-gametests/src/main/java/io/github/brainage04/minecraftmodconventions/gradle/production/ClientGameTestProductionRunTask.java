package io.github.brainage04.minecraftmodconventions.gradle.production;

import net.fabricmc.loom.task.prod.ClientProductionRunTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.work.DisableCachingByDefault;
import org.gradle.process.ExecSpec;

@DisableCachingByDefault(because = "Runs a production Minecraft client process.")
public abstract class ClientGameTestProductionRunTask extends ClientProductionRunTask {
    public ClientGameTestProductionRunTask() {
        getOutputs().upToDateWhen(task -> false);
    }

    @Classpath
    public abstract ConfigurableFileCollection getRuntimeLibraries();

    @Input
    public abstract Property<Boolean> getSilenceAudio();

    public final void includeRuntimeLibrariesInClasspath() {
        getClasspath().from(getRuntimeLibraries());
    }

    @Override
    protected void configureCommand(ExecSpec exec) {
        if (getUseXVFB().get()) {
            ClientLaunchEnvironment.requireXvfbRun();
        }
        super.configureCommand(exec);
        ClientLaunchEnvironment.selectVideoDriver(exec);
        if (getSilenceAudio().get()) {
            exec.environment("ALSOFT_DRIVERS", "null");
        }
    }
}
