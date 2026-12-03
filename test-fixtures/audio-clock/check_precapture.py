#!/usr/bin/env python3
import argparse
import json
from pathlib import Path
import re

AL_STOPPED = 0x1014
AL_PLAYING = 0x1012
STALL_MS = 500
MINIMUM_REMAINING_FRACTION = 0.8
MAXIMUM_SOURCE_AGE_MS = 20
SOURCE_AGE_TOLERANCE_MS = 0.5
MILLIS_PER_SECOND = 1_000

parser = argparse.ArgumentParser()
parser.add_argument("log", type=Path)
parser.add_argument("--mode", choices=("early", "late"), default="early")
args = parser.parse_args()
text = args.log.read_text()
if args.mode == "late":
    begin = re.search(
        r"\[PRE_CAPTURE_LATE_BEGIN\] state=(\d+) offset=(\d+) source_age_ms=([\d.]+) "
        r"stall_ms=([\d.]+) written=(\d+) total_samples=(\d+) sample_rate=(\d+) catchup_ms=([\d.]+)", text
    )
else:
    begin = re.search(r"\[PRE_CAPTURE_BEGIN\] state=(\d+) offset=(\d+) elapsed_ms=([\d.]+) written=(\d+)", text)
first = re.search(r"\[PRE_CAPTURE_FIRST_FRAME\] state=(\d+) offset=(\d+)", text)
failures = []
if begin is None or first is None:
    failures.append("Missing finite-source lifecycle evidence")
result = {"verdict": "FAIL", "mode": args.mode, "failures": failures}
if begin is not None and first is not None:
    result.update(before_state=int(begin[1]), before_offset=int(begin[2]),
                  first_frame_state=int(first[1]), first_frame_offset=int(first[2]))
    if args.mode == "late":
        total_samples = int(begin[6])
        remaining = total_samples - int(begin[2]) if int(begin[1]) == AL_PLAYING else 0
        result.update(post_return_source_age_ms=float(begin[3]), withheld_presentation_ms=float(begin[4]),
                      frames_written_before_capture=int(begin[5]), total_source_samples=total_samples,
                      remaining_samples=remaining, remaining_fraction=remaining / total_samples)
        rendered_age_ms = int(begin[2]) / int(begin[7]) * MILLIS_PER_SECOND
        excess_ms = rendered_age_ms - float(begin[3])
        catchup_ms = float(begin[8])
        result.update(rendered_age_ms=rendered_age_ms, source_age_excess_ms=excess_ms,
                      pre_start_catchup_ms=catchup_ms, sample_rate=int(begin[7]),
                      source_age_tolerance_ms=SOURCE_AGE_TOLERANCE_MS)
        # The pre-start advance anchors before rendering, so its render cost can age the new
        # source at activation (GameCaptureAudio.java:206-216). Keep that residual visible.
        if excess_ms > catchup_ms + SOURCE_AGE_TOLERANCE_MS:
            failures.append("Native source age excess exceeds measured pre-start catch-up cost and tolerance")
        if float(begin[4]) < STALL_MS:
            failures.append("Presentation was not withheld for the requested interval")
        if float(begin[3]) > MAXIMUM_SOURCE_AGE_MS:
            failures.append("Source was not started immediately before capture activation")
        if remaining < total_samples * MINIMUM_REMAINING_FRACTION:
            failures.append("Late finite source was retroactively aged before capture")
        if int(first[1]) != AL_PLAYING or int(first[2]) <= int(begin[2]):
            failures.append("Late finite source did not advance in the first captured frame")
        written = int(begin[5])
    else:
        result.update(elapsed_before_capture_ms=float(begin[3]), frames_written_before_capture=int(begin[4]))
        if int(begin[1]) != AL_STOPPED:
            failures.append("Finite source has not completed before capture starts")
        if int(first[1]) != AL_STOPPED:
            failures.append("Finite source plays again in the first captured frame")
        written = int(begin[4])
    if written != 0:
        failures.append("Pre-capture samples entered the recording writer")
if not failures:
    result["verdict"] = "PASS"
print(json.dumps(result, indent=2))
raise SystemExit(bool(failures))
