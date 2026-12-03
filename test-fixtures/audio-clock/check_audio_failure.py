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

DIAGNOSTIC = "The recording sound writer did not stop."
STARTUP_BOUND_S = 120
FAILURE_BOUND_S = 15
CLEANUP_BOUND_MS = 4_000
TERMINATE_WAIT_S = 5
POLL_S = 0.1


def main():
    expected, result_path = sys.argv[1:]
    environment = dict(os.environ, AUDIO_CLOCK_AUDIO_FAILURE="true")
    process = subprocess.Popen(
        ["./gradlew", "--no-daemon", "-p", "test-fixtures/audio-clock", "recordClientGameTest"],
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, start_new_session=True,
        env=environment,
    )
    lines = queue.Queue()

    def drain():
        for line in process.stdout:
            lines.put(line)

    reader = threading.Thread(target=drain, daemon=True)
    reader.start()
    started = time.monotonic()
    close_started = None
    ready = False
    blocked = False
    lifecycle_diagnostic = False
    capture_diagnostic = False
    recorder_diagnostic = False
    cleanup_ms = None
    generic_failure = False
    timed_out = False
    try:
        while process.poll() is None or not lines.empty() or reader.is_alive():
            try:
                line = lines.get(timeout=POLL_S)
            except queue.Empty:
                line = ""
            if line:
                print(line, end="", flush=True)
                ready |= "CAPTURE_READY: encoded frames" in line
                if "[AUDIO_LIFECYCLE_CLOSE_BEGIN] writer_blocked=true" in line:
                    blocked = True
                    close_started = time.monotonic()
                lifecycle_diagnostic |= "[AUDIO_LIFECYCLE_CLOSE_FAILURE] " + DIAGNOSTIC in line
                capture_diagnostic |= "CAPTURE_FAILURE: " + DIAGNOSTIC in line
                generic_failure |= "Client GameTest failed with status " in line
                recorder_diagnostic |= "Capturing the game failed: " + DIAGNOSTIC in line
                if "[AUDIO_LIFECYCLE_CLEANUP] writer_stopped=true elapsed_ms=" in line:
                    cleanup_ms = int(line.rsplit("elapsed_ms=", 1)[1].strip())
            now = time.monotonic()
            if now - started > STARTUP_BOUND_S or (
                close_started is not None and now - close_started > FAILURE_BOUND_S
            ):
                timed_out = True
                break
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
        "expected": expected,
        "ready_observed": ready,
        "actual_writer_blocked": blocked,
        "lifecycle_diagnostic_observed": lifecycle_diagnostic,
        "capture_diagnostic_observed": capture_diagnostic,
        "recorder_diagnostic_observed": recorder_diagnostic,
        "cleanup_ms": cleanup_ms,
        "cleanup_bound_ms": CLEANUP_BOUND_MS,
        "generic_failure_observed": generic_failure,
        "terminated_within_bound": not timed_out,
        "failure_bound_s": FAILURE_BOUND_S,
        "record_task_exit": process.returncode,
    }
    result["pass"] = (
        ready and blocked and lifecycle_diagnostic and cleanup_ms is not None
        and cleanup_ms < CLEANUP_BOUND_MS and not timed_out and process.returncode != 0
        and (generic_failure and not recorder_diagnostic and not capture_diagnostic if expected == "old-generic"
             else recorder_diagnostic and capture_diagnostic)
    )
    Path(result_path).write_text(json.dumps(result, indent=2) + "\n")
    print(json.dumps(result), flush=True)
    return 0 if result["pass"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
