#!/usr/bin/env python3
"""Checks a film that `trim_stages.py` cut: R11, its stopwatch, R12, a camera that turns in jumps, R14, a menu
cursor that moves in jerks, and R16, a server that falls behind.

Prints one line per failure and exits 1, or exits 0. R11 reads the stopwatch off every frame. R12 reads the view the
recorder logged for every frame (`view` lines) and fails where the turning speed changes at once, inside footage the
film shows without a cut. R14 reads the cursor drawn on every frame (`cursor` lines) the same way.
R16 reads the performance overlay's ticks per second for every frame (`server` lines).
R17 checks advancement awards and the scene that shows them, R18 the idle time at scene edges and R19 the cut pictures during motion.
R24 names every scene in which the player walks or turns without a reason in the film's code, and R25 every scene that
starts at another place or view than the scene before it.
R23 reads from the take's metadata that a graphics card drew and compressed it, at 60 frames a second or more.
"""
from __future__ import annotations

import argparse
import json
import math
import subprocess
import sys
import tempfile
from collections.abc import Iterable
from fractions import Fraction
from pathlib import Path
from typing import NamedTuple

import flipbook
from film_clock import CLOCK_COLOUR, clock_picture, clock_place, clock_scale, clock_text, video_height_and_rate

# RecordClientGameTestTask.VIDEO_ENCODER.
CARD_ENCODER = "h264_nvenc"
FILM_FPS = 60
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
# A scene runs for one second before its first input and after its last one. A scene may start and end in full motion, so
# movement is no input, but it does count against dead time. The log counts whole ticks, so an edge may be one tick short.
SCENE_PADDING_MILLIS = 1000
MAX_IDLE_MILLIS = 1500
TICK_MILLIS = 50
# A 160 by 90 luma sample from the middle of the world, below the clock and the panels' changing numbers.
WORLD_SAMPLE = "crop=iw*0.6:ih*0.4:iw*0.2:ih*0.3,scale=160:90:flags=area"
REPEAT_DIFF = 0.04
# The world sample below the performance panel, without the crosshair in its middle, and beside the panel.
WORLD_ALONE = {"below": "crop=160:78:0:12,delogo=x=74:y=26:w=12:h=14", "beside": "crop=132:12:28:0"}
# From the darkest to the brightest spot of both parts. Measured in four films: 6 to 8 in empty blue sky, at least 34
# elsewhere.
PLAIN_CONTRAST = 10
# Water and lava change every 2 ticks in a still shot ("frametime": 2 in water_still.png.mcmeta).
TEXTURE_FRAMES_PER_SECOND = 10
# Half a second covers ten ticks at the recording rate. In AcceleratedDamage the weakest tick in each such
# run reached 0.59 mean luma change underwater. The still-camera fire sample in MotionTest reaches 1.90.
MOTION_WINDOW_MILLIS = 500
STILL_CAMERA_DIFF = 2.0
# One pixel of a 1080p picture at the film's 70 degree field of view. A smaller turn need not change it.
PIXEL_DEGREES = 70 / 1080
# Blocks a tick, as the recorder's VISIBLE_STEP for each of its three frames.
VISIBLE_BLOCKS = 0.012
# The keys that walk. The client GameTest starts with the game's own key bindings.
WALK_KEYS = {"key.keyboard.w", "key.keyboard.a", "key.keyboard.s", "key.keyboard.d"}
# FilmMove.java.
WALK, TURN, NEW_START = "R24 walk", "R24 turn", "R25 start"
# The overlay's reading covers the last second, so one long tick shows in it for that long.
SAME_DIP_MILLIS = 1000.0
# The clock's digits are white and the box behind them darkens even a white sky to 111 of 255.
LIT = 165
MISREAD_CELLS = 2
CLOCK_TOLERANCE_FRAMES = 1


