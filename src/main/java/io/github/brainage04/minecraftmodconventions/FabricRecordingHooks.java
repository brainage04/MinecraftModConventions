package io.github.brainage04.minecraftmodconventions;

import java.util.Properties;

final class FabricRecordingHooks implements RecordingHooks.IRecordingSource {
    @Override
    public int consumeDrawnCaptionId() {
        return ClientGameTestRecordingHud.consumeDrawnCaptionId();
    }

    @Override
    public String caption() {
        return ClientGameTestRecordingHud.caption();
    }

    @Override
    public int pairedServerTick() {
        return RuntimeChecks.pairedServerTick();
    }

    @Override
    public void worldCleared() {
        RuntimeChecks.worldCleared();
    }

    @Override
    public void describe(final Properties evidence) {
        FilmPace.describe(evidence);
    }
}
