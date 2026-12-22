#!/usr/bin/env python3
"""Checks a film that `trim_stages.py` cut: R11, its stopwatch, R12, a camera that turns in jumps, R14, a menu
cursor that moves in jerks, and R16, a server that falls behind.

Prints one line per failure and exits 1, or exits 0. R11 reads the stopwatch off every frame. R12 reads the view the
recorder logged for every frame (`view` lines) and fails where the turning speed changes at once, inside footage the
film shows without a cut. R14 reads the cursor drawn on every frame (`cursor` lines) the same way.
R16 reads the performance overlay's ticks per second for every frame (`server` lines).
"""
from __future__ import annotations

import argparse
import json
import math
import subprocess
import sys
from fractions import Fraction
from pathlib import Path

from film_clock import CLOCK_COLOUR, CLOCK_MARGIN, clock_picture, clock_scale, clock_text, video_height_and_rate

# Degrees per frame gained or lost from one frame to the next. At 60 fps Magic Carpet's eased turns reach 1.2, and
# take 5's pitch turns, which moved once a tick, 3.3.
JUMP_DEGREES = 2.0
# The slowest frame rate that limit is for. A frame at 20 fps lasts a whole tick, in which the shared turn gains 2.5.
JUMP_FPS = 30
# One jump is felt as one, however many frames it takes to come to rest.
SAME_JUMP_MILLIS = 500.0
# The frame rate the two limits below are for. A longer frame gains more: the share grows with it, the pixels with its
# square, so the same movement gets the same verdict at 30 fps.
CURSOR_FPS = 60
# The share of its top speed a cursor may gain or lose from one frame to the next. Thomas found a cursor at 0.23 to 0.36
# less smooth than the camera, whose turn of 70 degrees reaches 0.10.
CURSOR_JERK = 0.2
# A smaller change, in video pixels a frame, is not seen.
CURSOR_JERK_PIXELS = 2.0
# A start or a stop at full speed gains all of it in one frame, at any frame rate. An eased move of 3 ticks, the shortest
# there is, reaches 0.83 at 20 fps.
CURSOR_ABRUPT = 0.85
CURSOR_REST_PIXELS = 0.01
# A cursor moved only on game ticks stands still in between, for 2 frames at 60 fps. That is one move, not many.
CURSOR_REST_MILLIS = 50.0
# One still frame between two moving ones is a stop halfway, also at 20 fps, where it lasts as long as that rest.
CURSOR_REST_FRAMES = 2
# The fastest ride in a film, the legendary Magic Carpet, covers 2.4 blocks a tick.
TELEPORT_BLOCKS = 4.0
# The share of its tick rate a server must reach: 19.5 of 20. `/tick rate` sets the rate, so a planned slowdown passes.
FULL_TPS = 0.975
# The overlay's reading covers the last second, so one long tick shows in it for that long.
SAME_DIP_MILLIS = 1000.0
# The clock's digits are white and the box behind them darkens even a white sky to 111 of 255.
LIT = 165
MISREAD_CELLS = 2
CLOCK_TOLERANCE_FRAMES = 1


def kept_footage(stages: list[dict], fps: Fraction) -> list[tuple[float, float, float]]:
    """(source start, source end, film start), in milliseconds, of each piece the film shows without a cut."""
    frame_millis = float(1000 / fps)
    pieces = []
    for stage in stages:
        start = stage["sourceStartMillis"]
        end = start + (stage["endFrameExclusive"] - stage["startFrame"]) * frame_millis
        if pieces and abs(start - pieces[-1][1]) < frame_millis:
            pieces[-1] = (pieces[-1][0], end, pieces[-1][2])
        else:
            pieces.append((start, end, stage["startFrame"] * frame_millis))
    return pieces


def in_footage(events: list[dict], kind: str, start: float, end: float) -> list[dict]:
    """The frames of this footage. The log rounds a frame's time down to a millisecond, so both ends are rounded too."""
    return [event for event in events
            if event["event"] == kind and math.floor(start) <= math.floor(event["time_millis"]) < math.floor(end)]


def teleport_ticks(events: list[dict]) -> set[int]:
    return {event["client_tick"] for event in events
            if event["event"] == "tick" and (event.get("moved") or 0.0) >= TELEPORT_BLOCKS}