def card_failures(meta: dict) -> list[str]:
    """R23 for a take's metadata."""
    gpu = meta.get("gpu") or {}
    failures = []
    software = (meta.get("boundaries") or {}).get("perfSoftwareRenderer") == "true"
    if gpu.get("active") is not True or software:
        failures.append(f"R23 FAIL no graphics card drew the take (renderer {meta.get('glRenderer') or 'unknown'}): record it again on a card")
    if meta.get("videoEncoder") != CARD_ENCODER:
        failures.append(f"R23 FAIL the take was compressed with {meta.get('videoEncoder') or 'an unknown encoder'}, "
                        f"not with {CARD_ENCODER}: record it again on a card")
    fps = str(meta.get("fps") or "")
    if not fps.isdecimal() or int(fps) < FILM_FPS:
        failures.append(f"R23 FAIL the take has {fps or 'an unknown number of'} frames a second, "
                        f"fewer than {FILM_FPS}: record it again")
    return failures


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


class Pictures(NamedTuple):
    """What the checks read off the film's pictures, one entry for every frame."""
    # The lit cells of the stopwatch's box as a bit mask.
    clocks: list[int]
    # The mean change of the world sample's brightness since the frame before.
    changes: list[float]
    # Whether the world sample is one plain colour, such as empty sky, on which no movement shows.
    plain: list[bool]


def read_pictures(video: Path, clock: tuple[int, int]) -> Pictures:
    """Reads the whole film once. `clock` is the left and top edge of the stopwatch. The card decodes it, the processor measures the two small parts the checks look at."""
    scale = clock_scale(video_height_and_rate(video)[0])
    width, height, _ = clock_picture(clock_text(Fraction(0)), 1)
    left, top = clock
    chains = [
        f"[0:v]{flipbook.CARD.fetch},split=2[top][middle]",
        # Crops before the conversion to grey, so an odd margin rounds as it did when the clock was laid over the film.
        f"[top]crop={width * scale}:{height * scale}:{left}:{top},format=gray,scale={width}:{height}:flags=area[clock]",
        f"[middle]{WORLD_SAMPLE},signalstats,{flipbook.statistic('YDIF', flipbook.CHANGE_NUMBERS)},"
        f"split={len(WORLD_ALONE)}{''.join(f'[{part}]' for part in WORLD_ALONE)}",
        *(f"[{part}]{area},signalstats,{flipbook.statistic('YMIN', f'{part}-darkest.txt')},"
          f"{flipbook.statistic('YMAX', f'{part}-brightest.txt')},nullsink" for part, area in WORLD_ALONE.items()),
    ]
    with tempfile.TemporaryDirectory() as directory:
        pixels = subprocess.run(
            ["ffmpeg", "-v", "error", *flipbook.CARD.decode, "-i", str(video.resolve()), "-filter_complex", ";".join(chains),
             "-map", "[clock]", "-fps_mode", "passthrough", "-f", "rawvideo", "-"],
            stdout=subprocess.PIPE, check=True, cwd=directory).stdout
        changes, *darkest_and_brightest = (
            flipbook.statistics_in((Path(directory) / name).read_text()) for name in
            [flipbook.CHANGE_NUMBERS, *(f"{part}-{end}.txt" for part in WORLD_ALONE for end in ("darkest", "brightest"))])
    cells = width * height
    return Pictures([clock_mask(pixels[start:start + cells]) for start in range(0, len(pixels), cells)], changes,
                    [max(spots) - min(spots) <= PLAIN_CONTRAST for spots in zip(*darkest_and_brightest, strict=True)])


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


