package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import io.github.brainage04.minecraftmodconventions.gradle.production.ClientGameTestOptions;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

@DisableCachingByDefault(because = "The task is cheap and writes a local Minecraft options file.")
public abstract class PrepareClientGameTestRunTask extends DefaultTask {
    public PrepareClientGameTestRunTask() {
        getRecorderScreen().convention(ClientGameTestOptions.recorderScreen(getProject().getProviders()));
        getGpuRendering().convention(false);
        getCaptureFrameRate().convention(ClientGameTestOptions.captureFrameRate(getProject().getProviders()));
    }

    @Input
    public abstract Property<String> getProfile();

    @Input
    public abstract Property<String> getRecordingAudioDevice();

    @Input
    public abstract Property<String> getRecorderScreen();

    @Input
    public abstract Property<Boolean> getDisableSocialInteractionsToast();

    @Input
    public abstract Property<Boolean> getGpuRendering();

    @Input
    public abstract Property<String> getCaptureFrameRate();

    @OutputFile
    public abstract RegularFileProperty getOptionsFile();

    @TaskAction
    public void writeOptions() {
        ClientGameTestOptions.write(
                getOptionsFile().get().getAsFile().toPath(),
                ClientGameTestOptions.Profile.named(getProfile().get()),
                getRecordingAudioDevice().get(),
                getDisableSocialInteractionsToast().get(),
                getRecorderScreen().get(),
                getGpuRendering().get(),
                ClientGameTestOptions.captureFrameRate(getGpuRendering().get(), getCaptureFrameRate().get())
        );
    }
}