def turn_jumps(views: list[dict], teleports: set[int], limit: float) -> list[tuple[float, float]]:
    """(source milliseconds, degrees per frame gained or lost) of each jump in views shown one after the other."""
    found = []
    speed = None
    for before, after in zip(views, views[1:]):
        # A teleport may set the view. Tick n logs the move, and the frames after it are logged under n + 1. The packet
        # can also turn the view on a frame before tick n, logged under n: Minecraft.runTick (Minecraft.java:1143-1200
        # in 26.3) handles packets on every frame, runs the ticks that are due, often none, and then draws.
        if {after["client_tick"], after["client_tick"] - 1} & teleports:
            speed = None
            continue
        yaw = (after["yaw"] - before["yaw"] + 180.0) % 360.0 - 180.0
        turned = (yaw, after["pitch"] - before["pitch"])
        if speed is not None:
            change = math.dist(turned, speed)
            if change >= limit and (not found or after["time_millis"] - found[-1][0] > SAME_JUMP_MILLIS):
                found.append((after["time_millis"], change))
        speed = turned
    return found


def turn_failures(events: list[dict], stages: list[dict], fps: Fraction) -> list[str]:
    teleports = teleport_ticks(events)
    limit = JUMP_DEGREES * max(1.0, float(JUMP_FPS / fps))
    failures = []
    for start, end, film_start in kept_footage(stages, fps):
        shown = in_footage(events, "view", start, end)
        if not shown:
            failures.append(f"R12 FAIL the event log has no view for the footage at {film_start / 1000:.2f} s")
        failures += [f"R12 FAIL the camera jumps at {(film_start + millis - start) / 1000:.2f} s: its turn changes by "
                     f"{degrees:.0f} degrees from one frame to the next"
                     for millis, degrees in turn_jumps(shown, teleports, limit)]
    return failures


def clock_mask(cells: bytes) -> int:
    return int.from_bytes(bytes(cell > LIT for cell in cells))


def shown_clocks(video: Path, picture_height: int) -> list[int]:
    """For each frame, the lit cells of the stopwatch's box as a bit mask."""
    scale = clock_scale(picture_height)
    width, height, _ = clock_picture(clock_text(Fraction(0)), 1)
    margin = CLOCK_MARGIN * scale
    # Crops before the conversion to grey, so an odd margin rounds as it did when the clock was laid over the film.
    pixels = subprocess.run(
        ["ffmpeg", "-v", "error", "-i", str(video), "-an", "-vf",
         f"crop={width * scale}:{height * scale}:{margin}:{margin},format=gray,scale={width}:{height}:flags=area",
         "-fps_mode", "passthrough", "-f", "rawvideo", "-"], capture_output=True, check=True).stdout
    cells = width * height
    return [clock_mask(pixels[start:start + cells]) for start in range(0, len(pixels), cells)]


def drawn_clock(frame: int, fps: Fraction) -> int:
    picture = clock_picture(clock_text(frame / fps), 1)[2]
    return int.from_bytes(bytes(picture[cell:cell + 4] == CLOCK_COLOUR for cell in range(0, len(picture), 4)))


def clock_failures(shown: list[int], fps: Fraction) -> list[str]:
    drawn = [drawn_clock(frame, fps) for frame in range(len(shown) + CLOCK_TOLERANCE_FRAMES)]
    wrong = [frame for frame, mask in enumerate(shown)
             if all((mask ^ near).bit_count() > MISREAD_CELLS
                    for near in drawn[max(0, frame - CLOCK_TOLERANCE_FRAMES):frame + CLOCK_TOLERANCE_FRAMES + 1])]
    if not wrong:
        return []
    return [f"R11 FAIL the stopwatch is missing or wrong on {len(wrong)} of {len(shown)} frames, first at "
            f"{clock_text(wrong[0] / fps)}"]


