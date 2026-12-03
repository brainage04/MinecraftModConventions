#!/usr/bin/env python3
import json
import os
from pathlib import Path
import queue
import signal
import subprocess
import sys
import threading
import time

FAILURE_BOUND_S = 15
STARTUP_BOUND_S = 120
POLL_S = 0.1
TERMINATE_WAIT_S = 5
VIDEO_STALL = os.environ.get("AUDIO_CLOCK_VIDEO_STALL") == "true"
DIAGNOSTIC = ("The recording video writer stopped accepting frames." if VIDEO_STALL
              else "The recording GPU readback queue filled.")


def main():
    expected, result_path = sys.argv[1:]
    process = subprocess.Popen(
        ["./gradlew", "--no-daemon", "-p", "test-fixtures/audio-clock", "recordClientGameTest"],
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, start_new_session=True,
    )
    lines = queue.Queue()

    def drain():
        for line in process.stdout:
            lines.put(line)

    reader = threading.Thread(target=drain, daemon=True)
    reader.start()
    started = time.monotonic()
    failed_at = None
    ready = False
    stop_observed = False
    backlog_injected = False
    failure_after_stop = False
    diagnostic = False
    recorder_diagnostic = False
    video_released = False
    timed_out = False
    try:
        while process.poll() is None or not lines.empty():
            try:
                line = lines.get(timeout=POLL_S)
            except queue.Empty:
                line = ""
            if line:
                print(line, end="", flush=True)
                ready |= "CAPTURE_READY: encoded frames" in line
                stop_observed |= "AUDIO_CLOCK_STOP_OBSERVED " in line
                backlog_injected |= "AUDIO_CLOCK_BACKLOG_INJECTED " in line
                recorder_diagnostic |= "Capturing the game failed: " + DIAGNOSTIC in line
                video_released |= "[VIDEO_STALL_RELEASE] " + DIAGNOSTIC in line
                if "CAPTURE_FAILURE:" in line and DIAGNOSTIC in line:
                    diagnostic = True
                    failure_after_stop = stop_observed and backlog_injected
                    if failed_at is None:
                        failed_at = time.monotonic()
            now = time.monotonic()
            if (failed_at is not None and now - failed_at > FAILURE_BOUND_S) or now - started > STARTUP_BOUND_S:
                timed_out = True
                break
        elapsed_after_failure = None if failed_at is None else time.monotonic() - failed_at
    finally:
        if process.poll() is None:
            os.killpg(process.pid, signal.SIGTERM)
            try:
                process.wait(timeout=TERMINATE_WAIT_S)
            except subprocess.TimeoutExpired:
                os.killpg(process.pid, signal.SIGKILL)
                process.wait()
        reader.join(timeout=TERMINATE_WAIT_S)
    result = {
        "expected": expected, "ready_observed": ready, "original_diagnostic_observed": diagnostic,
        "failure_after_stop": failure_after_stop,
        "recorder_diagnostic_observed": recorder_diagnostic,
        "video_writer_released": video_released,
        "terminated_within_bound": not timed_out, "failure_bound_s": FAILURE_BOUND_S,
        "elapsed_after_failure_s": elapsed_after_failure, "record_task_exit": process.returncode,
    }
    post_stop_required = os.environ.get("AUDIO_CLOCK_BACKLOG") == "after-stop"
    result["pass"] = ready and diagnostic and (not post_stop_required or failure_after_stop) and (
        not VIDEO_STALL or video_released
    ) and (timed_out if expected == "old-hang"
           else not timed_out and process.returncode != 0 and recorder_diagnostic)
    Path(result_path).write_text(json.dumps(result, indent=2) + "\n")
    print(json.dumps(result), flush=True)
    return 0 if result["pass"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
