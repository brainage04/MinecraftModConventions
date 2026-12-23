package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import io.github.brainage04.minecraftmodconventions.gradle.production.ClientGameTestOptions;
import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class RecordClientGameTestTaskTest {
    private static final long FAILURE_DELAY_MS = 50L;
    private static final long COVERAGE_WAIT_BOUND_SECONDS = 1L;
    private static final long ENCODER_LIFETIME_SECONDS = 2L;
    private static final String CAPTURE_FAILURE = "The recording GPU readback queue filled.";

    @Test
    void audioCoverageWaitReportsLiveCaptureFailureBeforeItsTimeout(@TempDir Path dir)
            throws IOException, InterruptedException {
        for (boolean timestampsExist : List.of(false, true)) {
            Path timestamps = dir.resolve("audio-" + timestampsExist + ".txt");
            if (timestampsExist) {
                Files.writeString(timestamps, "0 1 1\n");
            }
            AtomicReference<String> failure = new AtomicReference<>();
            Process encoder = new ProcessBuilder("sleep", Long.toString(ENCODER_LIFETIME_SECONDS)).start();
            Thread client = Thread.ofPlatform().start(() -> {
                try {
                    Thread.sleep(FAILURE_DELAY_MS);
                    failure.set(CAPTURE_FAILURE);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            });
            try {
                assertTimeout(Duration.ofSeconds(COVERAGE_WAIT_BOUND_SECONDS), () -> {
                    GradleException exception = assertThrows(GradleException.class,
                            () -> RecordClientGameTestTask.waitForAudioCoverage(
                                    encoder, timestamps.toFile(), 1, failure));
                    assertEquals("Capturing the game failed: " + CAPTURE_FAILURE, exception.getMessage());
                });
            } finally {
                encoder.destroyForcibly();
                encoder.waitFor();
                client.interrupt();
                client.join();
            }
        }
    }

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
                "build/run/clientGameTest",
                true,
                Map.of("gameSoundFramesPerSecond", "30", "gameSoundMaxRenderBatchMs", "33.333",
                        "gameSoundDroppedFrames", "0")
        ).isEmpty());
    }

    @Test
    void successfulScreenCaptureDoesNotRequireGameClockEvidence() {
        assertTrue(RecordClientGameTestTask.recordingFailureMessages(
                0, true, true, false, 255, true, true, true, "build/run/clientGameTest", false, Map.of()).isEmpty());
    }

    @Test
    void successfulGameCaptureStillRequiresGameClockEvidence() {
        assertFalse(RecordClientGameTestTask.recordingFailureMessages(
                0, true, true, false, 255, true, true, true, "build/run/clientGameTest", true, Map.of()).isEmpty());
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
    void anOffscreenRecordingNeedsLinuxAndTheGameCapture() {
        assertNull(RecordClientGameTestTask.offscreenFailure(true, true, "Linux"));
        assertNull(RecordClientGameTestTask.offscreenFailure(false, false, "Mac OS X"));

        String screenGrab = RecordClientGameTestTask.offscreenFailure(true, false, "Linux");
        assertNotNull(screenGrab);
        assertTrue(screenGrab.contains("GTR_RECORDING_CAPTURE=game"), screenGrab);

        for (String os : new String[] {"Mac OS X", "Windows 11"}) {
            String elsewhere = RecordClientGameTestTask.offscreenFailure(true, true, os);
            assertNotNull(elsewhere, os);
            assertTrue(elsewhere.contains("only on Linux"), elsewhere);
        }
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
    void theFilmHoldsTheCapturesOwnPicturesFromAnyOpeningPictureOn(@TempDir Path dir) throws Exception {
        long startFrames = 107_881_318_647L;
        int first = 97;
        int frames = 100;
        String raw = dir.resolve("raw.mkv").toString();
        String film = dir.resolve("film.mp4").toString();
        output(List.of("ffmpeg", "-v", "error", "-copyts", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=60:d=4",
                "-f", "lavfi", "-i", "sine=r=48000:d=4", "-vf", "setpts=PTS+" + startFrames,
                "-af", "asetpts=PTS+" + startFrames * 800, "-c:v", "libx264", "-tune", "zerolatency",
                "-g", Integer.toString(RecordClientGameTestTask.KEYFRAME_INTERVAL),
                "-force_key_frames", "expr:lt(n," + RecordClientGameTestTask.OPENING_KEYFRAMES + ")",
                "-fps_mode", "passthrough",
                "-enc_time_base:v", "demux", "-c:a", "pcm_s16le", raw));
        double start = Math.round((startFrames + first) * 1000.0 / 60) / 1000.0;

        String comment = "{ \"mod\": \"VeinMiner\", \"version\": \"1.0.0\" }";
        output(RecordClientGameTestTask.copyCommand(raw, film, start, start + frames / 60.0, frames, comment));

        List<String> captured = pictures(raw);
        assertEquals(captured.subList(first, first + frames), pictures(film));
        double sound = Double.parseDouble(output(List.of("ffprobe", "-v", "error", "-select_streams", "a:0",
                "-show_entries", "stream=duration", "-of", "csv=p=0", film)).strip());
        assertEquals(frames / 60.0, sound, 0.03);
        assertEquals(comment, output(List.of("ffprobe", "-v", "error", "-show_entries", "format_tags=comment",
                "-of", "default=nw=1:nk=1", film)).strip());
    }

    @Test
    void aFilmStartsOnThePictureBeforeTheRequestedTimeAndIsCopiedOnlyFromAKeyframe() {
        RecordClientGameTestTask.Pictures pictures = RecordClientGameTestTask.Pictures.parse("""
                10.000000,K__
                10.017000,___
                10.033000,_D_
                10.050000,K_C
                10.067000,___
                """);

        assertEquals(new RecordClientGameTestTask.Window(0, 4, true), pictures.window(10.010, 10.060));
        assertEquals(new RecordClientGameTestTask.Window(1, 4, false), pictures.window(10.017, 10.060));
        assertEquals(new RecordClientGameTestTask.Window(2, 3, false), pictures.window(10.040, 10.050));
        assertEquals(new RecordClientGameTestTask.Window(3, 4, true), pictures.window(10.050, 10.060));
        assertNull(pictures.window(9.0, 10.060));
        assertNull(pictures.window(10.010, 11.0));
    }

    private static List<String> pictures(String video) throws IOException, InterruptedException {
        return output(List.of("ffmpeg", "-v", "error", "-i", video, "-map", "0:v", "-fps_mode", "passthrough",
                "-f", "framemd5", "-")).lines().filter(line -> !line.startsWith("#"))
                .map(line -> line.substring(line.lastIndexOf(',') + 1).strip()).toList();
    }

    private static String output(List<String> command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), output);
        return output;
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
        assertTrue(failure.contains("where the client presents at most 30"), failure);
        assertTrue(failure.contains("GTR_RECORDING_DISPLAY=offscreen"), failure);
        assertTrue(failure.contains("GTR_RECORDING_FPS=30"), failure);
        assertTrue(failure.contains("The client was not started"), failure);
        assertNull(RecordClientGameTestTask.captureRateFailure(60, ":1", null));
        assertNull(RecordClientGameTestTask.captureRateFailure(30, null, null));
        assertNotNull(RecordClientGameTestTask.captureRateFailure(
                ClientGameTestOptions.DEFAULT_CAPTURE_FPS, null, null));
    }

    @Test
    void anUnconfiguredLinuxGameCaptureUsesOffscreenAt60AndTheVirtualDisplayDefaultsTo30() {
        String offscreen = ClientGpuCapture.resolveDisplay(
                null, null, ClientGpuCapture.HostDisplay.NONE, true, true);
        boolean card = ClientGpuCapture.display(offscreen) != null;
        assertTrue(card);
        int cardDefault = RecordClientGameTestTask.captureFrameRate(true, "", card);
        assertEquals(60, cardDefault);
        assertNull(RecordClientGameTestTask.captureRateFailure(cardDefault, offscreen, null));

        String virtualDisplay = ClientGpuCapture.resolveDisplay(
                "", null, ClientGpuCapture.HostDisplay.NONE, true, true);
        boolean virtualCard = ClientGpuCapture.display(virtualDisplay) != null;
        assertFalse(virtualCard);
        int virtualDefault = RecordClientGameTestTask.captureFrameRate(true, "", virtualCard);
        assertEquals(30, virtualDefault);
        assertNull(RecordClientGameTestTask.captureRateFailure(virtualDefault, null, null));
        int explicit60 = RecordClientGameTestTask.captureFrameRate(true, "60", virtualCard);
        assertEquals(60, explicit60);
        assertNotNull(RecordClientGameTestTask.captureRateFailure(explicit60, null, null));
    }

    @Test
    void aTakeWithoutANamedCardRendererIsNotReportedAsUsingTheCard() {
        assertFalse(RecordClientGameTestTask.gpuActive("offscreen", ""));
        assertFalse(RecordClientGameTestTask.gpuActive(":1", "   "));
        assertFalse(RecordClientGameTestTask.gpuActive("offscreen", null));
        assertFalse(RecordClientGameTestTask.gpuActive("offscreen", "llvmpipe (LLVM 20.1.0, 256 bits)"));
        assertFalse(RecordClientGameTestTask.gpuActive("offscreen", "Mesa Offscreen"));
        assertFalse(RecordClientGameTestTask.gpuActive(null, "NVIDIA GeForce RTX 4070 Ti SUPER"));
        assertTrue(RecordClientGameTestTask.gpuActive("offscreen", "NVIDIA GeForce RTX 4070 Ti SUPER"));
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
    void fixedFrameAudioAcceptsOneFrameAndRejectsCatchUpAndDrops() {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("gameSoundFramesPerSecond", "30");
        evidence.put("gameSoundMaxRenderBatchMs", "33.333");
        evidence.put("gameSoundDroppedFrames", "0");
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(evidence));

        evidence.put("gameSoundMaxRenderBatchMs", "33.354");
        assertEquals(1, RecordClientGameTestTask.gameSoundFailures(evidence).size());
        evidence.put("gameSoundMaxRenderBatchMs", "33.333");
        evidence.put("gameSoundDroppedFrames", "480");
        List<String> failures = RecordClientGameTestTask.gameSoundFailures(evidence);
        assertEquals(1, failures.size());
        assertTrue(failures.getFirst().contains("480"), failures.toString());
    }

    @Test
    void fixedFrameAudioSupportsFractionalSampleIntervalsAndSlowFrameRates() {
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(Map.of(
                "gameSoundFramesPerSecond", "29", "gameSoundMaxRenderBatchMs", "34.500")));
        assertEquals(List.of(), RecordClientGameTestTask.gameSoundFailures(Map.of(
                "gameSoundFramesPerSecond", "10", "gameSoundMaxRenderBatchMs", "100.000")));
    }

    @Test
    void fixedFrameAudioRejectsMissingAndInvalidClockEvidence() {
        assertFalse(RecordClientGameTestTask.gameSoundFailures(Map.of()).isEmpty());
        for (String rate : List.of("0", "-1", "bad")) {
            assertFalse(RecordClientGameTestTask.gameSoundFailures(Map.of(
                    "gameSoundFramesPerSecond", rate, "gameSoundMaxRenderBatchMs", "33.333")).isEmpty());
        }
        for (String batch : List.of("NaN", "Infinity", "-1", "bad")) {
            assertFalse(RecordClientGameTestTask.gameSoundFailures(Map.of(
                    "gameSoundFramesPerSecond", "30", "gameSoundMaxRenderBatchMs", batch)).isEmpty());
        }
        for (String drops : List.of("-1", "bad")) {
            List<String> failures = RecordClientGameTestTask.gameSoundFailures(Map.of(
                    "gameSoundFramesPerSecond", "30", "gameSoundMaxRenderBatchMs", "33.333",
                    "gameSoundDroppedFrames", drops));
            assertEquals(1, failures.size());
            assertTrue(failures.getFirst().contains(drops), failures.toString());
        }
    }

    @Test
    void thePluginJarCarriesTheFlipbookScript() throws IOException {
        try (InputStream script = RecordClientGameTestTask.class.getResourceAsStream(RecordClientGameTestTask.FLIPBOOK_RESOURCE)) {
            assertNotNull(script, "processResources must copy scripts/flipbook.py into the plugin");
            assertTrue(new String(script.readAllBytes(), StandardCharsets.UTF_8).startsWith("#!/usr/bin/env python3"));
        }
    }

    /** A take was lost on 24 December 2026 because the encoder had 10 seconds to finish, whatever the film's length. */
    @Test
    void theEncoderMayTakeAsLongAsTheFilmLasts() {
        assertEquals(RecordClientGameTestTask.MIN_ENCODER_FINISH_SECONDS, RecordClientGameTestTask.encoderFinishSeconds(12.5));
        assertEquals(268, RecordClientGameTestTask.encoderFinishSeconds(267.2));
    }

    @Test
    void anEncoderThatDoesNotFinishInTimeIsStoppedAndOneThatDoesIsNot() throws Exception {
        Process slow = shell("trap 'sleep 1; exit 0' INT; echo ready; while :; do sleep 0.05; done");
        assertTrue(RecordClientGameTestTask.stopFfmpeg(slow, 20));
        assertEquals(0, slow.exitValue());
        Process stuck = shell("trap '' INT; echo ready; while :; do sleep 0.05; done");
        assertFalse(RecordClientGameTestTask.stopFfmpeg(stuck, 1));
        assertFalse(stuck.isAlive());
        assertEquals("The video encoder had not finished 268 seconds after the end of this 267-second film, so it was"
                + " stopped and the take is lost. The disk or the encoder of this host is too busy: record again when it"
                + " is free.", RecordClientGameTestTask.encoderTimeoutMessage(268, 267.2));
    }

    private static Process shell(String script) throws IOException {
        Process process = new ProcessBuilder("bash", "-c", script).start();
        assertEquals("ready", process.inputReader().readLine());
        return process;
    }
}
