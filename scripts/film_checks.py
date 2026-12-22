#!/usr/bin/env python3
"""R12: checks a recorded or cut film for a camera that turns in jumps.

Prints one `R12 FAIL` line per jump and exits 1, or exits 0 when the camera is smooth. The film shows a camera that is
only moved on game ticks: the picture jumps on one frame and stands still until the next tick. The event log, when
given, shows a turn made in a single tick inside a stage.
"""
from __future__ import annotations

import argparse
import json
import math
import re
import subprocess
import sys
from fractions import Fraction
from pathlib import Path

TICKS_PER_SECOND = 20
# The middle of the picture, clear of the HUD panels.
PICTURE = "crop=iw*0.6:ih*0.6:iw*0.2:ih*0.1,scale=480:-2:flags=area,format=gray"
MOVED = 2.0
STILL_SHARE = 0.1
SHORTEST_RUN_TICKS = 4
JUMP_DEGREES = 10.0
JUMP_RATIO = 3.0
# The fastest ride in a film, the legendary Magic Carpet, covers 2.4 blocks a tick.
TELEPORT_BLOCKS = 4.0


def frame_rate(video: Path) -> Fraction:
    printed = subprocess.run(
        ["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=r_frame_rate", "-of", "csv=p=0",
         str(video)], capture_output=True, text=True, check=True).stdout
    return Fraction(printed.strip())


def frame_changes(video: Path) -> list[float]:
    """The mean brightness difference, 0 to 255, between each frame and the one before it."""
    printed = subprocess.run(
        ["ffmpeg", "-v", "error", "-i", str(video), "-an", "-vf",
         f"{PICTURE},tblend=all_mode=difference,signalstats,metadata=print:key=lavfi.signalstats.YAVG:file=-",
         "-fps_mode", "passthrough", "-f", "null", "-"], capture_output=True, text=True, check=True).stdout
    return [float(value) for value in re.findall(r"YAVG=([\d.]+)", printed)]


def stepped_runs(changes: list[float], frames_per_tick: int) -> list[tuple[int, int]]:
    """(first frame, ticks) of each run in which the picture moves on one frame of a tick and stands still on the rest."""
    runs = []
    start = 0
    while start < len(changes):
        ticks = 0
        while steps_once(changes[start + ticks * frames_per_tick:start + (ticks + 1) * frames_per_tick],
                         frames_per_tick):
            ticks += 1
        if ticks >= SHORTEST_RUN_TICKS:
            runs.append((start + 1, ticks))
        start += max(1, ticks * frames_per_tick)
    return runs


def steps_once(tick: list[float], frames_per_tick: int) -> bool:
    return (len(tick) == frames_per_tick and tick[0] >= MOVED
            and all(change <= STILL_SHARE * tick[0] for change in tick[1:]))


def turns(events: list[dict]) -> list[tuple[int, str, float]]:
    """(client tick, stage, degrees turned) for each tick inside a stage. A stage's first tick follows a cut, so it
    counts as no turn, and so does a teleport, which may set the view."""
    found = []
    stage = None
    before = None
    for event in events:
        kind = event["event"]
        if kind in ("stage_start", "stage_end"):
            stage = event["stage_id"] if kind == "stage_start" else None
            before = None
        elif kind == "tick" and stage is not None and event["yaw"] is not None:
            degrees = 0.0
            if before is not None and (event.get("moved") or 0.0) < TELEPORT_BLOCKS:
                yaw = (event["yaw"] - before["yaw"] + 180.0) % 360.0 - 180.0
                degrees = math.hypot(yaw, event["pitch"] - before["pitch"])
            found.append((event["client_tick"], stage, degrees))
            before = event
    return found


def jumps(ticks: list[tuple[int, str, float]]) -> list[tuple[int, str, float]]:
    return [(tick, stage, degrees) for index, (tick, stage, degrees) in enumerate(ticks)
            if degrees >= JUMP_DEGREES
            and degrees > JUMP_RATIO * max((turned for _, _, turned in ticks[max(0, index - 1):index]
                                            + ticks[index + 1:index + 2]), default=0.0)]


def camera_failures(changes: list[float], fps: Fraction, events: list[dict]) -> list[str]:
    failures = []
    frames_per_tick = fps / TICKS_PER_SECOND
    if frames_per_tick.denominator != 1 or frames_per_tick < 2:
        raise ValueError(f"R12 needs a frame rate that is a multiple of {TICKS_PER_SECOND} and at least "
                         f"{2 * TICKS_PER_SECOND}, not {fps}")
    for first, ticks in stepped_runs(changes, int(frames_per_tick)):
        failures.append(f"R12 FAIL the picture moves {TICKS_PER_SECOND} times a second from {float(first / fps):.2f} s "
                        f"to {float((first + ticks * frames_per_tick) / fps):.2f} s, so the turn looks jagged")
    for tick, stage, degrees in jumps(turns(events)):
        failures.append(f"R12 FAIL stage {stage}: the camera turns {degrees:.0f} degrees in client tick {tick}")
    return failures


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", type=Path)
    parser.add_argument("--events", type=Path, help="the take's .events.jsonl, for turns made in a single tick")
    args = parser.parse_args(argv)
    events = [json.loads(line) for line in args.events.read_text().splitlines()] if args.events else []
    failures = camera_failures(frame_changes(args.video), frame_rate(args.video), events)
    print("\n".join(failures) if failures else "R12 passes.")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
