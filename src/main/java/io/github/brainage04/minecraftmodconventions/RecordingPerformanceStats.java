package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class RecordingPerformanceStats {
    private static final double MEBIBYTE = 1024.0 * 1024.0;

    private static final int FRAME_TIME_BUCKETS = 250;

    private static final double MOST_TPS_SHOWN = 99.9;
    private static final double MOST_MSPT_SHOWN = 9999.9;
    static final String WIDEST_SERVER_LINE = serverLine(MOST_TPS_SHOWN, MOST_MSPT_SHOWN, MOST_MSPT_SHOWN);
    static final int MAX_RENDERER_LABEL_CHARS = 44;
    private static final Pattern DRIVER_SUFFIX = Pattern.compile("\\s*/\\s*PCIe\\b");

    private static final String RENDERER_PREFIX = "GPU ";
    private static final String SOFTWARE_SUFFIX = " (SOFTWARE)";
    private static final String ELLIPSIS = "\u2026";
    private static final Pattern SOFTWARE_RENDERER =
            Pattern.compile(
                    "(?i)llvmpipe|mesa offscreen|softpipe|swrast|software rasterizer|microsoft basic render");

    private final long[] frameTimeBuckets = new long[FRAME_TIME_BUCKETS + 1];
    private long frames;
    private long fpsTotal;
    private int fpsMin = Integer.MAX_VALUE;
    private double frameTimeMaxMs;
    private long serverSamples;
    private double msptTotal;
    private double msptMax;
    private double tpsMin = Double.MAX_VALUE;

    private final List<double[]> seconds = new ArrayList<>();

    private double memoryMaxMb;
    private double memoryLimitMb;
    private String renderer = "";
    private boolean softwareRenderer;
    private boolean environmentRecorded;
    private int guiScale = -1;
    private int windowWidth = -1;
    private int windowHeight = -1;
    private int fov = -1;
    private double fovEffectScale = Double.NaN;
    private boolean guiScaleDrifted;
    private int driftedGuiScale = -1;
    private boolean windowSizeDrifted;
    private int driftedWindowWidth = -1;
    private int driftedWindowHeight = -1;
    private boolean fovDrifted;
    private int driftedFov = -1;
    private boolean fovEffectScaleDrifted;
    private double driftedFovEffectScale = Double.NaN;

    synchronized void add(
            final int fps,
            final double frameTimeMs,
            final ServerTickWindow.Reading server,
            final long usedBytes,
            final long maxBytes,
            final int second) {
        this.frames++;
        this.fpsTotal += fps;
        this.fpsMin = Math.min(this.fpsMin, fps);
        this.frameTimeMaxMs = Math.max(this.frameTimeMaxMs, frameTimeMs);
        this.frameTimeBuckets[
                (int) Math.min(FRAME_TIME_BUCKETS, Math.max(0, Math.floor(frameTimeMs)))]++;
        if (server != null) {
            this.serverSamples++;
            this.msptTotal += server.mspt();
            this.msptMax = Math.max(this.msptMax, server.msptMax());
            this.tpsMin = Math.min(this.tpsMin, server.tps());
            if (second >= 0) {
                while (this.seconds.size() <= second) {
                    this.seconds.add(null);
                }
                final double[] worst = this.seconds.get(second);
                if (worst == null) {
                    this.seconds.set(second, new double[] {server.tps(), server.msptMax()});
                } else {
                    worst[0] = Math.min(worst[0], server.tps());
                    worst[1] = Math.max(worst[1], server.msptMax());
                }
            }
        }
        this.memoryMaxMb = Math.max(this.memoryMaxMb, usedBytes / MEBIBYTE);
        this.memoryLimitMb = maxBytes / MEBIBYTE;
    }

    synchronized void recordEnvironment(
            final String rendererName,
            final boolean software,
            final int observedGuiScale,
            final int observedWindowWidth,
            final int observedWindowHeight,
            final int observedFov,
            final double observedFovEffectScale) {
        if (software) {
            this.softwareRenderer = true;
        }
        if (rendererName != null && !rendererName.isBlank() && !rendererName.equals(this.renderer)) {
            this.renderer = rendererName.strip();
            this.softwareRenderer = this.softwareRenderer || software;
        } else if (software && this.renderer.isEmpty()) {
            this.renderer = "CPU";
        }
        if (!this.environmentRecorded) {
            this.environmentRecorded = true;
            this.guiScale = observedGuiScale;
            this.windowWidth = observedWindowWidth;
            this.windowHeight = observedWindowHeight;
            this.fov = observedFov;
            this.fovEffectScale = observedFovEffectScale;
            return;
        }
        if (!this.guiScaleDrifted && observedGuiScale != this.guiScale) {
            this.guiScaleDrifted = true;
            this.driftedGuiScale = observedGuiScale;
        }
        if (!this.windowSizeDrifted
                && (observedWindowWidth != this.windowWidth
                        || observedWindowHeight != this.windowHeight)) {
            this.windowSizeDrifted = true;
            this.driftedWindowWidth = observedWindowWidth;
            this.driftedWindowHeight = observedWindowHeight;
        }
        if (!this.fovDrifted && observedFov != this.fov) {
            this.fovDrifted = true;
            this.driftedFov = observedFov;
        }
        if (!this.fovEffectScaleDrifted
                && Double.doubleToLongBits(observedFovEffectScale)
                        != Double.doubleToLongBits(this.fovEffectScale)) {
            this.fovEffectScaleDrifted = true;
            this.driftedFovEffectScale = observedFovEffectScale;
        }
    }

    static boolean isSoftwareRenderer(final String rendererName) {
        return rendererName != null && SOFTWARE_RENDERER.matcher(rendererName).find();
    }

    static String formatRendererLine(final String rendererName, final boolean software) {
        String cleaned = rendererName == null ? "" : rendererName.strip();
        if (cleaned.isEmpty()) {
            return software ? RENDERER_PREFIX + "CPU" + SOFTWARE_SUFFIX : null;
        }
        // OpenGL drivers add the bus and the CPU's instruction set: "GeForce GTX 1070/PCIe/SSE2".
        final Matcher suffix = DRIVER_SUFFIX.matcher(cleaned);
        if (suffix.find() && suffix.start() > 0) {
            cleaned = cleaned.substring(0, suffix.start());
        }
        if (software) {
            final int paren = cleaned.indexOf(" (");
            if (paren > 0) {
                cleaned = cleaned.substring(0, paren).strip();
            }
            final int maxName =
                    Math.max(
                            1,
                            MAX_RENDERER_LABEL_CHARS
                                    - RENDERER_PREFIX.length()
                                    - SOFTWARE_SUFFIX.length());
            return RENDERER_PREFIX + truncate(cleaned, maxName) + SOFTWARE_SUFFIX;
        }
        final int maxName = Math.max(1, MAX_RENDERER_LABEL_CHARS - RENDERER_PREFIX.length());
        return RENDERER_PREFIX + truncate(cleaned, maxName);
    }

    private static String truncate(final String value, final int maxChars) {
        if (value.length() <= maxChars) {
            return value;
        }
        if (maxChars <= ELLIPSIS.length()) {
            return value.substring(0, maxChars);
        }
        return value.substring(0, maxChars - ELLIPSIS.length()).stripTrailing() + ELLIPSIS;
    }

    /** A line and the same line with the widest numbers it can show. */
    record OverlayLine(String text, String widest) {
        static OverlayLine fixed(final String text) {
            return new OverlayLine(text, text);
        }
    }

    /**
     * The panel's lines. The client's frame rate is only in the log and the summary: a recording renders as fast as its
     * machine can, so that number says nothing about the film.
     */
    static List<OverlayLine> overlayLines(
            final ServerTickWindow.Reading server,
            final boolean serverPaused,
            final long usedBytes,
            final long maxBytes,
            final String rendererLine) {
        final List<OverlayLine> lines = new ArrayList<>();
        if (server != null) {
            lines.add(
                    new OverlayLine(
                            serverLine(server.tps(), server.mspt(), server.msptMax()), WIDEST_SERVER_LINE));
        } else {
            lines.add(OverlayLine.fixed(serverPaused ? "TPS - (paused)" : "TPS -"));
        }
        final String limit = String.format(Locale.ROOT, "%.0f", maxBytes / MEBIBYTE);
        lines.add(
                new OverlayLine(
                        String.format(Locale.ROOT, "heap %.0f/%s MB", usedBytes / MEBIBYTE, limit),
                        "heap " + limit + "/" + limit + " MB"));
        if (rendererLine != null && !rendererLine.isBlank()) {
            lines.add(OverlayLine.fixed(rendererLine));
        }
        return lines;
    }

    private static String serverLine(final double tps, final double mspt, final double msptMax) {
        return String.format(
                Locale.ROOT,
                "TPS %s, mspt %s, max %s",
                shown(tps, MOST_TPS_SHOWN),
                shown(mspt, MOST_MSPT_SHOWN),
                shown(msptMax, MOST_MSPT_SHOWN));
    }

    /** A reading too wide for its column shows as more than the column holds. */
    private static String shown(final double reading, final double most) {
        return reading > most ? ">" + (int) most : String.format(Locale.ROOT, "%.1f", reading);
    }

    synchronized Properties summary() {
        final Properties summary = new Properties();
        if (this.frames == 0) {
            return summary;
        }
        summary.setProperty("perfSampledFrames", Long.toString(this.frames));
        summary.setProperty("perfFpsMean", format(this.fpsTotal / (double) this.frames));
        summary.setProperty("perfFpsMin", Integer.toString(this.fpsMin));
        summary.setProperty("perfFrameTimeP50Ms", Integer.toString(this.percentile(0.5)));
        summary.setProperty("perfFrameTimeP95Ms", Integer.toString(this.percentile(0.95)));
        summary.setProperty("perfFrameTimeMaxMs", format(this.frameTimeMaxMs));
        if (this.serverSamples > 0) {
            summary.setProperty("perfMsptMean", format(this.msptTotal / this.serverSamples));
            summary.setProperty("perfMsptMax", format(this.msptMax));
            summary.setProperty("perfTpsMin", format(this.tpsMin));
            final List<String> tps = new ArrayList<>();
            final List<String> mspt = new ArrayList<>();
            for (double[] second : this.seconds) {
                tps.add(second == null ? "-" : String.format(Locale.ROOT, "%.1f", second[0]));
                mspt.add(second == null ? "-" : String.format(Locale.ROOT, "%.1f", second[1]));
            }
            summary.setProperty("perfTpsMinPerSecond", String.join(" ", tps));
            summary.setProperty("perfMsptMaxPerSecond", String.join(" ", mspt));
        }
        summary.setProperty("perfMemoryMaxMb", format(this.memoryMaxMb));
        summary.setProperty("perfMemoryLimitMb", format(this.memoryLimitMb));
        summary.setProperty(
                "perfOverlayStandardVersion", ShowcaseStandard.OVERLAY_STANDARD_VERSION);
        if (!this.renderer.isEmpty() || this.softwareRenderer) {
            summary.setProperty("perfRenderer", this.renderer.isEmpty() ? "CPU" : this.renderer);
            summary.setProperty("perfSoftwareRenderer", Boolean.toString(this.softwareRenderer));
        }
        if (this.environmentRecorded) {
            if (this.guiScale >= 0) {
                summary.setProperty("perfGuiScale", Integer.toString(this.guiScale));
            }
            if (this.windowWidth > 0 && this.windowHeight > 0) {
                summary.setProperty("perfWindowWidth", Integer.toString(this.windowWidth));
                summary.setProperty("perfWindowHeight", Integer.toString(this.windowHeight));
            }
            if (this.fov > 0) {
                summary.setProperty("perfFov", Integer.toString(this.fov));
            }
            if (Double.isFinite(this.fovEffectScale)) {
                summary.setProperty("perfFovEffectScale", format(this.fovEffectScale));
            }
            final List<String> drifts = new ArrayList<>();
            if (this.guiScaleDrifted) {
                drifts.add("guiScale:" + this.guiScale + "->" + this.driftedGuiScale);
            }
            if (this.windowSizeDrifted) {
                drifts.add(
                        "window:"
                                + this.windowWidth
                                + "x"
                                + this.windowHeight
                                + "->"
                                + this.driftedWindowWidth
                                + "x"
                                + this.driftedWindowHeight);
            }
            if (this.fovDrifted) {
                drifts.add("fov:" + this.fov + "->" + this.driftedFov);
            }
            if (this.fovEffectScaleDrifted) {
                drifts.add(
                        "fovEffectScale:"
                                + format(this.fovEffectScale)
                                + "->"
                                + format(this.driftedFovEffectScale));
            }
            summary.setProperty("perfSettingsConsistent", Boolean.toString(drifts.isEmpty()));
            if (!drifts.isEmpty()) {
                summary.setProperty("perfSettingsDrift", String.join(", ", drifts));
            }
        }
        return summary;
    }

    private int percentile(final double share) {
        final long wanted = (long) Math.ceil(share * this.frames);
        long seen = 0;
        for (int millis = 0; millis <= FRAME_TIME_BUCKETS; millis++) {
            seen += this.frameTimeBuckets[millis];
            if (seen >= wanted) {
                return millis + 1;
            }
        }
        return FRAME_TIME_BUCKETS;
    }

    private static String format(final double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }
}