def advancement_failures(events: list[dict], stages: list[dict], fps: Fraction) -> list[str]:
    lists = [event["text"] for event in events if event["event"] == "advancements"]
    if len(lists) != 1:
        return ["R17 FAIL expected one list of the mod's advancements in the recording"]
    required = set(lists[0].split(",")) if lists[0] else set()
    silent = {key[1:] for key in required if key.startswith("!")}
    missing = {key for key in required if not key.startswith("!")}
    if silent:
        print("R17 silent advancements (no chat announcement): " + ", ".join(sorted(silent)))
    unread = set(missing)
    for start, end, _ in kept_footage(stages, fps):
        for shown in in_footage(events, "advancement_shown", start, end):
            unread.discard(shown["text"])
        for earned in in_footage(events, "earned", start, end):
            missing.discard(earned["text"])
        for award in in_footage(events, "award", start, end):
            silent.discard(award["text"])
    return ([f"R17 FAIL the film never shows the player earning {key}" for key in sorted(missing)]
            + [f"R17 FAIL the film never rests the cursor on {key} in the advancements screen. End it with a scene that calls "
               "ClientGameTestAdvancements.show(context, \"<mod id>\")" for key in sorted(unread)]
            + [f"R17 FAIL the player did not earn silent advancement {key} in the cut" for key in sorted(silent)])


def pacing_failures(events: list[dict], stages: list[dict], fps: Fraction) -> list[str]:
    failures = []
    for stage in stages:
        start = stage["sourceStartMillis"]
        end = start + float((stage["endFrameExclusive"] - stage["startFrame"]) * 1000 / fps)
        markers = in_footage(events, "stage_start", start, end)
        cuts = [start] + [m["time_millis"] for m in markers if m["stage_id"] != stage["stage"]
                          or m["time_millis"] - start > MAX_IDLE_MILLIS] + [end]
        for left, right in zip(cuts, cuts[1:]):
            ticks = in_footage(events, "tick", left, right)
            inputs = [e["time_millis"] for e in ticks if e.get("press") or e.get("release")]
            inputs.extend(e["time_millis"] for kind in ("chat", "typed") for e in in_footage(events, kind, left, right))
            motion = [e["time_millis"] for e in ticks if e["moved"]]
            for kind, x, y in (("view", "yaw", "pitch"), ("cursor", "x", "y")):
                samples = in_footage(events, kind, left, right)
                for a, b in zip(samples, samples[1:]):
                    if a[x] != b[x] or a[y] != b[y]:
                        inputs.append(b["time_millis"])
                    elif b.get("travel"):
                        motion.append(b["time_millis"])
            action = inputs + motion
            # A fuse, a fire or a falling drop that the film waits for is what the scene shows.
            outcomes = [e["time_millis"] for e in in_footage(events, "outcome", left, right)]
            for edge, padding, idle in (
                    ("start", min(inputs, default=right) - left, min(action, default=right) - left),
                    ("end", right - max(inputs, default=left), right - max(action + outcomes, default=left))):
                if padding < SCENE_PADDING_MILLIS - TICK_MILLIS:
                    failures.append(f"R18 FAIL stage {stage['stage']}: only {padding:.0f} ms without input at the {edge}, "
                                    f"expected {SCENE_PADDING_MILLIS}")
                if idle > MAX_IDLE_MILLIS:
                    failures.append(f"R18 FAIL stage {stage['stage']}: {idle:.0f} ms idle at the {edge}")
    return failures


class Scene(NamedTuple):
    """What the event log says about one stage."""
    name: str
    # Those with a camera: a loading screen has none.
    ticks: list[dict]
    # The moves that the film's code gives a reason for.
    allowed: set[str]


def filmed_scenes(events: list[dict]) -> list[Scene]:
    scenes = []
    is_open = False
    for event in events:
        kind = event["event"]
        if kind == "stage_start":
            scenes.append(Scene(event["stage_id"], [], set()))
        if kind in ("stage_start", "stage_end"):
            is_open = kind == "stage_start"
        elif is_open and kind == "tick" and event["yaw"] is not None:
            scenes[-1].ticks.append(event)
        elif is_open and kind == "setting_opt_out":
            scenes[-1].allowed.add(event["setting"])
    return [scene for scene in scenes if scene.ticks]


