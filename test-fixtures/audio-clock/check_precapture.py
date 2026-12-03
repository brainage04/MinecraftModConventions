#!/usr/bin/env python3
import argparse
import json
from pathlib import Path
import re

AL_STOPPED = 0x1014

parser = argparse.ArgumentParser()
parser.add_argument("log", type=Path)
args = parser.parse_args()
text = args.log.read_text()
begin = re.search(r"\[PRE_CAPTURE_BEGIN\] state=(\d+) offset=(\d+) elapsed_ms=([\d.]+) written=(\d+)", text)
first = re.search(r"\[PRE_CAPTURE_FIRST_FRAME\] state=(\d+) offset=(\d+)", text)
failures = []
if begin is None or first is None:
    failures.append("Missing finite-source lifecycle evidence")
result = {"verdict": "FAIL", "failures": failures}
if begin is not None and first is not None:
    result.update(before_state=int(begin[1]), before_offset=int(begin[2]), elapsed_before_capture_ms=float(begin[3]),
                  frames_written_before_capture=int(begin[4]), first_frame_state=int(first[1]),
                  first_frame_offset=int(first[2]))
    if int(begin[1]) != AL_STOPPED:
        failures.append("Finite source has not completed before capture starts")
    if int(first[1]) != AL_STOPPED:
        failures.append("Finite source plays again in the first captured frame")
    if int(begin[4]) != 0:
        failures.append("Pre-capture samples entered the recording writer")
if not failures:
    result["verdict"] = "PASS"
print(json.dumps(result, indent=2))
raise SystemExit(bool(failures))
