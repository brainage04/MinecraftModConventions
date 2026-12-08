package io.github.brainage04.fixture;

import java.util.concurrent.atomic.AtomicInteger;

public final class BuildCount {
    public static final AtomicInteger BUILDS = new AtomicInteger();

    private BuildCount() {}
}