def turned_degrees(before: dict, after: dict) -> float:
    yaw = (after["yaw"] - before["yaw"] + 180.0) % 360.0 - 180.0
    return math.hypot(yaw, after["pitch"] - before["pitch"])


def move_failures(events: list[dict]) -> list[str]:
    failures = []
    for scene in filmed_scenes(events):
        walked = sum(tick["moved"] for tick in scene.ticks
                     if VISIBLE_BLOCKS <= (tick["moved"] or 0.0) < TELEPORT_BLOCKS
                     and WALK_KEYS & {*tick["down"], *tick.get("press", ())})
        turned = sum(degrees for before, after in zip(scene.ticks, scene.ticks[1:])
                     if after["moved"] is not None and after["moved"] < TELEPORT_BLOCKS
                     and (degrees := turned_degrees(before, after)) >= PIXEL_DEGREES)
        if walked and WALK not in scene.allowed:
            failures.append(f"R24 FAIL stage {scene.name}: the player walks {walked:.1f} blocks. Place the player so that the scene "
                            "works from one spot, or say why it can't with ClientGameTestStages.allowWalk(context, \"<reason>\")")
        if turned and TURN not in scene.allowed:
            failures.append(f"R24 FAIL stage {scene.name}: the camera turns {turned:.1f} degrees. Aim so that one view shows the "
                            "whole scene, or say why it can't with ClientGameTestStages.allowTurn(context, \"<reason>\")")
    return failures


def start_failures(events: list[dict]) -> list[str]:
    failures = []
    scenes = filmed_scenes(events)
    for before, after in zip(scenes, scenes[1:]):
        first, second = before.ticks[0], after.ticks[0]
        away = math.dist(*((tick["x"], tick["y"], tick["z"]) for tick in (first, second)))
        turned = turned_degrees(first, second)
        if (away >= VISIBLE_BLOCKS or turned >= PIXEL_DEGREES) and NEW_START not in after.allowed:
            failures.append(f"R25 FAIL stage {after.name}: it starts {away:.1f} blocks and {turned:.1f} degrees away from the start of "
                            f"{before.name}. Start both at one place with one view, or say why the scene needs another with "
                            "ClientGameTestStages.allowNewStart(context, \"<reason>\")")
    return failures


def camera_moves(events: list[dict], stages: list[dict], fps: Fraction) -> set[int]:
    """The frames in which the camera turns or travels, also a free camera that leaves the player behind."""
    frames = set()
    teleports = teleport_ticks(events)
    for start, end, offset in kept_footage(stages, fps):
        views = in_footage(events, "view", start, end)
        frames |= {round((offset + b["time_millis"] - start) * fps / 1000) for a, b in zip(views, views[1:])
                   if not {b["client_tick"], b["client_tick"] - 1} & teleports
                   and (b.get("travel") or turned_degrees(a, b) >= PIXEL_DEGREES)}
    return frames


