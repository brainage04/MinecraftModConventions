package io.github.brainage04.minecraftmodconventions;

/** The recording runtime's view of Fabric's HUD and film checks. */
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
}
