package io.github.brainage04.minecraftmodconventions.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import io.github.brainage04.minecraftmodconventions.IRecordingSoundExecutor;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.sounds.SoundEngineExecutor;
import net.minecraft.util.thread.BlockableEventLoop;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds a single reusable synchronous request slot to {@link SoundEngineExecutor}. Requests are
 * serviced inside {@code waitForTasks} (called by {@code BlockableEventLoop.managedBlock}, {@code
 * BlockableEventLoop.java:143-147}, only after {@code pollTask()} drains queued work), avoiding
 * {@code ConcurrentLinkedQueue.Node} and AQS waiter allocations on every captured frame while
 * preserving FIFO source-before-render order and executor shutdown/restart.
 */
@Mixin(SoundEngineExecutor.class)
public abstract class RecordingSoundEngineExecutorMixin extends BlockableEventLoop<Runnable>
        implements IRecordingSoundExecutor {
    @Unique private static final int SYNC_IDLE = 0;
    @Unique private static final int SYNC_PENDING = 1;
    @Unique private static final int SYNC_RUNNING = 2;
    @Unique private static final int SYNC_DONE = 3;
    @Unique private static final int SYNC_CANCELLED = 4;

    @Shadow private Thread thread;
    @Shadow private volatile boolean shutdown;

    @Unique private final Object recordingSubmitLock = new Object();
    @Unique private final Object recordingStateLock = new Object();
    @Unique private Thread recordingSoundThread;
    @Unique private boolean recordingShutdown;
    @Unique private volatile int recordingSyncState = SYNC_IDLE;
    @Unique private Runnable recordingSyncTask;
    @Unique private Thread recordingWaiter;
    @Unique private Throwable recordingSyncFailure;

    protected RecordingSoundEngineExecutorMixin(
            final String name, final boolean propagatesCrashes) {
        super(name, propagatesCrashes);
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void recordingRecordInitialThread(final CallbackInfo ci) {
        synchronized (this.recordingStateLock) {
            this.recordingSoundThread = this.thread;
            this.recordingShutdown = this.shutdown;
        }
    }

    @Inject(method = "shutDown", at = @At("HEAD"))
    private void recordingBeginShutdown(final CallbackInfo ci) {
        synchronized (this.recordingStateLock) {
            this.recordingShutdown = true;
        }
    }

    @Inject(method = "shutDown", at = @At("RETURN"))
    private void recordingCancelPendingAfterShutdown(final CallbackInfo ci) {
        Thread waiter = null;
        synchronized (this.recordingStateLock) {
            if (this.recordingSyncState == SYNC_PENDING) {
                this.recordingSyncState = SYNC_CANCELLED;
                this.recordingSyncTask = null;
                waiter = this.recordingWaiter;
                this.recordingWaiter = null;
            }
        }
        if (waiter != null) {
            LockSupport.unpark(waiter);
        }
    }

    @Inject(method = "startUp", at = @At("RETURN"))
    private void recordingRecordRestartedThread(final CallbackInfo ci) {
        synchronized (this.recordingStateLock) {
            this.recordingSoundThread = this.thread;
            this.recordingShutdown = false;
        }
    }

    @WrapWithCondition(
            method = "waitForTasks",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Ljava/util/concurrent/locks/LockSupport;park(Ljava/lang/Object;)V"))
    private boolean recordingShouldPark(final Object blocker) {
        return !this.recordingServiceSyncTask();
    }

    @Unique
    private boolean recordingServiceSyncTask() {
        if (this.recordingSyncState != SYNC_PENDING) {
            return false;
        }
        // Volatile read of recordingSyncState pairs with the caller's write after
        // pendingRunnables.add(...), so
        // pollTask() sees every task submitted before this request and drains them first.
        if (this.pollTask()) {
            return true;
        }
        Runnable task = null;
        Thread cancelledWaiter = null;
        synchronized (this.recordingStateLock) {
            if (this.recordingSyncState == SYNC_PENDING) {
                if (this.shutdown || this.recordingShutdown) {
                    this.recordingSyncState = SYNC_CANCELLED;
                    this.recordingSyncTask = null;
                    cancelledWaiter = this.recordingWaiter;
                    this.recordingWaiter = null;
                } else {
                    this.recordingSyncState = SYNC_RUNNING;
                    task = this.recordingSyncTask;
                    this.recordingSyncTask = null;
                }
            }
        }
        if (cancelledWaiter != null) {
            LockSupport.unpark(cancelledWaiter);
            return true;
        }
        if (task == null) {
            return true;
        }
        Throwable failure = null;
        try {
            task.run();
        } catch (Throwable throwable) {
            failure = throwable;
        } finally {
            final Thread waiter;
            synchronized (this.recordingStateLock) {
                this.recordingSyncFailure = failure;
                this.recordingSyncState = SYNC_DONE;
                waiter = this.recordingWaiter;
                this.recordingWaiter = null;
            }
            if (waiter != null) {
                LockSupport.unpark(waiter);
            }
        }
        return true;
    }

    @Override
    public boolean runAfterQueuedTasks(final Runnable task) {
        if (this.isSameThread()) {
            while (!this.shutdown && this.pollTask()) {}
            if (this.shutdown) {
                return false;
            }
            task.run();
            return true;
        }
        synchronized (this.recordingSubmitLock) {
            final Thread soundThread;
            synchronized (this.recordingStateLock) {
                if (this.shutdown || this.recordingShutdown) {
                    return false;
                }
                soundThread = this.recordingSoundThread;
                if (soundThread == null) {
                    return false;
                }
                this.recordingSyncTask = task;
                this.recordingWaiter = Thread.currentThread();
                this.recordingSyncFailure = null;
                this.recordingSyncState = SYNC_PENDING;
            }
            LockSupport.unpark(soundThread);

            boolean interrupted = false;
            int state;
            while ((state = this.recordingSyncState) == SYNC_PENDING || state == SYNC_RUNNING) {
                if (Thread.interrupted()) {
                    interrupted = true;
                }
                LockSupport.park(this);
            }

            final Throwable failure;
            synchronized (this.recordingStateLock) {
                failure = this.recordingSyncFailure;
                this.recordingSyncFailure = null;
                this.recordingSyncTask = null;
                this.recordingWaiter = null;
                this.recordingSyncState = SYNC_IDLE;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
            if (state == SYNC_CANCELLED) {
                return false;
            }
            if (failure != null) {
                rethrow(failure);
            }
            return true;
        }
    }

    @Unique
    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void rethrow(final Throwable throwable) throws E {
        throw (E) throwable;
    }
}
