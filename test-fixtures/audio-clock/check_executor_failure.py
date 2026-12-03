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

EXECUTOR_DIAGNOSTIC = "The recording sound executor is shut down."
NATIVE_DIAGNOSTIC = "Executor fixture native render failed."
STARTUP_BOUND_S = 120
FAILURE_BOUND_S = 15
CLEANUP_BOUND_MS = 4_000
TERMINATE_WAIT_S = 5
POLL_S = 0.1


def main():
    mode, expected, result_path = sys.argv[1:]
    if mode not in ("render", "release", "native") or expected not in ("reported", "old-generic"):
        raise ValueError("Expected render|release|native and reported|old-generic")
    prefix = "Could not close recording audio: " if mode == "release" else "Could not render recording audio: "
    cause = NATIVE_DIAGNOSTIC if mode == "native" else EXECUTOR_DIAGNOSTIC
    diagnostic = prefix + "java.lang.IllegalStateException: " + cause
    environment = dict(os.environ, AUDIO_CLOCK_EXECUTOR_FAILURE=mode)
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
    armed_at = None
    observations = dict(ready=False, blocked=False, pending=False, interrupted=False,
                        cancelled=False, fixture_diagnostic=False, capture_diagnostic=False,
                        recorder_diagnostic=False, generic_failure=False, restarted=False,
                        buffer_released=False, executor_usable=False,
                        native_sync_running=False, preceding_native_render=False)
    cleanup_ms = None
    preceding_native_calls = None
    timed_out = False
    raw_lines = []
    try:
        while process.poll() is None or not lines.empty() or reader.is_alive():
            try:
                line = lines.get(timeout=POLL_S)
            except queue.Empty:
                line = ""
            if line:
                raw_lines.append(line)
                print(line, end="", flush=True)
                observations["ready"] |= "CAPTURE_READY: encoded frames" in line
                if f"[AUDIO_EXECUTOR_ARMED] mode={mode}" in line:
                    armed_at = time.monotonic()
                    if mode == "native":
                        preceding_native_calls = int(line.rsplit("preceding_native_calls=", 1)[1].strip())
                        observations["preceding_native_render"] = preceding_native_calls > 0
                observations["native_sync_running"] |= "[AUDIO_EXECUTOR_NATIVE] actual_sync_running=true" in line
                if f"[AUDIO_EXECUTOR_ARMED] mode={mode} sound_thread_blocked=true" in line:
                    observations["blocked"] = True
                    armed_at = time.monotonic()
                observations["pending"] |= f"[AUDIO_EXECUTOR_PENDING] mode={mode} actual_task=true" in line
                observations["interrupted"] |= f"[AUDIO_EXECUTOR_BLOCKER_INTERRUPTED] mode={mode}" in line
                observations["cancelled"] |= f"[AUDIO_EXECUTOR_CANCELLED] mode={mode} shutdown_returned=true" in line
                observations["fixture_diagnostic"] |= (
                    "[AUDIO_EXECUTOR_" in line and cause in line
                )
                observations["capture_diagnostic"] |= "CAPTURE_FAILURE: " + diagnostic in line
                observations["recorder_diagnostic"] |= "Capturing the game failed: " + diagnostic in line
                observations["generic_failure"] |= "Client GameTest failed with status " in line
                if f"[AUDIO_EXECUTOR_CLEANUP] mode={mode}" in line:
                    observations["restarted"] = "restarted=true" in line
                    observations["executor_usable"] = "executor_usable=true" in line
                    observations["buffer_released"] = "buffer_released=true" in line
                    cleanup_ms = int(line.rsplit("elapsed_ms=", 1)[1].strip())
            now = time.monotonic()
            if now - started > STARTUP_BOUND_S or (
                armed_at is not None and now - armed_at > FAILURE_BOUND_S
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
    result = dict(mode=mode, expected=expected, diagnostic=diagnostic,
                  cleanup_ms=cleanup_ms, cleanup_bound_ms=CLEANUP_BOUND_MS,
                  preceding_native_calls=preceding_native_calls,
                  wall_s=round(time.monotonic() - started, 3),
                  terminated_within_bound=not timed_out, failure_bound_s=FAILURE_BOUND_S,
                  record_task_exit=process.returncode, **observations)
    required = ("ready", "fixture_diagnostic", "executor_usable", "buffer_released")
    required += (("native_sync_running", "preceding_native_render") if mode == "native" else
                 ("blocked", "pending", "interrupted", "cancelled", "restarted"))
    result["pass"] = (
        all(observations[key] for key in required) and cleanup_ms is not None
        and cleanup_ms < CLEANUP_BOUND_MS and not timed_out and process.returncode != 0
        and (observations["generic_failure"] and not observations["recorder_diagnostic"]
             and not observations["capture_diagnostic"] if expected == "old-generic"
             else observations["recorder_diagnostic"] and observations["capture_diagnostic"])
    )
    Path(result_path).write_text(json.dumps(result, indent=2) + "\n")
    Path(result_path).with_suffix(".raw.log").write_text("".join(raw_lines))
    print(json.dumps(result), flush=True)
    return 0 if result["pass"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
