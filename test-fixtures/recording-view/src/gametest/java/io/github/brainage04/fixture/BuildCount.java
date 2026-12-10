package io.github.brainage04.fixture;

import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.SectionPos;

public final class BuildCount {
    public static final AtomicInteger BUILDS = new AtomicInteger();

    /** Compile tasks created for a section wholly below {@link #belowY}. */
    public static final AtomicInteger BELOW = new AtomicInteger();

    public static volatile int belowY = Integer.MIN_VALUE;

    private BuildCount() {}

    public static void reset() {
        BUILDS.set(0);
        BELOW.set(0);
        belowY = Integer.MIN_VALUE;
    }

    public static void created(long sectionNode) {
        BUILDS.incrementAndGet();
        if (SectionPos.sectionToBlockCoord(SectionPos.y(sectionNode), SectionPos.SECTION_MAX_INDEX) < belowY) {
            BELOW.incrementAndGet();
        }
    }
}