def cursor_jerks(cursors: list[dict], frame_millis: float) -> list[tuple[float, float]]:
    """(source milliseconds, pixels a frame gained or lost) of the worst jerk in each jerky move of the cursor."""
    moves: list[list[tuple[float, float, float]]] = [[]]
    still = 0
    for before, after in zip(cursors, cursors[1:]):
        x, y = after["x"] - before["x"], after["y"] - before["y"]
        # The cursor is logged only while a menu is open, so a longer gap is another menu.
        same_menu = after["time_millis"] - before["time_millis"] < 1.5 * frame_millis
        still = still + 1 if math.hypot(x, y) <= CURSOR_REST_PIXELS else 0
        if not same_menu or still >= CURSOR_REST_FRAMES and still * frame_millis >= CURSOR_REST_MILLIS:
            moves.append([])
        elif moves[-1] or not still:
            moves[-1].append((after["time_millis"], x, y))
    longer = frame_millis * CURSOR_FPS / 1000
    found = []
    for move in filter(None, moves):
        steps = [(0.0, 0.0), *((x, y) for _, x, y in move), (0.0, 0.0)]
        changes = [math.dist(first, second) for first, second in zip(steps, steps[1:])]
        speeds = [math.hypot(x, y) for x, y in steps]
        fastest = max(speeds)
        smooth = max(CURSOR_JERK_PIXELS * longer ** 2, CURSOR_JERK * longer * fastest)
        moving = [index for index, speed in enumerate(speeds) if speed > CURSOR_REST_PIXELS]
        jerky = [index for index, change in enumerate(changes) if change > CURSOR_JERK_PIXELS and (
            change > min(smooth, CURSOR_ABRUPT * fastest)
            or any(moving[0] < near < moving[-1] and speeds[near] <= CURSOR_REST_PIXELS for near in (index, index + 1)))]
        if jerky:
            worst = max(jerky, key=changes.__getitem__)
            found.append((move[min(worst, len(move) - 1)][0], changes[worst]))
    return found


def cursor_failures(events: list[dict], stages: list[dict], fps: Fraction) -> list[str]:
    return [f"R14 FAIL the cursor jerks at {(film_start + millis - start) / 1000:.2f} s: its speed changes by "
            f"{pixels:.0f} pixels a frame"
            for start, end, film_start in kept_footage(stages, fps)
            for millis, pixels in cursor_jerks(in_footage(events, "cursor", start, end), float(1000 / fps))]


def server_dips(readings: list[dict]) -> list[list[dict]]:
    """The readings below the full tick rate, in one list for each time the server falls behind."""
    dips = []
    for reading in readings:
        if reading["tps"] is None or reading["tps"] >= FULL_TPS * reading["tick_rate"]:
            continue
        if dips and reading["time_millis"] - dips[-1][-1]["time_millis"] <= SAME_DIP_MILLIS:
            dips[-1].append(reading)
        else:
            dips.append([reading])
    return dips


def server_failures(events: list[dict], stages: list[dict], fps: Fraction) -> list[str]:
    failures = []
    for start, end, film_start in kept_footage(stages, fps):
        readings = in_footage(events, "server", start, end)
        if not readings:
            failures.append(f"R16 FAIL the event log has no server line for the footage at "
                            f"{film_start / 1000:.2f} s")
        for dip in server_dips(readings):
            slowest = min(dip, key=lambda reading: reading["tps"])
            failures.append(
                f"R16 FAIL the server falls to {slowest['tps']:.2f} of {slowest['tick_rate']:.0f} ticks per second at "
                f"{(film_start + slowest['time_millis'] - start) / 1000:.2f} s")
    return failures


def server_note(events: list[dict], stages: list[dict], fps: Fraction) -> str | None:
    """Says so when the film ran on a server the recorder cannot measure. Its overlay shows no number either."""
    if any(reading["tick_rate"] is None for start, end, _ in kept_footage(stages, fps)
           for reading in in_footage(events, "server", start, end)):
        return "R16 not evaluated for a server outside the game's own process."
    return None


def film_failures(video: Path, events: list[dict], stages: list[dict]) -> list[str]:
    height, fps = video_height_and_rate(video)
    return (clock_failures(shown_clocks(video, height), fps) + turn_failures(events, stages, fps)
            + cursor_failures(events, stages, fps) + server_failures(events, stages, fps))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", type=Path, help="the cut film, with its .stages.json beside it")
    parser.add_argument("--events", required=True, type=Path, help="the take's .events.jsonl")
    args = parser.parse_args(argv)
    events = [json.loads(line) for line in args.events.read_text().splitlines()]
    stages = json.loads(args.video.with_suffix(".stages.json").read_text())
    failures = film_failures(args.video, events, stages)
    note = server_note(events, stages, video_height_and_rate(args.video)[1])
    if note:
        print(note)
    passed = "R11, R12 and R14 pass." if note else "R11, R12, R14 and R16 pass."
    print("\n".join(failures) if failures else passed)
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