def stepped_motion(changes: list[float], fps: Fraction, moves: set[int], start: int, end: int) -> list[str]:
    """Find regular jumps within one uncut shot, including its last half second."""
    size = math.ceil(fps * MOTION_WINDOW_MILLIS / 1000)
    if end - start < size:
        return []
    for offset in range(start, end, size):
        first = min(offset, end - size)
        # The first picture's change measures the cut, not movement within the shot.
        begin = max(start + 1, first)
        stop = first + size
        threshold = STILL_CAMERA_DIFF if moves.isdisjoint(range(begin, stop)) else REPEAT_DIFF
        window = changes[begin:stop]
        for stride in range(2, round(fps) // TEXTURE_FRAMES_PER_SECOND):
            for phase in range(stride):
                low = min(window[phase::stride])
                if low < threshold:
                    continue
                high = max(value for i, value in enumerate(window) if i % stride != phase)
                if low > 2 * high:
                    return [f"R19 FAIL the picture moves every {stride} frames at {float(first / fps):.3f} s"]
    return []


def moved_ticks(ticks: Iterable[dict]) -> set[int]:
    # RecordingEventLog.view labels the frames after a tick with clientTicks + 1.
    return {e["client_tick"] + 1 for e in ticks
            if e.get("client_tick") is not None and VISIBLE_BLOCKS <= (e["moved"] or 0) < TELEPORT_BLOCKS}


def motion_failures(changes: list[float], plain: list[bool], events: list[dict], stages: list[dict], fps: Fraction) -> list[str]:
    if not stages or len(changes) != stages[-1]["endFrameExclusive"]:
        return [f"R19 FAIL measured {len(changes)} pictures, expected the full cut"]
    failures = []
    moves = camera_moves(events, stages, fps)
    teleports = teleport_ticks(events)
    moving_in_take = moved_ticks(e for e in events if e["event"] == "tick")
    pieces = kept_footage(stages, fps)
    for i, (start, end, offset) in enumerate(pieces):
        end_frame = round(pieces[i + 1][2] * fps / 1000) if i + 1 < len(pieces) else len(changes)
        failures += stepped_motion(changes, fps, moves, round(offset * fps / 1000), end_frame)
        views = in_footage(events, "view", start, end)
        moving_ticks = moved_ticks(in_footage(events, "tick", start, end))
        starting_frames = set()
        previous = None
        for a, b in zip(views, views[1:]):
            frame = min(round((offset + b["time_millis"] - start) * fps / 1000), end_frame - 1)
            # The view may rest between a teleport and the slide into a seat, so only the frames that move count there.
            # See turn_jumps for the ticks.
            if {b["client_tick"], b["client_tick"] - 1} & teleports:
                previous = None
            turned = turned_degrees(a, b)
            tick = b["client_tick"]
            if turned < PIXEL_DEGREES:
                # In the films checked so far, a movement showed only from the second frame after its first tick.
                if tick in moving_ticks and tick - 1 not in moving_in_take and tick != a["client_tick"]:
                    starting_frames.add(frame)
                    continue
                if tick not in moving_ticks and not b.get("travel"):
                    continue
            first = previous[1] + 1 if previous and b["client_tick"] - previous[0] <= 1 else frame
            previous = b["client_tick"], frame
            for index in range(first, frame + 1):
                if index > 0 and plain[index] and plain[index - 1]:
                    continue
                if index not in starting_frames and changes[index] < REPEAT_DIFF:
                    failures.append(f"R19 FAIL repeated picture during motion at frame {index} ({float(index / fps):.3f} s)")
                    break
            else:
                continue
            break
    return failures


def film_failures(pictures: Pictures, fps: Fraction, events: list[dict], stages: list[dict]) -> list[str]:
    return (clock_failures(pictures.clocks, fps) + turn_failures(events, stages, fps)
            + cursor_failures(events, stages, fps) + server_failures(events, stages, fps)
            + advancement_failures(events, stages, fps) + pacing_failures(events, stages, fps)
            + motion_failures(pictures.changes, pictures.plain, events, stages, fps)
            + move_failures(events) + start_failures(events))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", type=Path, help="the cut film, with its .stages.json beside it")
    parser.add_argument("--events", required=True, type=Path, help="the take's .events.jsonl")
    parser.add_argument("--metadata", required=True, type=Path, help="the take's .json from the recorder")
    args = parser.parse_args(argv)
    events = [json.loads(line) for line in args.events.read_text().splitlines()]
    stages = json.loads(args.video.with_suffix(".stages.json").read_text())
    fps = video_height_and_rate(args.video)[1]
    failures = card_failures(json.loads(args.metadata.read_text())) \
        + film_failures(
            read_pictures(args.video, clock_place(events, stages[0]["sourceStartMillis"])), fps, events, stages)
    note = server_note(events, stages, fps)
    if note:
        print(note)
    passed = f"R11, R12, R14, {'' if note else 'R16, '}R17, R18, R19 and R23 to R25 pass."
    print("\n".join(failures) if failures else passed)
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
