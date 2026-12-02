package io.github.brainage04.minecraftmodconventions;

import java.lang.management.ManagementFactory;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Measures the heap a step allocates on the calling thread, the one way every "allocates nothing" test here measures.
 *
 * <p>The step runs {@link #WARM_UP_CALLS} times first, so the JIT has compiled it and every class it needs is loaded.
 * The thread's allocation counter is then read {@link #WARM_UP_READS} times, so the first reads' own bookkeeping is
 * not charged to the loop. A round is {@link #MEASURED_CALLS} calls between two reads, minus what two reads cost
 * (measured in the same round). The probe takes {@link #ROUNDS} rounds and asserts the smallest is 0, so a stray
 * allocation by the JVM in one round does not fail a step that allocates nothing, while a step that allocates on
 * every call fails every round. The message carries every round's raw counter values.
 */
final class AllocationProbe {
    static final int WARM_UP_CALLS = 20_000;
    static final int WARM_UP_READS = 16;
    static final int MEASURED_CALLS = 3_000;
    static final int ROUNDS = 5;

    private AllocationProbe() {
    }

    /** Asserts {@code step} allocates no heap over {@link #MEASURED_CALLS} calls, in the best of {@link #ROUNDS} rounds. */
    static void assertAllocatesNothing(String what, Runnable step) {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(threads.isThreadAllocatedMemorySupported(), "this JVM cannot count a thread's allocation");
        if (!threads.isThreadAllocatedMemoryEnabled()) {
            threads.setThreadAllocatedMemoryEnabled(true);
        }
        long thread = Thread.currentThread().threadId();
        for (int call = 0; call < WARM_UP_CALLS; call++) {
            step.run();
        }
        for (int read = 0; read < WARM_UP_READS; read++) {
            threads.getThreadAllocatedBytes(thread);
        }
        long[] deltas = new long[ROUNDS];
        long[] counters = new long[ROUNDS * 3];
        for (int round = 0; round < ROUNDS; round++) {
            long first = threads.getThreadAllocatedBytes(thread);
            long second = threads.getThreadAllocatedBytes(thread);
            long before = threads.getThreadAllocatedBytes(thread);
            for (int call = 0; call < MEASURED_CALLS; call++) {
                step.run();
            }
            long after = threads.getThreadAllocatedBytes(thread);
            deltas[round] = after - before - (second - first);
            counters[round * 3] = after - before;
            counters[round * 3 + 1] = second - first;
            counters[round * 3 + 2] = deltas[round];
        }
        long least = Arrays.stream(deltas).min().orElseThrow();
        System.out.println("[ALLOCATION_PROBE] " + what + " rounds(loop, read, net)=" + Arrays.toString(counters));
        assertEquals(0L, least, what + ": bytes allocated per round (loop, read, net) " + Arrays.toString(counters));
    }
}
