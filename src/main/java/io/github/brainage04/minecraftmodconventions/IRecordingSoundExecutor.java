package io.github.brainage04.minecraftmodconventions;

/**
 * Allocation-free synchronous handoff onto {@link net.minecraft.client.sounds.SoundEngineExecutor},
 * serviced on the sound thread after previously queued tasks finish.
 */
public interface IRecordingSoundExecutor {
    /**
     * Runs {@code task} on the sound thread after all tasks already queued on this executor have
     * finished, waiting until it completes. Returns {@code false} when the executor is shut down
     * before {@code task} runs.
     */
    boolean runAfterQueuedTasks(Runnable task);
}
