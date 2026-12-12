package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.gradle.api.GradleException;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Measures effective unique frame rate of a recorded MP4 using {@code ffmpeg -vf mpdecimate} so
 * software-crawl captures (many duplicated frames inside a 30 fps container) are immediately visible
 * in recording metadata and can be rejected by an automated quality gate.
 */
final class EffectiveFrameRate {
    /**
     * Optional environment variable setting the minimum effective unique FPS required for a
     * recording to pass. Unset, blank, {@code 0}, {@code false}, or {@code off} records the metric
     * without failing the Gradle task (standalone {@code scripts/verify_recording.py} enforces
     * {@value #DEFAULT_SHOWCASE_MIN_UNIQUE_FPS} fps by default).
     */
    static final String MIN_UNIQUE_FPS_ENV = "GTR_RECORDING_MIN_UNIQUE_FPS";

    /** Default minimum effective unique FPS enforced for showcase recordings. */
    static final double DEFAULT_SHOWCASE_MIN_UNIQUE_FPS = 12.0;

    private static final Pattern PROGRESS_FRAME = Pattern.compile("(?m)^frame=\\s*(\\d+)\\s*$");

    record Measurement(
            long totalFrames,
            long uniqueFrames,
            double rawDurationSeconds,
            double durationSeconds,
            double nominalFps,
            double rawEffectiveUniqueFps,
            double effectiveUniqueFps,
            double uniqueFrameRatio
    ) {}

    private EffectiveFrameRate() {}

    static List<String> mpdecimateCommand(String videoPath) {
        return List.of(
                "ffmpeg", "-v", "error", "-i", videoPath,
                "-vf", "mpdecimate", "-fps_mode", "vfr",
                "-progress", "pipe:1", "-f", "null", "-"
        );
    }

    static List<String> frameCountCommand(String videoPath) {
        return List.of(
                "ffprobe", "-v", "error", "-count_frames", "-select_streams", "v:0",
                "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", videoPath
        );
    }

    static List<String> durationCommand(String videoPath) {
        return List.of(
                "ffprobe", "-v", "error", "-select_streams", "v:0",
                "-show_entries", "stream=duration", "-of", "csv=p=0", videoPath
        );
    }

    static long parseProgressFrames(String progressOutput) {
        if (progressOutput == null || progressOutput.isBlank()) {
            throw new IllegalArgumentException("ffmpeg mpdecimate produced no progress output");
        }
        Matcher matcher = PROGRESS_FRAME.matcher(progressOutput);
        long last = -1L;
        while (matcher.find()) {
            last = Long.parseLong(matcher.group(1));
        }
        if (last < 0L) {
            throw new IllegalArgumentException("ffmpeg mpdecimate output contained no frame count");
        }
        return last;
    }

    static Measurement compute(long totalFrames, long uniqueFrames, double durationSeconds) {
        if (totalFrames <= 0L) {
            throw new IllegalArgumentException("totalFrames must be positive: " + totalFrames);
        }
        if (uniqueFrames < 0L || uniqueFrames > totalFrames) {
            throw new IllegalArgumentException(
                    "uniqueFrames (" + uniqueFrames + ") must be between 0 and totalFrames (" + totalFrames + ")");
        }
        if (!Double.isFinite(durationSeconds) || durationSeconds <= 0.0) {
            throw new IllegalArgumentException("durationSeconds must be positive: " + durationSeconds);
        }
        double rawUniqueFps = uniqueFrames / durationSeconds;
        double nominalFps = round2(totalFrames / durationSeconds);
        double effectiveUniqueFps = round2(rawUniqueFps);
        double uniqueRatio = round4(uniqueFrames / (double) totalFrames);
        return new Measurement(
                totalFrames,
                uniqueFrames,
                durationSeconds,
                round3(durationSeconds),
                nominalFps,
                rawUniqueFps,
                effectiveUniqueFps,
                uniqueRatio
        );
    }

    static Double parseMinUniqueFps(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.strip();
        if (trimmed.isEmpty()
                || trimmed.equalsIgnoreCase("false")
                || trimmed.equalsIgnoreCase("off")
                || trimmed.equalsIgnoreCase("no")
                || trimmed.equals("0")
                || trimmed.equals("0.0")) {
            return null;
        }
        double value;
        try {
            value = Double.parseDouble(trimmed);
        } catch (NumberFormatException exception) {
            throw new GradleException(
                    MIN_UNIQUE_FPS_ENV + " must be a non-negative number or false/off, not '" + raw + "'");
        }
        if (!Double.isFinite(value) || value < 0.0) {
            throw new GradleException(
                    MIN_UNIQUE_FPS_ENV + " must be a non-negative finite number, not '" + raw + "'");
        }
        return value == 0.0 ? null : value;
    }

    static String uniqueFpsFailure(Measurement measurement, Double minUniqueFps, String probeError) {
        if (minUniqueFps == null) {
            return null;
        }
        if (measurement == null) {
            String reason = probeError == null || probeError.isBlank() ? "" : ": " + probeError;
            return "Effective unique FPS could not be measured (gate requires >= "
                    + String.format(Locale.ROOT, "%.1f", minUniqueFps) + " fps)" + reason + ".";
        }
        if (measurement.rawEffectiveUniqueFps() < minUniqueFps) {
            return String.format(
                    Locale.ROOT,
                    "Effective unique FPS %.3f (%d/%d unique frames over %.3fs) is below the %.1f fps minimum.",
                    measurement.rawEffectiveUniqueFps(),
                    measurement.uniqueFrames(),
                    measurement.totalFrames(),
                    measurement.rawDurationSeconds(),
                    minUniqueFps
            );
        }
        return null;
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }
}
