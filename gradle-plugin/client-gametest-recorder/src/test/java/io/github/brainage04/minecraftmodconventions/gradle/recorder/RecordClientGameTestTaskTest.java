package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class RecordClientGameTestTaskTest {
    @Test
    void completeCaptureHasNoRecordingFailures() {
        assertTrue(RecordClientGameTestTask.recordingFailureMessages(
                0,
                true,
                true,
                false,
                255,
                true,
                true,
                true,
                "build/run/clientGameTest"
        ).isEmpty());
    }

    @Test
    void captureQueuesEncodedPacketsWhileRawCaptureWritesBlock() {
        List<String> command = RecordClientGameTestTask.captureCommand(
                "30", "1920x1080", ":90", "sink.monitor", "progress.txt", "audio.txt", "raw.mkv", 0, 0,
                RecordClientGameTestTask.videoEncoder("libx264"));

        // An option after the last input and before the output file applies to the output (the muxer queue).
        int output = command.size() - 1;
        assertEquals("raw.mkv", command.get(output));
        int lastInput = command.lastIndexOf("-i");
        int queue = command.subList(lastInput, output).lastIndexOf("-thread_queue_size") + lastInput;
        assertTrue(queue > lastInput, "the raw capture output must set its own -thread_queue_size");
        int packets = Integer.parseInt(command.get(queue + 1));
        // A one-second journal wait (about 50 packets) already froze x11grab with ffmpeg's default of 8;
        // the worst observed wait was about 12 s.
        assertTrue(packets >= 50 * 60, "muxer queue must absorb at least a minute of blocked writes: " + packets);
    }

    @Test
    void aRecordingCapturesTheGameWhenTheSourceIsNotSet() {
        // The default is read through capturesGame, so flipping it back to x11grab fails here.
        assertEquals("game", RecordClientGameTestTask.DEFAULT_CAPTURE_SOURCE);
        assertTrue(RecordClientGameTestTask.capturesGame(RecordClientGameTestTask.DEFAULT_CAPTURE_SOURCE));
    }

    @Test
    void aGameTakeRendersItsOwnSoundAndNeedsNoPulseAudioSink() {
        RecordClientGameTestTask.AudioRoute game = RecordClientGameTestTask.audioRoute(
                true, "gametest_recorder_1", "mmc.recorder.take.1", "/tmp/take-alsoft.conf");

        assertFalse(game.virtualSink(), "a game take must not create a PulseAudio sink");
        assertEquals("loopback", game.route());
        assertEquals("openal-soft loopback", game.source());
        assertNull(game.sink());
        assertTrue(game.environment().isEmpty(),
                "a game take must not steer OpenAL at PulseAudio: " + game.environment());
    }

    @Test
    void aScreenGrabRecordsTheIsolatedSinksMonitor() {
        RecordClientGameTestTask.AudioRoute grab = RecordClientGameTestTask.audioRoute(
                false, "gametest_recorder_1", "mmc.recorder.take.1", "/tmp/take-alsoft.conf");

        assertTrue(grab.virtualSink());
        assertEquals("virtual", grab.route());
        assertEquals("gametest_recorder_1.monitor", grab.source());
        assertEquals("gametest_recorder_1", grab.sink());
        assertEquals("/tmp/take-alsoft.conf", grab.environment().get("ALSOFT_CONF"));
        assertEquals("pulse", grab.environment().get("ALSOFT_DRIVERS"));
        assertEquals("gametest_recorder_1", grab.environment().get("PULSE_SINK"));
        assertEquals("application.id=mmc.recorder.take.1", grab.environment().get("PULSE_PROP"));
        assertEquals("gametest_recorder_1", grab.environment().get("GTR_RECORDING_AUDIO_DEVICE"));
    }

    @Test
    void aCaptureThatStoppedFailsTheTakeNamingTheCause() {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("gameCaptureFrames", "400");
        assertNull(RecordClientGameTestTask.gameCaptureFailure(evidence));
        assertNull(RecordClientGameTestTask.captureFailureMessage(null));

        // A window or fullscreen change re-allocates the main target, and beforePresent then captures nothing for
        // the rest of the take: the boundaries carry the reason and the take must fail with it.
        evidence.put("gameCaptureFailure", "The client's frame is 1280x720, not the recording's 1920x1080");
        String failure = RecordClientGameTestTask.captureFailureMessage(
                RecordClientGameTestTask.gameCaptureFailure(evidence));
        assertTrue(failure.contains("1280x720"), failure);
        assertTrue(failure.contains("failed"), failure);
    }

    @Test
    void aFirstFrameThatNeverCameNamesTheClientsReason() {
        assertEquals("ffmpeg did not report an encoded video frame before world entry.",
                RecordClientGameTestTask.noFrameMessage(null));

        String message = RecordClientGameTestTask.noFrameMessage(
                "The client's frame is 1280x720, not the recording's 1920x1080");
        assertTrue(message.contains("did not report an encoded video frame"), message);
        assertTrue(message.contains("1280x720"), message);
    }

    @Test
    void theCaptureClockIsMovedIntoPlaceWholeRatherThanWrittenInPlace(@TempDir Path dir) throws IOException {
        Path clock = dir.resolve("take.clock");

        RecordClientGameTestTask.writeAtomically(clock, "1794499511733333 30 1920 1080");
        assertEquals("1794499511733333 30 1920 1080", Files.readString(clock));
        assertFalse(Files.exists(dir.resolve("take.clock.tmp")), "the temporary file must not be left beside the clock");
        Object inode = Files.getAttribute(clock, "unix:ino");

        // A second write replaces the file instead of writing into it, so a reader never sees a length-0 file or a
        // prefix: the client polls the clock every 50 ms and parses whatever it reads.
        RecordClientGameTestTask.writeAtomically(clock, "1794499511733333 60 1280 720");
        assertEquals("1794499511733333 60 1280 720", Files.readString(clock));
        assertNotEquals(inode, Files.getAttribute(clock, "unix:ino"));
        assertFalse(Files.exists(dir.resolve("take.clock.tmp")));
    }

    @Test
    void theGameCaptureHoldsFewRawFramesSoItsInputQueueStaysSmall() {
        List<String> command = RecordClientGameTestTask.gameCaptureCommand(30, "1920x1080", 53_834_985_352L,
                "video.fifo", "audio.fifo", "progress.txt", "audio.txt", "raw.mkv",
                RecordClientGameTestTask.videoEncoder("libx264"));

        // One rawvideo packet is one whole frame, so the video input's queue bounds what a slow encoder holds:
        // four 1920x1080 RGBA frames are 33 MB, where ffmpeg's 64 would be over 500 MB.
        int videoInput = command.indexOf("-i");
        int audioInput = command.lastIndexOf("-i");
        int videoQueue = command.subList(0, videoInput).lastIndexOf("-thread_queue_size");
        assertEquals(4, Integer.parseInt(command.get(videoQueue + 1)));
        // The sound input keeps its queue: one packet there is a few milliseconds of samples.
        int audioQueue = command.subList(videoInput, audioInput).lastIndexOf("-thread_queue_size");
        assertEquals(1024, Integer.parseInt(command.get(audioQueue + videoInput + 1)));
    }

    @Test
    void theScreenGrabHasNoVideoInputQueueToGrow() {
        List<String> command = RecordClientGameTestTask.captureCommand(
                "30", "1920x1080", ":90", "sink.monitor", "progress.txt", "audio.txt", "raw.mkv", 0, 0,
                RecordClientGameTestTask.videoEncoder("libx264"));

        assertFalse(command.subList(0, command.indexOf("-i")).contains("-thread_queue_size"),
                "x11grab's own queue must stay at ffmpeg's default: " + command);
    }

    @Test
    void theCaptureStartsAtTheClientsWindowRatherThanTheDisplayOrigin() {
        List<String> command = RecordClientGameTestTask.captureCommand(
                "30", "1920x1080", ":1", "sink.monitor", "progress.txt", "audio.txt", "raw.mkv", 320, 180,
                RecordClientGameTestTask.videoEncoder("libx264"));

        assertEquals(":1.0+320,180", command.get(command.indexOf("-i") + 1));
        assertEquals("1920x1080", command.get(command.indexOf("-video_size") + 1));
    }

    @Test
    void aRecordingCapturesTheGameUnlessAskedForAScreenGrab() {
        assertTrue(RecordClientGameTestTask.capturesGame("game"));
        assertFalse(RecordClientGameTestTask.capturesGame("x11grab"));
        assertThrows(GradleException.class, () -> RecordClientGameTestTask.capturesGame("pipewire"));
    }

    @Test
    void theGameCaptureStartsOnAWholeFrameOfTheEpoch() {
        assertEquals(53_834_985_352L, RecordClientGameTestTask.captureStartFrames(1_794_499_511_700_001L, 30));
        assertEquals(53_834_985_351L, RecordClientGameTestTask.captureStartFrames(1_794_499_511_700_000L, 30));
    }

    @Test
    void theGameCaptureShiftsBothPipesToTheEpochInWholeFramesAndSamples() {
        List<String> command = RecordClientGameTestTask.gameCaptureCommand(30, "1920x1080", 53_834_985_352L,
                "video.fifo", "audio.fifo", "progress.txt", "audio.txt", "raw.mkv",
                RecordClientGameTestTask.videoEncoder("h264_nvenc"));

        assertEquals("video.fifo", command.get(command.indexOf("-i") + 1));
        assertEquals("audio.fifo", command.get(command.lastIndexOf("-i") + 1));
        assertEquals("rgba", command.get(command.indexOf("-pix_fmt") + 1));
        // The GPU reads a frame back bottom row first.
        assertEquals("vflip,setpts=PTS+53834985352", command.get(command.indexOf("-vf") + 1));
        // 48 000 / 30 = 1600 samples a frame.
        assertEquals("asetpts=PTS+" + 53_834_985_352L * 1600, command.get(command.indexOf("-af") + 1));
        assertEquals("h264_nvenc", command.get(command.indexOf("-c:v") + 1));
        assertEquals("raw.mkv", command.getLast());
    }

    @Test
    void theCaptureEncodesOnTheCardsEncoderWhenAskedAndOnTheCpuOtherwise() {
        List<String> nvenc = RecordClientGameTestTask.captureCommand(
                "60", "1920x1080", ":1", "sink.monitor", "progress.txt", "audio.txt", "raw.mkv", 0, 0,
                RecordClientGameTestTask.videoEncoder("h264_nvenc"));

        assertEquals("h264_nvenc", nvenc.get(nvenc.indexOf("-c:v") + 1));
        // NVENC converts the capture's frames itself, so the CPU does no pixel format conversion.
        assertFalse(nvenc.contains("-pix_fmt"));
        List<String> x264 = RecordClientGameTestTask.videoEncoder("libx264");
        assertEquals("libx264", x264.get(1));
        assertTrue(x264.contains("-tune") && "zerolatency".equals(x264.get(x264.indexOf("-tune") + 1)),
                "live libx264 capture must use -tune zerolatency so ffmpeg drains the audio pipe continuously: " + x264);
        assertThrows(GradleException.class, () -> RecordClientGameTestTask.videoEncoder("hevc_vaapi"));
    }

    @Test
    void theEncoderProbeEncodesOneFrameWithTheCapturesOwnOptions() {
        List<String> encoder = RecordClientGameTestTask.videoEncoder("h264_nvenc");
        List<String> probe = RecordClientGameTestTask.encoderProbeCommand(encoder);

        assertEquals("ffmpeg", probe.getFirst());
        assertEquals("1", probe.get(probe.indexOf("-frames:v") + 1));
        assertEquals(encoder, probe.subList(probe.indexOf("-c:v"), probe.indexOf("-c:v") + encoder.size()));
        assertEquals(List.of("-f", "null", "-"), probe.subList(probe.size() - 3, probe.size()));
    }

    @Test
    void aHostWithoutTheEncoderFailsNamingItBeforeTheClientStarts() {
        assertNull(RecordClientGameTestTask.encoderProbeFailure("h264_nvenc", 0, ""));
        String failure = RecordClientGameTestTask.encoderProbeFailure("h264_nvenc", 187,
                "[h264_nvenc @ 0x5581] Cannot load libcuda.so.1\n");

        assertTrue(failure.contains("cannot encode with h264_nvenc"), failure);
        assertTrue(failure.contains("Cannot load libcuda.so.1"), failure);
        assertTrue(failure.contains("the client was not started"), failure);
        assertTrue(failure.contains("Unset GTR_RECORDING_VIDEO_ENCODER"), failure);
    }

    @Test
    void theProbeFailsOnAnEncoderFfmpegLacksAndPassesOnLibx264() throws IOException, InterruptedException {
        assumeTrue(TornFramesTest.ffmpegAvailable(), "ffmpeg is not installed");
        Process missing = new ProcessBuilder(RecordClientGameTestTask.encoderProbeCommand(
                List.of("-c:v", "no_such_encoder"))).redirectErrorStream(true).start();
        String output = new String(missing.getInputStream().readAllBytes());
        int status = missing.waitFor();
        String failure = RecordClientGameTestTask.encoderProbeFailure("no_such_encoder", status, output);
        assertTrue(failure != null && failure.contains("no_such_encoder"), output);

        Process libx264 = new ProcessBuilder(RecordClientGameTestTask.encoderProbeCommand(
                RecordClientGameTestTask.videoEncoder("libx264"))).redirectErrorStream(true).start();
        String libx264Output = new String(libx264.getInputStream().readAllBytes());
        assertEquals(0, libx264.waitFor(), libx264Output);
    }

    @Test
    void aCaptureAbove30FramesASecondFailsOnTheVirtualDisplayBeforeTheClientStarts() {
        String failure = RecordClientGameTestTask.captureRateFailure(60, null, "display :1 is in use by another recording");

        assertTrue(failure.contains("GTR_RECORDING_FPS=60 needs a recording display on the card"), failure);
        assertTrue(failure.contains("display :1 is in use by another recording"), failure);
        assertTrue(failure.contains("The client was not started"), failure);
        assertNull(RecordClientGameTestTask.captureRateFailure(60, ":1", null));
        assertNull(RecordClientGameTestTask.captureRateFailure(30, null, null));
    }

    @Test
    void onlyACardTakeIsCheckedForTornFrames() {
        AtomicBoolean checked = new AtomicBoolean();
        assertEquals(List.of(), RecordClientGameTestTask.tornFramesToReplace(false, 10, 100, () -> {
            checked.set(true);
            return List.of(15);
        }));
        assertFalse(checked.get(), "the virtual display's take must not run the mask pass");

        // Raw frames 5 and 120 lie outside the kept range [10, 100); raw frame 15 is frame 5 of the saved video.
        assertEquals(List.of(5, 89), RecordClientGameTestTask.tornFramesToReplace(true, 10, 100,
                () -> List.of(5, 15, 99, 120)));
    }

    @Test
    void aTornFrameLeftAfterTheRepairFailsUnlessTheCheckIsSetToWarn() {
        assertTrue(RecordClientGameTestTask.failsOnTornFrames("fail"));
        assertFalse(RecordClientGameTestTask.failsOnTornFrames("warn"));
        assertThrows(GradleException.class, () -> RecordClientGameTestTask.failsOnTornFrames("off"));
    }

    @Test
    void limitedJobCgroupIsProtectedUpToItsLimitAndRestored(@TempDir Path root) throws IOException {
        Path procSelfCgroup = Files.writeString(root.resolve("cgroup"), "0::/heavy.slice/heavy-1-42.scope\n");
        Path cgroup = Files.createDirectories(root.resolve("fs/heavy.slice/heavy-1-42.scope"));
        Files.writeString(cgroup.resolve("memory.max"), "9663676416\n");
        Files.writeString(cgroup.resolve("memory.low"), "0\n");

        assertEquals(cgroup, RecordClientGameTestTask.ownCgroup(procSelfCgroup, root.resolve("fs")));
        String previous = RecordClientGameTestTask.protectMemory(cgroup);
        assertEquals("0", previous);
        assertEquals("9663676416", Files.readString(cgroup.resolve("memory.low")));

        RecordClientGameTestTask.restoreMemoryLow(cgroup, previous);
        assertEquals("0", Files.readString(cgroup.resolve("memory.low")));
    }

    @Test
    void unlimitedCgroupIsLeftAlone(@TempDir Path cgroup) throws IOException {
        Files.writeString(cgroup.resolve("memory.max"), "max\n");
        Files.writeString(cgroup.resolve("memory.low"), "0\n");

        assertNull(RecordClientGameTestTask.protectMemory(cgroup));
        assertEquals("0\n", Files.readString(cgroup.resolve("memory.low")));
        assertNull(RecordClientGameTestTask.protectMemory(cgroup.resolve("missing")));
    }

    @Test
    void theFlipbookScriptReachesPythonOnStandardInputWithTheThreeFiles() {
        assertEquals(List.of("python3", "-", "/r/film.mp4", "/r/film.events.jsonl", "/r/film.json"),
                RecordClientGameTestTask.flipbookCommand(
                        new File("/r/film.mp4"), new File("/r/film.events.jsonl"), new File("/r/film.json")));
    }

    @Test
    void aFlipbookRuleFailureIsEveryOutputLineThatNamesARuleAndNoOtherLine() {
        String output = "flipbook: 3 images, index /r/index.md\n"
                + "R3 FAIL stage a: frames 10-39 identical (30 frames, limit 15), not covered by a declared hold\n"
                + "R2 FAIL stage b: the film ends at 1.33 s, 0.00 s after its end marker, it needs 0.20 s\n";

        assertEquals(List.of(
                        "R3 FAIL stage a: frames 10-39 identical (30 frames, limit 15), not covered by a declared hold",
                        "R2 FAIL stage b: the film ends at 1.33 s, 0.00 s after its end marker, it needs 0.20 s"),
                RecordClientGameTestTask.flipbookRuleFailures(output));
        assertEquals(List.of(), RecordClientGameTestTask.flipbookRuleFailures("flipbook: 3 images, index /r/index.md"));
    }

    @Test
    void aFlipbookCheckerThatExitsCleanLeavesTheTakeAccepted() {
        assertEquals(List.of(), RecordClientGameTestTask.flipbookFailures(0, "flipbook: 3 images, index /r/index.md"));
    }

    @Test
    void aFlipbookCheckerThatExitsWithAnotherStatusFailsTheTakeNamingTheStatusAndItsLastLine() {
        List<String> failures = RecordClientGameTestTask.flipbookFailures(1, "Traceback (most recent call last):\nFileNotFoundError: ffprobe");

        assertEquals(1, failures.size());
        assertTrue(failures.get(0).contains("status 1"), failures.get(0));
        assertTrue(failures.get(0).contains("FileNotFoundError: ffprobe"), failures.get(0));
        assertTrue(failures.get(0).contains(RecordClientGameTestTask.FLIPBOOK_ENV), failures.get(0));
    }

    @Test
    void aFlipbookCheckerThatExitsWithNoOutputStillFailsTheTake() {
        List<String> failures = RecordClientGameTestTask.flipbookFailures(127, "");

        assertEquals(1, failures.size());
        assertTrue(failures.get(0).contains("status 127"), failures.get(0));
    }

    @Test
    void aFlipbookRuleFailureStatusWithNoRecognisedRuleLineFailsTheTakeNamingStatusThree() {
        List<String> failures = RecordClientGameTestTask.flipbookFailures(
                RecordClientGameTestTask.FLIPBOOK_RULE_FAILURE_STATUS, "flipbook: 3 images, index /r/index.md");

        assertEquals(1, failures.size());
        assertTrue(failures.get(0).contains("status 3"), failures.get(0));
    }

    @Test
    void aFlipbookRuleFailureStatusWithRuleLinesFailsTheTakeWithThoseLines() {
        String rule = "R2 FAIL stage b: the film ends at 1.33 s, 0.00 s after its end marker, it needs 0.20 s";

        assertEquals(List.of(rule), RecordClientGameTestTask.flipbookFailures(
                RecordClientGameTestTask.FLIPBOOK_RULE_FAILURE_STATUS, "flipbook: 3 images\n" + rule));
    }

    @Test
    void aFlipbookThatCouldNotRunFailsTheTakeNamingTheReasonAndTheOptOut() {
        String message = RecordClientGameTestTask.flipbookNotRun("the video was not saved");

        assertTrue(message.contains("the video was not saved"), message);
        assertTrue(message.contains("R2 and R3"), message);
        assertTrue(message.contains(RecordClientGameTestTask.FLIPBOOK_ENV + "=false"), message);
    }

    @Test
    void healthyOrAbsentGameSoundTelemetryPasses() {
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(Map.of()));

        Map<String, Object> healthy = new LinkedHashMap<>();
        healthy.put("captureStartUs", 1_796_062_927_166_666L);
        healthy.put("selectedStartEpochSeconds", 1_796_062_933.7);
        healthy.put("selectedEndExclusiveEpochSeconds", 1_796_063_026.033);
        healthy.put("gameSoundMaxRenderBatchMs", "12.500");
        healthy.put("gameSoundLongRenderBatches", "");
        healthy.put("gameSoundLongRenderBatchesOmitted", "0");
        healthy.put("gameSoundDroppedFrames", "0");
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(healthy));

        // Exactly on the 40 ms threshold inside the kept interval still passes (1920 frames = 40.000 ms).
        Map<String, Object> atLimit = new LinkedHashMap<>(healthy);
        atLimit.put("gameSoundMaxRenderBatchMs", "40.000");
        atLimit.put("gameSoundLongRenderBatches", "400000:1920:1");
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(atLimit));
    }

    @Test
    void keptStallsOnlyFailForSourceStartsOrTheHardLimit() {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("gameSoundMaxRenderBatchMs", "67.000");
        evidence.put("gameSoundLongRenderBatches", "1000:3216:0");
        evidence.put("gameSoundLongRenderBatchesOmitted", "0");
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(evidence));

        evidence.put("gameSoundLongRenderBatches", "1000:3216:2");
        List<String> startedFailures = RecordClientGameTestTask.gameSoundFailures(evidence);
        assertEquals(1, startedFailures.size());
        assertTrue(startedFailures.get(0).contains("2 sound source(s) started"), startedFailures.get(0));

        evidence.put("gameSoundMaxRenderBatchMs", "250.000");
        evidence.put("gameSoundLongRenderBatches", "1000:12000:0");
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(evidence));

        evidence.put("gameSoundMaxRenderBatchMs", "250.021");
        evidence.put("gameSoundLongRenderBatches", "1000:12001:0");
        List<String> hardFailures = RecordClientGameTestTask.gameSoundFailures(evidence);
        assertEquals(1, hardFailures.size());
        assertTrue(hardFailures.get(0).contains("0 sound source(s) started"), hardFailures.get(0));

        evidence.put("gameSoundMaxRenderBatchMs", "67.000");
        evidence.put("gameSoundLongRenderBatches", "1000:3216:0");
        evidence.put("gameSoundLongRenderBatchesOmitted", "1");
        List<String> omittedFailures = RecordClientGameTestTask.gameSoundFailures(evidence);
        assertEquals(1, omittedFailures.size());
        assertTrue(omittedFailures.get(0).contains("omitted 1"), omittedFailures.get(0));
    }

    @Test
    void aLongRenderBatchWhollyBeforeTheKeptIntervalPassesWhileTheSameBatchInsideFails() {
        // Selected start is 6.533334 s after captureStartUs (~sample 313600); end is ~sample 4745585.
        Map<String, Object> beforeKept = new LinkedHashMap<>();
        beforeKept.put("captureStartUs", 1_796_062_927_166_666L);
        beforeKept.put("selectedStartEpochSeconds", 1_796_062_933.7);
        beforeKept.put("selectedEndExclusiveEpochSeconds", 1_796_063_026.033);
        beforeKept.put("gameSoundMaxRenderBatchMs", "200.000");
        // Sample range [10000, 19600) ends wholly before sample 313600 (pre-world startup).
        beforeKept.put("gameSoundLongRenderBatches", "10000:9600:1");
        beforeKept.put("gameSoundLongRenderBatchesOmitted", "0");
        beforeKept.put("gameSoundDroppedFrames", "0");
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(beforeKept));

        // A batch wholly after selectedEndExclusiveEpochSeconds also passes.
        Map<String, Object> afterKept = new LinkedHashMap<>(beforeKept);
        afterKept.put("gameSoundLongRenderBatches", "4746000:9600:1");
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(afterKept));

        // The exact same 9600-frame (200 ms) batch inside the kept interval fails naming its value and sample.
        Map<String, Object> insideKept = new LinkedHashMap<>(beforeKept);
        insideKept.put("gameSoundLongRenderBatches", "350000:9600:1");
        List<String> failures = RecordClientGameTestTask.gameSoundFailures(insideKept);
        assertEquals(1, failures.size());
        assertTrue(failures.get(0).contains("200.000"), failures.get(0));
        assertTrue(failures.get(0).contains("350000"), failures.get(0));
        assertTrue(failures.get(0).contains("40.0"), failures.get(0));

        // A batch that starts before keptStartSample and ends inside the kept interval overlaps it and fails.
        Map<String, Object> straddlingStart = new LinkedHashMap<>(beforeKept);
        straddlingStart.put("gameSoundLongRenderBatches", "310000:9600:1");
        List<String> straddleFailures = RecordClientGameTestTask.gameSoundFailures(straddlingStart);
        assertEquals(1, straddleFailures.size());
        assertTrue(straddleFailures.get(0).contains("200.000"), straddleFailures.get(0));
    }

    private static Map<String, Object> keptSoundBatch(String batch) {
        long captureStartSeconds = 1_800_000_000L;
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("captureStartUs", captureStartSeconds * 1_000_000L);
        evidence.put("selectedStartEpochSeconds", captureStartSeconds + 1.0);
        evidence.put("selectedEndExclusiveEpochSeconds", captureStartSeconds + 2.0);
        evidence.put("gameSoundLongRenderBatches", batch);
        return evidence;
    }

    @Test
    void legacySourceCountsStayUnknownAndOnlyFailInsideTheKeptInterval() {
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(keptSoundBatch("0:3216")));
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(keptSoundBatch("96000:3216")));
        List<String> failures = RecordClientGameTestTask.gameSoundFailures(keptSoundBatch("50000:3216"));
        assertEquals(1, failures.size());
        assertTrue(failures.get(0).contains("unknown sound source(s) started"), failures.get(0));
    }

    @Test
    void silentAndStartedStallsRespectBothKeptBoundaries() {
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(keptSoundBatch("47000:3216:0")));
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(keptSoundBatch("95000:3216:0")));
        List<String> started = RecordClientGameTestTask.gameSoundFailures(keptSoundBatch("95000:3216:1"));
        assertEquals(1, started.size());
        assertTrue(started.get(0).contains("1 sound source(s) started"), started.get(0));
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(keptSoundBatch("0:12001:0")));
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(keptSoundBatch("96000:12001:0")));
        for (String batch : List.of("47000:12001:0", "95000:12001:0")) {
            List<String> failures = RecordClientGameTestTask.gameSoundFailures(keptSoundBatch(batch));
            assertEquals(1, failures.size());
            assertTrue(failures.get(0).contains("0 sound source(s) started"), failures.get(0));
        }
    }

    @Test
    void omittedLongRenderBatchesFailOnlyWhenPeakExceedsLimitWithoutAKeptFailure() {
        Map<String, Object> subThresholdOmitted = new LinkedHashMap<>();
        subThresholdOmitted.put("captureStartUs", 1_796_062_927_166_666L);
        subThresholdOmitted.put("selectedStartEpochSeconds", 1_796_062_933.7);
        subThresholdOmitted.put("selectedEndExclusiveEpochSeconds", 1_796_063_026.033);
        subThresholdOmitted.put("gameSoundMaxRenderBatchMs", "25.000");
        subThresholdOmitted.put("gameSoundLongRenderBatches", "10000:1200:0");
        subThresholdOmitted.put("gameSoundLongRenderBatchesOmitted", "5");
        subThresholdOmitted.put("gameSoundDroppedFrames", "0");
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(subThresholdOmitted));

        Map<String, Object> overThresholdOmitted = new LinkedHashMap<>(subThresholdOmitted);
        overThresholdOmitted.put("gameSoundMaxRenderBatchMs", "90.000");
        List<String> failures = RecordClientGameTestTask.gameSoundFailures(overThresholdOmitted);
        assertEquals(1, failures.size());
        assertTrue(failures.get(0).contains("5"), failures.get(0));
        assertTrue(failures.get(0).contains("90.000"), failures.get(0));
    }

    @Test
    void aLegacyMaxRenderBatchWithoutLongBatchListStillFailsNamingTheValue() {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("gameSoundMaxRenderBatchMs", "185.250");
        evidence.put("gameSoundDroppedFrames", "0");

        List<String> failures = RecordClientGameTestTask.gameSoundFailures(evidence);
        assertEquals(1, failures.size());
        assertTrue(failures.get(0).contains("185.250"), failures.get(0));
        assertTrue(failures.get(0).contains("40.0"), failures.get(0));
    }

    @Test
    void droppedGameSoundFramesFailNamingTheCountAndCombineWithBatchStalls() {
        Map<String, Object> droppedOnly = new LinkedHashMap<>();
        droppedOnly.put("gameSoundMaxRenderBatchMs", "10.000");
        droppedOnly.put("gameSoundLongRenderBatches", "");
        droppedOnly.put("gameSoundLongRenderBatchesOmitted", "0");
        droppedOnly.put("gameSoundDroppedFrames", "480");

        List<String> dropFailures = RecordClientGameTestTask.gameSoundFailures(droppedOnly);
        assertEquals(1, dropFailures.size());
        assertTrue(dropFailures.get(0).contains("480"), dropFailures.get(0));

        Map<String, Object> both = new LinkedHashMap<>();
        both.put("gameSoundMaxRenderBatchMs", "40.021");
        both.put("gameSoundLongRenderBatches", "1000:1921:1");
        both.put("gameSoundLongRenderBatchesOmitted", "0");
        both.put("gameSoundDroppedFrames", "1");

        List<String> bothFailures = RecordClientGameTestTask.gameSoundFailures(both);
        assertEquals(2, bothFailures.size());
        assertTrue(bothFailures.get(0).contains("40.021"), bothFailures.get(0));
        assertTrue(bothFailures.get(1).contains("1"), bothFailures.get(1));
    }

    @Test
    void longRenderBatchEntriesRequireNonnegativeSourceStartCounts() {
        for (String entry : List.of("1000", "1000:3216:-1", "1000:3216:bad", "1000:3216:0:1")) {
            List<String> failures = RecordClientGameTestTask.gameSoundFailures(
                    Map.of("gameSoundLongRenderBatches", entry));
            assertEquals(1, failures.size());
            assertTrue(failures.get(0).contains("entry is invalid: " + entry), failures.get(0));
        }
    }

    @Test
    void invalidGameSoundTelemetryFailsNamingTheRawValue() {
        Map<String, Object> bad = new LinkedHashMap<>();
        bad.put("gameSoundMaxRenderBatchMs", "NaN");
        bad.put("gameSoundLongRenderBatches", "broken");
        bad.put("gameSoundLongRenderBatchesOmitted", "-2");
        bad.put("gameSoundDroppedFrames", "-5");

        List<String> failures = RecordClientGameTestTask.gameSoundFailures(bad);
        assertEquals(4, failures.size());
        assertTrue(failures.get(0).contains("NaN"), failures.get(0));
        assertTrue(failures.get(1).contains("broken"), failures.get(1));
        assertTrue(failures.get(2).contains("-2"), failures.get(2));
        assertTrue(failures.get(3).contains("-5"), failures.get(3));
    }

    @Test
    void thePluginJarCarriesTheFlipbookScript() throws IOException {
        try (InputStream script = RecordClientGameTestTask.class.getResourceAsStream(RecordClientGameTestTask.FLIPBOOK_RESOURCE)) {
            assertNotNull(script, "processResources must copy scripts/flipbook.py into the plugin");
            assertTrue(new String(script.readAllBytes(), StandardCharsets.UTF_8).startsWith("#!/usr/bin/env python3"));
        }
    }
}
