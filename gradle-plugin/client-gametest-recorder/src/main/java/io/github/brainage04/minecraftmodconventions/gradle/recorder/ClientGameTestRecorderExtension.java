package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.ProjectLayout;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.provider.ProviderFactory;

import javax.inject.Inject;

public abstract class ClientGameTestRecorderExtension {
    public static final String INPUT_OVERLAY_PROPERTY = "inputOverlay";
    public static final String FILM_PROPERTY = "film";

    private final Property<String> runtimeHelperVersion;
    private final Property<String> recordingAudioDeviceProperty;
    private final Property<String> recordingAudioDeviceEnv;
    private final Property<String> managedXvfbEnv;
    private final DirectoryProperty runDir;
    private final Property<Integer> clientStartupTimeoutSeconds;
    private final Property<Boolean> disableUnsecureChatToast;
    private final Property<Boolean> disableSocialInteractionsToast;
    private final Property<Boolean> disableRecipeToasts;
    private final Property<Boolean> disableAdvancementToasts;
    private final Property<Boolean> disableAdvancementChatMessages;
    private final Property<Boolean> inputOverlay;
    private final Provider<Boolean> effectiveInputOverlay;
    private final Property<Boolean> film;
    private final Provider<Boolean> effectiveFilm;
    private final Property<Boolean> realPace;

    @Inject
    public ClientGameTestRecorderExtension(ObjectFactory objects, ProjectLayout layout, ProviderFactory providers) {
        runtimeHelperVersion = objects.property(String.class);
        recordingAudioDeviceProperty = objects.property(String.class).convention("minecraftModConventionsRecordingAudioDevice");
        recordingAudioDeviceEnv = objects.property(String.class).convention("GTR_RECORDING_AUDIO_DEVICE");
        managedXvfbEnv = objects.property(String.class).convention("GTR_RECORDING_MANAGED_XVFB");
        runDir = objects.directoryProperty().convention(layout.getBuildDirectory().dir("run/clientGameTest"));
        clientStartupTimeoutSeconds = objects.property(Integer.class).convention(providers
                .gradleProperty(ClientStartupDeadline.TIMEOUT_PROPERTY)
                .map(value -> Integer.parseInt(value.strip()))
                .orElse(ClientStartupDeadline.DEFAULT_TIMEOUT_SECONDS));
        disableUnsecureChatToast = objects.property(Boolean.class).convention(true);
        disableSocialInteractionsToast = objects.property(Boolean.class).convention(true);
        disableRecipeToasts = objects.property(Boolean.class).convention(true);
        disableAdvancementToasts = objects.property(Boolean.class).convention(true);
        disableAdvancementChatMessages = objects.property(Boolean.class).convention(true);
        inputOverlay = objects.property(Boolean.class).convention(true);
        effectiveInputOverlay = providers
                .gradleProperty(INPUT_OVERLAY_PROPERTY)
                .map(ClientGameTestRecorderPlugin::truthy)
                .orElse(inputOverlay);
        film = objects.property(Boolean.class).convention(false);
        effectiveFilm = providers
                .gradleProperty(FILM_PROPERTY)
                .map(ClientGameTestRecorderPlugin::truthy)
                .orElse(film);
        realPace = objects.property(Boolean.class);
    }

    public Property<String> getRecordingAudioDeviceProperty() {
        return recordingAudioDeviceProperty;
    }

    public Property<String> getRecordingAudioDeviceEnv() {
        return recordingAudioDeviceEnv;
    }

    public Property<String> getManagedXvfbEnv() {
        return managedXvfbEnv;
    }

    public DirectoryProperty getRunDir() {
        return runDir;
    }

    public Property<Integer> getClientStartupTimeoutSeconds() {
        return clientStartupTimeoutSeconds;
    }

    public Property<Boolean> getDisableUnsecureChatToast() {
        return disableUnsecureChatToast;
    }

    public Property<Boolean> getDisableSocialInteractionsToast() {
        return disableSocialInteractionsToast;
    }

    public Property<Boolean> getDisableRecipeToasts() {
        return disableRecipeToasts;
    }

    public Property<Boolean> getDisableAdvancementToasts() {
        return disableAdvancementToasts;
    }

    public Property<Boolean> getDisableAdvancementChatMessages() {
        return disableAdvancementChatMessages;
    }

    public Property<Boolean> getInputOverlay() {
        return inputOverlay;
    }

    Provider<Boolean> effectiveInputOverlay() {
        return effectiveInputOverlay;
    }

    public Property<Boolean> getFilm() {
        return film;
    }

    Provider<Boolean> effectiveFilm() {
        return effectiveFilm;
    }

    /** Without a value, a mod that reads the real clock cannot be recorded. See {@link RealClockCalls}. */
    public Property<Boolean> getRealPace() {
        return realPace;
    }

    public Property<String> getRuntimeHelperVersion() {
        return runtimeHelperVersion;
    }
}
