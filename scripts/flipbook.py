#!/usr/bin/env python3
"""Turns a recording into a flipbook a reviewer can read in full: tiles of the frames that changed, and under
each row of tiles the player's input drawn from the event log.

usage: flipbook.py VIDEO.mp4 EVENTS.jsonl META.json [--out DIR] [--gui-scale N] [--cap NAME=X,Y,W,H]
                   [--caption-box X,Y,W,H]

DIR defaults to VIDEO.flipbook beside the video. It holds the sheets (PNG), `index.md` (the sheets, the stages, the
repeated frames and every press while down) and `changed-pixels.csv` (the measurement behind every keep or drop).
A sheet has up to ROWS rows of COLUMNS tiles, so at most TILES_PER_IMAGE changed frames. A row holds the tiles of one
stretch, the rows of consecutive stretches follow each other down the sheets, and a band naming the stretch stands
above its first row and above the first row of every sheet. Needs ffmpeg, ffprobe and Python 3.

Stages. The event log's `stage_start` and `stage_end` lines cut the film into stages. The frames before the first
stage, between two stages and after the last one are stretches of their own, named `unstaged-N`, so every frame of
the video is in exactly one stretch. A film that marks no stage has each caption's time on screen as a stage (the
`span` lines the game wrote, or for an older log the ticks' `caption`), so the rules R2 and R3 run on every film.
R2 fails a stage whose end marker and STAGE_TAIL_MS tail lie beyond the video's last frame. A stretch's first frame
is always drawn. A frame's time is the metadata's `boundaries.selectedStartEpochSeconds` plus its presentation time
in the video, the same clock as `time_millis`.

One reading. ffmpeg reads the video once for all measurements below. The graphics card decodes and shrinks the
pictures, and a host without an NVIDIA card gets an error. `trim_stages.py --flipbook DIR` takes the measurements while
it cuts the film.

Repeats. ffmpeg reduces every frame to an ANALYSIS_WIDTH-wide RGB picture. A frame is a repeat when fewer than
CHANGED_PIXELS of its pixels have a colour channel that differs by more than PIXEL_DELTA levels from the last frame
that was drawn in its stretch (not from the frame just before it, so a slow change that adds up over many frames is
still drawn when it passes the threshold). Repeats are listed in `index.md` as frame ranges and not drawn. Both
thresholds come from the measurement in the README's "Flipbook" section.

Input strip. A band sits under each row of tiles. Its columns are the tiles' columns: column c covers the time from
tile c's frame to the next drawn frame (or the end of the stretch or of the video), so a mark's x tells which tile it
belongs to and how far into the gap after it. One lane per key pressed or held under the row's tiles, in the order
the stretch first uses them: a blue bar while the key is down, a green mark at each press, an orange mark at each
release, and a red mark with the tick number at each press that found the key already down. Every press and release
in the log is a mark of its own, side by side when a tick has several, in an order that is a layout and not a time.
A press and release in one client tick has no bar to show, so it gets a short bar. The strip is drawn from `tick`
and `input_end` lines only, never from pixels.

Frame numbers and flags (format G). The same reading fills `frames.tsv` (one row of numbers for every frame),
`flags.md` (the log as frames, the runs of identical frames, and the flags) and `crops/` (a full-detail picture of
each flagged frame). The flags are a cap lit with no logged press, an almost black picture, STILL_MIN_RUN or more
identical frames, and a caption box that changes and changes back. The metadata does not say where the input
overlay's caps and the caption panel are in the video, so `overlay_geometry` derives them from the recorder's layout
rules and the options replace what it derives.

Output directory. A run writes `flipbook-manifest.json` listing its files, and the next run into the same directory
removes those files and no others. A directory with files and no manifest is refused, and so is a name taken by a
file, directory or symlink the manifest does not list.
"""
import argparse
import bisect
import collections
import contextlib
import functools
import itertools
import json
import math
import re
import shutil
import statistics
import subprocess
import sys
import tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Iterable, NamedTuple

TILE_WIDTH = 384
COLUMNS = 5
ROWS = 4
TILES_PER_IMAGE = COLUMNS * ROWS

ANALYSIS_WIDTH = 256
PIXEL_DELTA = 12
CHANGED_PIXELS = 1
CHANNELS = 3
SHEET_WRITERS = 4

LANE_HEIGHT = 24
BAR_HEIGHT = 8
MARK_WIDTH = 4
MARK_GAP = 2
PRESS_WHILE_DOWN_WIDTH = 6
LANE_LABEL_SIZE = 14
TICK_LABEL_WIDTH = 40
COUNT_LABEL_WIDTH = 100
TILE_LABEL_SIZE = 16
HEADER_HEIGHT = 24

DOWN = "down"
PRESS = "press"
RELEASE = "release"
PRESS_WHILE_DOWN = "press_while_down"
BACKGROUND = "background"
GRID = "grid"
HEADER = "header"
COLORS = {BACKGROUND: "0x202020", GRID: "0x555555", DOWN: "0x4aa3ff", PRESS: "0x2ecc40",
          RELEASE: "0xffa500", PRESS_WHILE_DOWN: "0xff0000", HEADER: "0x2b3a67"}
INPUT_EVENTS = ("tick", "input_end")
MANIFEST = "flipbook-manifest.json"

# Format G. The thresholds are the ones the frame-format comparison measured (a3072-frame-formats, formats.py).
G_WIDTH = 480
LIT_EXCESS = 45
DARK_FRACTION = 0.25
REPEAT_DIFF = 0.04
STILL_MIN_RUN = 3
STILL_FLAG_MAX = 8
CAPTION_SPIKE = 5.0
DARK_WINDOW_LEAD = 1
DARK_WINDOW_TRAIL = 4
CHANGE_SCALE = 10
SCREEN_LAG_FRAMES = 1
LOG_LEAD_FRAMES = 1
LOG_TRAIL_FRAMES = 2
CROP_MARGIN = 8
CAP_ZOOM = 2
# Rule checks. R3: a run of identical frames inside a stage longer than MAX_FROZEN_FRAMES (half a second at the
# recording's 30 fps) fails unless a hold the film declared covers it, HOLD_SLACK_FRAMES either side of the hold
# for the lag between the log's clock and the screen (SCREEN_LAG_FRAMES, LOG_LEAD_FRAMES). R2: the film must hold
# every stage through its end marker and STAGE_TAIL_MS (STAGE_TAIL_TICKS of the game's 50 ms ticks, as the
# harness's rule needs for the last caption).
RULE_FAILURE_STATUS = 3
MAX_FROZEN_FRAMES = 15
HOLD_SLACK_FRAMES = 2
# The menu cursor is small, so a step of a few video pixels, as at the slow end of a drag, leaves two pictures
# "identical" (REPEAT_DIFF). A longer step that changes no picture is a frozen recording.
UNSEEN_CURSOR_STEP = 5.0
STAGE_TAIL_MS = 200
# A film that marks no stage has each caption's time on screen as a stage, named by the caption's first characters.
SPAN_NAME_CHARS = 40
FLAGGED_CAPS = ("LMB", "RMB")
CAP_KEYS = {"LMB": "key.mouse.left", "RMB": "key.mouse.right"}
LIT_CAPS = ("LMB", "RMB", "W")
# What `measuring` writes.
LUMA_NUMBERS = "luma.txt"
CHANGE_NUMBERS = "change.txt"
CAPTION_NUMBERS = "caption.txt"
CAP_NUMBERS = "caps.gray"
# `save_crops` puts the flagged frames this far apart in time, more than any video's keyframes are.
SLOT_SECONDS = 1000
# A decoder may need this many pictures after one to put it out: x264's and nvenc's most reordered pictures are 16.
REORDER_FRAMES = 16
FRAMES_FILE = "frames.tsv"
FLAGS_FILE = "flags.md"
CROPS_DIR = "crops/"

# The recorder's overlay layout in GUI pixels (FilmKeyboard and InputOverlay.videoRects, ClientGameTestRecordingHud.panelWidth
# and panelHeight, ClientGameTestOptions.options). The recording's metadata holds none of it, so a run derives it here.
SHOWCASE_PROFILE = "showcase"
RECORDING_GUI_SCALE = 3
MIN_GUI_WIDTH = 320
MIN_GUI_HEIGHT = 240
OVERLAY_TRANSITION_MS = 100
INTERVAL_RATIO_DIGITS = 3
KEYBOARD_WIDTH = 657
KEYBOARD_HEIGHT = 178
KEY_HEIGHT = 27
SCREEN_MARGIN = 5
# The keys whose light the analysis reads, as (x, y, width) in video pixels from the keyboard's top left corner, which
# is the same at every GUI scale. The mouse sits above the keyboard. `InputOverlayFlipbookGeometryTest` runs
# `overlay_cells` and fails when `FilmKeyboard` disagrees.
CAP_CELLS = {"W": (76, 61, 27), "A": (54, 90, 27), "S": (83, 90, 27), "D": (112, 90, 27), "Space": (126, 148, 158),
             "LMB": (482, -94, 56), "RMB": (598, -94, 56), "SHIFT": (3, 119, 63), "CTRL": (3, 148, 49)}
# The part of each key above its legend.
PATCH_INSET = 2
PATCH_HEIGHT = 3
FILM_CLOCK_WIDTH = 48
CAPTION_PADDING = 4
CAPTION_LINE = 11
CAPTION_LINE_GAP = 2
CAPTION_LINES_SHOWCASE = 4
CAPTION_LINES_TEST = 10


class Card(NamedTuple):
    """ffmpeg's options and filters that decode, scale and compress full-size pictures on the graphics card."""
    decode: tuple
    scale: str
    # Brings a picture to the processor.
    fetch: str
    encode: tuple


# `use_filters=0` is the card's own bilinear reading, which at half the size is the mean of each 2x2 pixels. ffmpeg's
# generic filter, its default for a smaller picture, blurs across them.
CARD = Card(("-hwaccel", "cuda", "-hwaccel_output_format", "cuda"),
            "scale_cuda={}:{}:interp_algo=bilinear:use_filters=0", "hwdownload,format=nv12",
            ("-c:v", "h264_nvenc", "-preset", "p4", "-rc", "constqp", "-qp", "18", "-bf", "3", "-temporal-aq", "1",
             "-rc-lookahead", "20"))


class Stage(NamedTuple):
    id: str
    start_ms: int
    end_ms: int


class Segment(NamedTuple):
    name: str
    start_ms: float
    end_ms: float
    staged: bool


class Bar(NamedTuple):
    key: str
    start_ms: int
    end_ms: int


class Mark(NamedTuple):
    kind: str
    key: str
    time_ms: int
    tick: int
    client_tick: int


class Box(NamedTuple):
    x: int
    y: int
    w: int
    h: int
    kind: str


class Label(NamedTuple):
    x: int
    y: int
    text: str
    kind: str


class Strip(NamedTuple):
    height: int
    boxes: list
    labels: list


def read_events(path) -> list:
    return [json.loads(line) for line in Path(path).read_text(encoding="utf-8").splitlines() if line.strip()]


def stages_from(events) -> list:
    """Each `stage_start` with the first later `stage_end` of the same id; a start with no end runs to the log's end."""
    last_ms = max((e["time_millis"] for e in events), default=0)
    ends = [(e["time_millis"], e["stage_id"]) for e in events if e["event"] == "stage_end"]
    used = [False] * len(ends)
    stages = []
    for e in events:
        if e["event"] != "stage_start":
            continue
        end = last_ms + 1
        for index, (end_ms, stage_id) in enumerate(ends):
            if not used[index] and stage_id == e["stage_id"] and end_ms >= e["time_millis"]:
                used[index] = True
                end = end_ms
                break
        stages.append(Stage(e["stage_id"], e["time_millis"], end))
    return sorted(stages, key=lambda s: s.start_ms)


def caption_spans_from(events) -> list:
    """One stage per run of ticks with the same caption on screen, from its first tick to the first tick with another
    caption or none, or to the last tick. Ticks with no caption are in no span."""
    spans = []
    caption = ""
    start = 0
    last_ms = 0
    for e in events:
        if e["event"] != "tick":
            continue
        now = e.get("caption", "")
        if now != caption:
            if caption:
                spans.append(Stage(caption[:SPAN_NAME_CHARS], start, e["time_millis"]))
            caption = now
            start = e["time_millis"]
        last_ms = e["time_millis"]
    if caption:
        spans.append(Stage(caption[:SPAN_NAME_CHARS], start, last_ms))
    return spans


def spans_from(events) -> list:
    """The caption spans the game persisted, one `span` line each, ending at its `time_millis`, and the ones it
    opened (`span_start`) and never closed, which run to the last tick: a log that ends in the middle of a caption
    has that caption's stretch judged as a stage, not left unstaged."""
    closed = [Stage(e["stage_id"], e["start_millis"], e["time_millis"]) for e in events if e["event"] == "span"]
    unfinished = collections.Counter((e["stage_id"], e["start_millis"]) for e in events if e["event"] == "span_start")
    unfinished.subtract(collections.Counter((s.id, s.start_ms) for s in closed))
    last_ms = max((e["time_millis"] for e in events if e["event"] == "tick"), default=0)
    still_open = [Stage(stage_id, start, max(start, last_ms))
                  for (stage_id, start), count in unfinished.items() for _ in range(count)]
    return sorted(closed + still_open, key=lambda s: s.start_ms)


def film_stages_from(events) -> list:
    """The stages R2 and R3 judge: the ones the film marked, else the spans the game persisted, else the caption
    spans inferred from the ticks (a log written before spans were persisted)."""
    return stages_from(events) or spans_from(events) or caption_spans_from(events)


def segments_from(stages) -> list:
    """The stages in order with an `unstaged-N` stretch in every gap, so the segments tile the whole time line. A
    stage that starts inside the one before it starts where that one ends."""
    segments = []
    cursor = -math.inf
    gaps = 0
    for stage in stages:
        start = max(stage.start_ms, cursor)
        if stage.end_ms <= start:
            continue
        if start > cursor:
            gaps += 1
            segments.append(Segment(f"unstaged-{gaps}", cursor, start, False))
        segments.append(Segment(stage.id, start, stage.end_ms, True))
        cursor = stage.end_ms
    gaps += 1
    segments.append(Segment(f"unstaged-{gaps}", cursor, math.inf, False))
    return segments


def segment_of_frames(frame_ms, segments) -> list:
    """For every frame, the index of the segment holding its time: start inclusive, end exclusive."""
    starts = [s.start_ms for s in segments]
    return [bisect.bisect_right(starts, t) - 1 for t in frame_ms]


@functools.lru_cache
def lanes(size: int, value: int) -> int:
    """`size` bytes of 16-bit lanes that each hold `value`."""
    return int.from_bytes(value.to_bytes(2, "little") * (size // 2), "little")


# Holds the frame last drawn and the one before, which the next is compared with.
@functools.lru_cache(maxsize=2)
def halves(frame: bytes) -> tuple:
    """The even and the odd bytes, each in a 16-bit lane."""
    number, low = int.from_bytes(frame, "little"), lanes(len(frame), 0xFF)
    return number & low, number >> 8 & low


def changed_pixels(a: bytes, b: bytes, delta: int) -> int:
    """Pixels with a colour channel that differs by more than `delta` levels. A frame holds its CHANNELS colours one
    after the other, a byte for each pixel, and an even number of pixels.

    The bytes are compared all at once, as 16-bit lanes of one large number: a lane holds a + (255 - b), and reaches 512
    with 256 - delta added when a is more than `delta` above b. No lane overflows into the next."""
    if a == b:
        return 0
    size, pixels = len(a), len(a) // CHANNELS
    low, room, passed = lanes(size, 0xFF), lanes(size, 0x100 - delta), lanes(pixels, 0x200)
    changed = 0
    for first, second in zip(halves(a), halves(b)):
        above, below = first + (second ^ low), second + (first ^ low)
        over = above + room | below + room
        changed += ((over | over >> 8 * pixels | over >> 16 * pixels) & passed).bit_count()
    return changed


class Decision(NamedTuple):
    kept: bool
    reference: int
    changed: int


def classify(frames: Iterable[bytes], segment_of, pixel_delta=PIXEL_DELTA, min_changed=CHANGED_PIXELS) -> list:
    """Keep or drop every frame. A segment's first frame is kept; any other is dropped when under `min_changed` pixels
    differ by more than `pixel_delta` from the last kept frame of its segment. `reference` is that last kept frame
    (the frame itself when kept); `changed` is the pixel count the decision used (-1 for a segment's first frame)."""
    decisions = []
    reference = None
    reference_frame = -1
    previous_segment = None
    for index, frame in enumerate(frames):
        if segment_of[index] != previous_segment:
            previous_segment = segment_of[index]
            reference, reference_frame = frame, index
            decisions.append(Decision(True, index, -1))
            continue
        changed = changed_pixels(reference, frame, pixel_delta)
        if changed >= min_changed:
            reference, reference_frame = frame, index
            decisions.append(Decision(True, index, changed))
        else:
            decisions.append(Decision(False, reference_frame, changed))
    return decisions


def repeat_ranges(decisions) -> list:
    """Runs of dropped frames as (first, last, kept frame they repeat)."""
    ranges = []
    for index, decision in enumerate(decisions):
        if decision.kept:
            continue
        if ranges and ranges[-1][1] == index - 1 and ranges[-1][2] == decision.reference:
            ranges[-1] = (ranges[-1][0], index, decision.reference)
        else:
            ranges.append((index, index, decision.reference))
    return ranges


def pages(frames, per_image=TILES_PER_IMAGE) -> list:
    return [frames[i:i + per_image] for i in range(0, len(frames), per_image)]


def input_timeline(events):
    """(bars by key, marks) from the `tick` and `input_end` lines. A key is down from its press to its release.
    Every press, press while down and release in a line is a mark of its own, however many of one kind a key has in
    the line. A press while down (`press_while_down`) leaves the bar running. Each other press of a key opens a bar,
    and one that finds the previous bar still running closes it first, so that press comes after a release. A bar
    opened and closed in one tick has zero length. What `down` says after the tick wins over the press and release
    lists, and a key still down at the last line ends there. The marks of one key in one line are listed as far as
    their kinds fix an order (a press while down comes before the release that frees the key, a press that follows a
    release comes after it) and otherwise in the order press, press while down, release: the log's lists do not say
    which of two events in one tick came first."""
    open_since = {}
    bars = {}
    marks = []
    last_ms = 0

    def close(key, t):
        bars.setdefault(key, []).append(Bar(key, open_since.pop(key), t))

    for e in events:
        if e["event"] not in INPUT_EVENTS:
            continue
        t = e["time_millis"]
        last_ms = t
        pressed, released = collections.Counter(e.get("press", [])), collections.Counter(e.get("release", []))
        while_down = collections.Counter(e.get("press_while_down", []))
        held = e.get("down", [])
        for key in dict.fromkeys([*pressed, *released, *held]):
            was_down = key in open_since
            fresh = max(0, pressed[key] - while_down[key])
            kinds = [PRESS] * fresh + [PRESS_WHILE_DOWN] * while_down[key] + [RELEASE] * released[key]
            if was_down and fresh:
                kinds = [PRESS_WHILE_DOWN] * while_down[key] + [RELEASE] * released[key] + [PRESS] * fresh
            marks += [Mark(kind, key, t, e["tick"], e["client_tick"]) for kind in kinds]
            if was_down and (fresh or key not in held):
                close(key, t)
            for opened in range(fresh):
                if opened == fresh - 1 and key in held:
                    open_since[key] = t
                else:
                    bars.setdefault(key, []).append(Bar(key, t, t))
            if key in held and key not in open_since:
                open_since[key] = t
    for key in list(open_since):
        close(key, last_ms)
    return bars, marks


def lanes_in(bars, marks, start_ms, end_ms) -> list:
    """The keys pressed, released or down inside [start_ms, end_ms), in order of first appearance."""
    seen = {}
    for mark in marks:
        if start_ms <= mark.time_ms < end_ms:
            seen.setdefault(mark.key, mark.time_ms)
    for key_bars in bars.values():
        for bar in key_bars:
            if bar.start_ms < end_ms and max(bar.end_ms, bar.start_ms + 1) > start_ms:
                seen.setdefault(bar.key, max(bar.start_ms, start_ms))
    return sorted(seen, key=lambda key: seen[key])


def lanes_for_row(stretch_lanes, bars, marks, cells) -> list:
    """The stretch's lanes that have a mark or a bar under the row's tiles, in the stretch's order."""
    active = set(lanes_in(bars, marks, cells[0][0], cells[-1][1]))
    return [key for key in stretch_lanes if key in active]


def key_label(key: str) -> str:
    for prefix in ("key.keyboard.", "key."):
        if key.startswith(prefix):
            return key[len(prefix):]
    return key


def cell_x(t, cell, column) -> int:
    t0, t1 = cell
    fraction = min(1.0, max(0.0, (t - t0) / (t1 - t0)))
    return column * TILE_WIDTH + round(fraction * TILE_WIDTH)


def strip_layout(cells, bars, marks, lanes) -> Strip:
    """Boxes and labels of one band. `cells` holds one (start_ms, end_ms) per tile of the row; cell c fills
    x from c * TILE_WIDTH. An empty `lanes` gives a one-lane band that says there was no input. The marks of one key
    in one tick sit side by side, MARK_GAP apart, from the tick's x or from as far left as lets them all fit in the
    cell: their left-to-right order is a layout, not the order they happened in within the tick."""
    height = max(1, len(lanes)) * LANE_HEIGHT
    boxes, labels = [], []
    for column in range(1, COLUMNS):
        boxes.append(Box(column * TILE_WIDTH, 0, 1, height, GRID))
    if not lanes:
        labels.append(Label(4, 2, "no input under these tiles", GRID))
        return Strip(height, boxes, labels)
    for lane, key in enumerate(lanes):
        top = lane * LANE_HEIGHT
        if lane:
            boxes.append(Box(0, top, COLUMNS * TILE_WIDTH, 1, GRID))
        labels.append(Label(4, top + 2, key_label(key), GRID))
    row = {key: lane for lane, key in enumerate(lanes)}
    groups = {}
    for mark in marks:
        if mark.key in row:
            groups.setdefault((mark.key, mark.time_ms), []).append(mark)
    for column, (t0, t1) in enumerate(cells):
        left = column * TILE_WIDTH
        placed = {}
        for (key, time_ms), group in groups.items():
            if t0 <= time_ms < t1:
                width = group_width(group)
                counted = width > TILE_WIDTH
                if counted:
                    width = counted_width(group)
                x = min(cell_x(time_ms, (t0, t1), column), left + TILE_WIDTH - width)
                placed[key, time_ms] = (x, 2 * MARK_WIDTH if counted else width, counted)
        for key in lanes:
            top = row[key] * LANE_HEIGHT
            for bar in bars.get(key, []):
                if bar.start_ms == bar.end_ms:
                    if not t0 <= bar.start_ms < t1:
                        continue
                    x, width, _ = placed.get((key, bar.start_ms)) or (
                        min(cell_x(bar.start_ms, (t0, t1), column), left + TILE_WIDTH - 2 * MARK_WIDTH),
                        2 * MARK_WIDTH, False)
                    boxes.append(Box(x, top + (LANE_HEIGHT - BAR_HEIGHT) // 2, width, BAR_HEIGHT, DOWN))
                    continue
                start, end = max(bar.start_ms, t0), min(bar.end_ms, t1)
                if start >= end:
                    continue
                x0, x1 = cell_x(start, (t0, t1), column), cell_x(end, (t0, t1), column)
                boxes.append(Box(x0, top + (LANE_HEIGHT - BAR_HEIGHT) // 2, max(1, x1 - x0), BAR_HEIGHT, DOWN))
        for (key, time_ms), (x, _, counted) in placed.items():
            top = row[key] * LANE_HEIGHT
            group = groups[key, time_ms]
            if counted:
                for kind, same in kinds_of(group).items():
                    boxes.append(Box(x, top + 1, mark_width(same[0]), LANE_HEIGHT - 2, kind))
                    count = f"x{len(same)}"
                    text = f"t{same[0].tick} {count}" if kind == PRESS_WHILE_DOWN else count
                    labels.append(Label(x + mark_width(same[0]) + MARK_GAP, top + 2, text, kind))
                    x += mark_width(same[0]) + MARK_GAP + COUNT_LABEL_WIDTH
                continue
            for mark in group:
                boxes.append(Box(x, top + 1, mark_width(mark), LANE_HEIGHT - 2, mark.kind))
                x += mark_width(mark) + MARK_GAP
            down = next((m for m in group if m.kind == PRESS_WHILE_DOWN), None)
            if down:
                label_x = min(x, left + TILE_WIDTH - TICK_LABEL_WIDTH)
                labels.append(Label(label_x, top + 2, f"t{down.tick}", PRESS_WHILE_DOWN))
    return Strip(height, boxes, labels)


def mark_width(mark) -> int:
    return PRESS_WHILE_DOWN_WIDTH if mark.kind == PRESS_WHILE_DOWN else MARK_WIDTH


def group_width(group) -> int:
    return sum(mark_width(m) for m in group) + MARK_GAP * (len(group) - 1)


def kinds_of(group) -> dict:
    """A tick's marks of one key by kind, in order of first appearance."""
    kinds = {}
    for mark in group:
        kinds.setdefault(mark.kind, []).append(mark)
    return kinds


def counted_width(group) -> int:
    """Width of a group drawn as one mark and a count for each kind: used when the marks do not fit in a tile."""
    return sum(mark_width(same[0]) + MARK_GAP + COUNT_LABEL_WIDTH for same in kinds_of(group).values())


def drawtext(text, x, y, size, color, font, enable=None) -> str:
    parts = [f"text='{text}'", f"x={x}", f"y={y}", f"fontsize={size}", f"fontcolor={color}",
             "box=1", "boxcolor=black@0.6", "boxborderw=2"]
    if font:
        parts.insert(0, f"fontfile='{font}'")
    if enable is not None:
        parts.append(f"enable='eq(n,{enable})'")
    return "drawtext=" + ":".join(parts)


def image_graph(rows, strips, headers, font) -> str:
    """The filter graph of one image. `rows` holds, per row of tiles, (the tile's number in the input, label) for each
    tile; `strips` the matching Strip and `headers` the name band above the row or None. Rows are stacked, each
    preceded by its header and followed by its strip."""
    chains = []
    splits = "".join(f"[s{r}]" for r in range(len(rows)))
    chains.append(f"[0:v]split={len(rows)}{splits}" if len(rows) > 1 else "[0:v]null[s0]")
    stacked = ""
    inputs = 0
    for r, (row, strip, header) in enumerate(zip(rows, strips, headers)):
        if header:
            name = re.sub(r"[^A-Za-z0-9._() -]", "_", header)
            chains.append(f"color=c={COLORS[HEADER]}:s={COLUMNS * TILE_WIDTH}x{HEADER_HEIGHT}:r=1:d=1,"
                          + drawtext(name, 4, 3, TILE_LABEL_SIZE, "white", font) + f"[h{r}]")
            stacked += f"[h{r}]"
            inputs += 1
        select = "+".join(f"eq(n,{n})" for n, _ in row)
        text = ",".join(drawtext(label, 4, 4, TILE_LABEL_SIZE, "white", font, enable=k)
                        for k, (_, label) in enumerate(row))
        chains.append(f"[s{r}]select='{select}',setpts=N/FRAME_RATE/TB,{text},"
                      f"tile={COLUMNS}x1:padding=0:color=black[t{r}]")
        draw = [drawtext(l.text, l.x, l.y, LANE_LABEL_SIZE, COLORS[l.kind].replace("0x", "#"), font)
                for l in strip.labels]
        draw += [f"drawbox=x={b.x}:y={b.y}:w={b.w}:h={b.h}:color={COLORS[b.kind]}:t=fill" for b in strip.boxes]
        chains.append(f"color=c={COLORS[BACKGROUND]}:s={COLUMNS * TILE_WIDTH}x{strip.height}:r=1:d=1,"
                      + ",".join(draw) + f"[b{r}]")
        stacked += f"[t{r}][b{r}]"
        inputs += 2
    chains.append(f"{stacked}vstack=inputs={inputs}[out]")
    return ";\n".join(chains) + "\n"


def run(command, **kwargs) -> subprocess.CompletedProcess:
    result = subprocess.run(command, capture_output=True, **kwargs)
    if result.returncode != 0:
        raise SystemExit(f"{' '.join(map(str, command[:3]))} failed ({result.returncode}): "
                         f"{result.stderr.decode(errors='replace').strip()}")
    return result


def probe(video):
    size = json.loads(run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
                           "stream=width,height", "-of", "json", video]).stdout)["streams"][0]
    packets = run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "packet=pts_time",
                   "-of", "csv=p=0", video]).stdout.decode().split()
    return size["width"], size["height"], sorted(float(p.strip(",")) for p in packets)


def shrink(width, height, to_width, to_height) -> list:
    """The filters that scale a picture on the card. They halve it until it is under twice the wanted size, so that every
    pixel of the picture counts."""
    steps = []
    while width >= 2 * to_width and height >= 2 * to_height:
        width, height = width // 2, height // 2
        steps.append(CARD.scale.format(width, height))
    if (width, height) != (to_width, to_height):
        steps.append(CARD.scale.format(to_width, to_height))
    return steps


def raw_frames(stream, size):
    while len(frame := stream.read(size)) == size:
        yield frame


def find_font():
    path = shutil.which("fc-match") and subprocess.run(["fc-match", "-f", "%{file}", "monospace"],
                                                       capture_output=True, text=True).stdout.strip()
    return path if path and Path(path).is_file() else None


def safe(name: str) -> str:
    return re.sub(r"[^A-Za-z0-9._-]", "-", name)


class Geometry(NamedTuple):
    gui_scale: int
    caps: dict
    caption: tuple


def parse_rect(text) -> tuple:
    try:
        rect = tuple(int(part) for part in text.split(","))
    except ValueError:
        rect = ()
    if len(rect) != 4 or rect[2] < 1 or rect[3] < 1:
        raise SystemExit(f"{text!r} is not a rectangle: write X,Y,WIDTH,HEIGHT in video pixels")
    return rect


def effective_gui_scale(width, height, requested=RECORDING_GUI_SCALE) -> int:
    """The GUI scale Minecraft uses in a window of this size: `Window.calculateScale`, which lowers the requested
    scale until the GUI is at least `MIN_GUI_WIDTH` by `MIN_GUI_HEIGHT`. A recording writes no `forceUnicodeFont`, so
    the even-scale rule of that option does not apply."""
    scale = 1
    while (scale != requested and scale < width and scale < height
           and width // (scale + 1) >= MIN_GUI_WIDTH and height // (scale + 1) >= MIN_GUI_HEIGHT):
        scale += 1
    return scale


def overlay_cells() -> dict:
    """The overlay's caps as name to (x, y, width, height) in GUI pixels, for the test that compares them with
    `FilmKeyboard`, the overlay's (width, height) under the key "panel", the space right of it and below it under
    "margin", and the caps of a 1920x1080 showcase video under "video"."""
    cells = {name: (x, y, w, KEY_HEIGHT) for name, (x, y, w) in CAP_CELLS.items()}
    cells["panel"] = (KEYBOARD_WIDTH, KEYBOARD_HEIGHT)
    cells["margin"] = SCREEN_MARGIN
    cells["video"] = {name: list(rect) for name, rect in overlay_geometry(1920, 1080, SHOWCASE_PROFILE).caps.items()}
    return cells


def overlay_geometry(width, height, profile, gui_scale=None, caps=None, caption=None) -> Geometry:
    """Where the input overlay's caps and the caption panel are in the video, in pixels. Every recording runs with the
    recorder's options, whatever its profile, so its GUI scale is `RECORDING_GUI_SCALE` as `effective_gui_scale`
    lowers it for the window. Both are laid out from the GUI size (`InputOverlay.videoRects`,
    `ClientGameTestRecordingHud`), and the metadata holds neither, so this follows the same rules. The profile only
    sets the caption box, the panel at its widest and tallest for that profile. `gui_scale`, `caps` (name to
    rectangle) and `caption` replace what the layout gives, for a test that moves the overlay or runs a font whose
    labels widen the caps."""
    showcase = profile == SHOWCASE_PROFILE
    scale = gui_scale or effective_gui_scale(width, height)
    gui_width, gui_height = -(-width // scale), -(-height // scale)
    left = (gui_width - SCREEN_MARGIN) * scale - KEYBOARD_WIDTH
    top = (gui_height - SCREEN_MARGIN) * scale - KEYBOARD_HEIGHT
    found = {name: (left + x, top + y, w, KEY_HEIGHT) for name, (x, y, w) in CAP_CELLS.items()}
    found.update(caps or {})
    # The panel at its widest leaves room for the stopwatch and a panel as wide at the left (`FilmClock.mostPanelWidth`).
    panel_width = (gui_width - FILM_CLOCK_WIDTH) // 2 - 2 * SCREEN_MARGIN
    panel_height = (CAPTION_LINES_SHOWCASE if showcase else CAPTION_LINES_TEST) * CAPTION_LINE \
        + 2 * CAPTION_PADDING - CAPTION_LINE_GAP
    return Geometry(scale, found, caption or ((gui_width - panel_width - SCREEN_MARGIN) * scale, SCREEN_MARGIN * scale,
                                              panel_width * scale, panel_height * scale))


def clamp_rect(rect, width, height) -> tuple:
    x, y = min(max(rect[0], 0), width - 1), min(max(rect[1], 0), height - 1)
    return x, y, max(1, min(rect[2], width - x)), max(1, min(rect[3], height - y))


class GLayout(NamedTuple):
    width: int
    height: int
    patches: list
    caption: tuple


def g_layout(geometry, width, height) -> GLayout:
    """The analysis picture: `G_WIDTH` wide, with one strip of each cap measured in the full-size frame. `patches`
    holds (name, rectangle in video pixels) in `CAP_CELLS` order: each strip sits
    `PATCH_INSET` inside the top of its key. `caption` is the caption box in picture pixels."""
    patches = []
    for name in CAP_CELLS:
        x, y, w, _ = geometry.caps[name]
        patches.append((name, clamp_rect((x + PATCH_INSET, y + PATCH_INSET, w - 2 * PATCH_INSET, PATCH_HEIGHT),
                                         width, height)))
    small_height = round(G_WIDTH * height / width)
    ratio = G_WIDTH / width
    x, y, w, h = clamp_rect(geometry.caption, width, height)
    x0, y0 = int(x * ratio), int(y * ratio)
    caption = (x0, y0, min(G_WIDTH, max(x0 + 1, int((x + w) * ratio))), min(small_height, max(y0 + 1, int((y + h) * ratio))))
    return GLayout(G_WIDTH, small_height, patches, caption)


def statistic(key, file) -> str:
    """The filter that writes one of `signalstats`' numbers for every frame to `file`."""
    return f"metadata=print:key=lavfi.signalstats.{key}:file={file}"


def statistics_in(text) -> list:
    return [float(line.split("=")[1]) for line in text.splitlines() if line.startswith("lavfi.signalstats.")]


def analysis_height(width, height) -> int:
    return round(ANALYSIS_WIDTH * height / width)


def measuring(layout, width, height) -> tuple:
    """(filter graph, output options) that measure every frame of ffmpeg's first input. ffmpeg writes the
    ANALYSIS_WIDTH-wide colour pictures to its standard output and the rest to files in its directory."""
    x0, y0, x1, y1 = layout.caption
    caps = range(len(layout.patches))
    chains = [
        "[0:v]split=2[full][whole]",
        "[whole]" + ",".join([*shrink(width, height, layout.width, layout.height), CARD.fetch]) + "[small]",
        "[small]split=2[small0][small1]",
        f"[small0]scale={ANALYSIS_WIDTH}:{analysis_height(width, height)}:flags=area,format=gbrp[colour]",
        # Grey is taken from the RGB picture, as the frame-format comparison did. `signalstats` reads no grey pictures.
        "[small1]format=rgb24,format=gray,scale=in_range=pc:out_range=pc,format=yuv420p,split=2[picture][panel]",
        f"[picture]signalstats,{statistic('YAVG', LUMA_NUMBERS)},{statistic('YDIF', CHANGE_NUMBERS)},nullsink",
        f"[panel]crop={x1 - x0}:{y1 - y0}:{x0}:{y0}:exact=1,signalstats,{statistic('YDIF', CAPTION_NUMBERS)},nullsink",
        f"[full]{CARD.fetch},split={len(caps)}" + "".join(f"[cap{i}]" for i in caps),
        *(f"[cap{i}]crop={w}:{h}:{x}:{y}:exact=1,format=rgb24,format=gray,scale=1:1:flags=area[strip{i}]"
          for i, (_, (x, y, w, h)) in enumerate(layout.patches)),
        "".join(f"[strip{i}]" for i in caps) + f"hstack=inputs={len(caps)}[strips]",
    ]
    raw = ("-fps_mode", "passthrough", "-f", "rawvideo")
    return ";".join(chains), ["-map", "[colour]", *raw, "-", "-map", "[strips]", *raw, CAP_NUMBERS]


class FrameNumbers(NamedTuple):
    luma: float
    diff: float
    exc: dict
    cdiff: float


def frame_numbers(directory, layout) -> list:
    """What `measuring` wrote to `directory`, per frame: the mean brightness, the mean brightness change from the previous
    frame, for each flagged cap how many levels its strip is above the median of the unpressed caps' strips, and the
    mean change inside the caption box."""
    names = [name for name, _ in layout.patches]
    reference = [i for i, name in enumerate(names) if name not in LIT_CAPS]
    flagged = [(cap, names.index(cap)) for cap in FLAGGED_CAPS]
    lit = (directory / CAP_NUMBERS).read_bytes()
    excess = []
    for start in range(0, len(lit), len(names)):
        strips = lit[start:start + len(names)]
        base = statistics.median(strips[i] for i in reference)
        excess.append({cap: strips[i] - base for cap, i in flagged})
    luma, change, caption = (statistics_in((directory / name).read_text())
                             for name in (LUMA_NUMBERS, CHANGE_NUMBERS, CAPTION_NUMBERS))
    return [FrameNumbers(*row) for row in zip(luma, change, excess, caption, strict=True)]


def frame_index(frame_ms, interval_ms, t_ms, strict=False) -> int:
    """The last frame at (or, with `strict`, before) `t_ms`. Past either end of the film the frames go on at
    `interval_ms`, so a time outside the film has an index below 0 or from `len(frame_ms)` up."""
    if frame_ms[0] <= t_ms <= frame_ms[-1]:
        return (bisect.bisect_left if strict else bisect.bisect_right)(frame_ms, t_ms) - 1
    anchor, base = (frame_ms[0], 0) if t_ms < frame_ms[0] else (frame_ms[-1], len(frame_ms) - 1)
    steps = (t_ms - anchor) / interval_ms
    return base + (math.ceil(steps) - 1 if strict else math.floor(steps))


def keyboard_away(events) -> list:
    """(start, end) of each time in which the keyboard stands beside its corner, where `CAP_CELLS` shows the menu instead."""
    away, start = [], None
    for e in events:
        if e["event"] == "keyboard" and (e["text"] == "corner") == (start is not None):
            if start is not None:
                away.append((start, e["time_millis"]))
            start = e["time_millis"] if start is None else None
    return away if start is None else [*away, (start, math.inf)]


def logged_frames(bars, frame_ms, away=()) -> dict:
    """For each flagged cap, the frames its logged presses can explain. The screen is `SCREEN_LAG_FRAMES` behind the
    log, and a bar explains the frames from `LOG_LEAD_FRAMES` before its cap lights to `LOG_TRAIL_FRAMES` after the
    release is drawn. The overlay draws one queued press or release a frame, and a queued press waits until the cap
    before it has faded to dark (`InputOverlayState.frame`, `OVERLAY_TRANSITION_MS`), so presses logged in one tick
    light the cap one after another and each explains its own frames. A bar outside the film explains only the
    frames its window reaches. While the keyboard is `away` every frame counts as explained."""
    unseen = {index for index, at in enumerate(frame_ms) if any(start <= at <= end for start, end in away)}
    frames = {cap: set(unseen) for cap in FLAGGED_CAPS}
    if len(frame_ms) < 2:
        return frames
    interval_ms = statistics.median(b - a for a, b in zip(frame_ms, frame_ms[1:]))
    if interval_ms <= 0:
        return frames
    fade = math.ceil(round(OVERLAY_TRANSITION_MS / interval_ms, INTERVAL_RATIO_DIGITS))
    for cap in FLAGGED_CAPS:
        free = -math.inf
        for bar in sorted(bars.get(CAP_KEYS[cap], []), key=lambda b: (b.start_ms, b.end_ms)):
            first = frame_index(frame_ms, interval_ms, bar.start_ms)
            down_until = max(first, frame_index(frame_ms, interval_ms, bar.end_ms, strict=True))
            lit = max(first + SCREEN_LAG_FRAMES, free)
            off = max(lit, down_until + SCREEN_LAG_FRAMES)
            free = off + fade + 1
            low, high = max(lit - LOG_LEAD_FRAMES, 0), min(off + LOG_TRAIL_FRAMES, len(frame_ms) - 1)
            frames[cap].update(range(low, high + 1))
    return frames


class Flag(NamedTuple):
    kind: str
    frame: int
    text: str
    key: str = ""


def flag_runs(values) -> list:
    """(first, last) of each run of true values. A run ends at the first false value: two runs one false value apart
    stay two runs, as `runs` in the comparison's `lib.py` leaves them."""
    runs = []
    for index, value in enumerate(values):
        if not value:
            continue
        if runs and runs[-1][1] == index - 1:
            runs[-1][1] = index
        else:
            runs.append([index, index])
    return [(a, b) for a, b in runs]


def frames_of(a, b) -> str:
    return f"frame {a}" if a == b else f"frames {a}-{b}"


def raise_flags(rows, logged) -> list:
    """The faults format G flags, from the numbers of every frame and the frames the log explains per cap: a cap lit
    with no logged press, a nearly black picture, `STILL_MIN_RUN` or more identical frames (the `STILL_FLAG_MAX`
    longest runs), and a caption box that changes and changes back."""
    flags = []
    for cap in FLAGGED_CAPS:
        explained = logged.get(cap, ())
        lit = [row.exc[cap] > LIT_EXCESS and i not in explained for i, row in enumerate(rows)]
        flags += [Flag("cap", a, f"{cap} cap lit at {frames_of(a, b)} but the log has no {cap} press there", cap)
                  for a, b in flag_runs(lit)]
    usual = statistics.median(row.luma for row in rows) if rows else 0.0
    flags += [Flag("dark", a, f"picture almost black at {frames_of(a, b)}")
              for a, b in flag_runs([row.luma < DARK_FRACTION * usual for row in rows])]
    stills = [run for run in flag_runs(repeat_flags(rows)) if run[1] - run[0] + 1 >= STILL_MIN_RUN]
    flags += [Flag("still", a - 1, f"picture identical to the frame before for frames {a}-{b} ({b - a + 1} frames)")
              for a, b in sorted(stills, key=lambda run: run[0] - run[1])[:STILL_FLAG_MAX]]
    spikes = [row.cdiff > CAPTION_SPIKE for row in rows]
    dark = [flag.frame for flag in flags if flag.kind == "dark"]
    for i in range(1, len(rows) - 1):
        if spikes[i] and spikes[i + 1] and not spikes[i - 1] and not (i + 2 < len(rows) and spikes[i + 2]) \
                and not any(f - DARK_WINDOW_LEAD <= i <= f + DARK_WINDOW_TRAIL for f in dark):
            flags.append(Flag("caption", i, f"caption box changes at frame {i} and changes again at frame {i + 1}"))
    return flags


def repeat_flags(rows) -> list:
    return [i > 0 and row.diff < REPEAT_DIFF for i, row in enumerate(rows)]


class Crop(NamedTuple):
    name: str
    frame: int
    filter: str


def flag_crops(flags, geometry, width, height, count) -> list:
    """The full-detail pictures of flagged frames: a cap flag has that cap at its first frame and the next, zoomed
    `CAP_ZOOM` times, a caption flag the caption box at the frame before, at and after it, and a dark or still flag the
    whole frame at the width of the numbers. A frame outside the film is left out."""
    crops = {}
    for flag in flags:
        if flag.kind == "cap":
            x, y, w, h = geometry.caps[flag.key]
            x, y, w, h = clamp_rect((x - CROP_MARGIN, y - CROP_MARGIN, w + 2 * CROP_MARGIN, h + 2 * CROP_MARGIN),
                                    width, height)
            frames, what = (flag.frame, flag.frame + 1), f"cap-{flag.key}"
            filter = f"crop={w}:{h}:{x}:{y},scale=iw*{CAP_ZOOM}:ih*{CAP_ZOOM}:flags=neighbor"
        elif flag.kind == "caption":
            x, y, w, h = clamp_rect(geometry.caption, width, height)
            frames, what, filter = (flag.frame - 1, flag.frame, flag.frame + 1), "caption", f"crop={w}:{h}:{x}:{y}"
        else:
            frames, what, filter = (flag.frame,), "frame", f"scale={G_WIDTH}:-2"
        for frame in frames:
            if 0 <= frame < count:
                name = f"{CROPS_DIR}f{frame:05d}-{what}.png"
                crops.setdefault(name, Crop(name, frame, filter))
    return list(crops.values())


def holds_from(events) -> list:
    """(start_ms, end_ms) of every hold the film declared: each `hold_start` with the next `hold_end`."""
    holds = []
    start = None
    for e in events:
        if e["event"] == "hold_start":
            start = e["time_millis"]
        elif e["event"] == "hold_end" and start is not None:
            holds.append((start, e["time_millis"]))
            start = None
    return holds


def drawn_pixel(cursor) -> tuple:
    """The whole pixel RecordingCursor draws the arrow at: Java's Math.round, which rounds a half up."""
    return math.floor(cursor["x"] + 0.5), math.floor(cursor["y"] + 0.5)


def unseen_changes(events):
    """Times of typed characters and small cursor moves that the picture comparison can miss."""
    previous = None
    for event in events:
        if event["event"] == "typed":
            yield event["time_millis"]
        elif event["event"] == "cursor":
            if (previous is not None and drawn_pixel(previous) != drawn_pixel(event)
                    and math.dist((previous["x"], previous["y"]), (event["x"], event["y"])) <= UNSEEN_CURSOR_STEP):
                yield event["time_millis"]
            previous = event


def frozen_failures(rows, segments, segment_of, frame_ms, holds, changes=(), limit=MAX_FROZEN_FRAMES,
                    slack=HOLD_SLACK_FRAMES) -> list:
    """R3: for each run of identical frames, the frames that are inside a stage and outside every hold form runs
    of their own, and one longer than `limit` fails. A run of repeats a-b is identical from frame a - 1. A frame at
    one of the logged `changes` is not a repeat."""
    interval = (frame_ms[-1] - frame_ms[0]) / (len(frame_ms) - 1) if len(frame_ms) > 1 else 0.0
    covered = [(start - slack * interval, end + slack * interval) for start, end in holds]
    changed = {bisect.bisect_left(frame_ms, time - interval / 2) for time in changes}
    failures = []
    for first, last in flag_runs(repeat_flags(rows)):
        run = range(first - 1, last + 1)
        position = None
        open_run = []
        for i in list(run) + [None]:
            excused = i is None or not segments[segment_of[i]].staged \
                or any(start <= frame_ms[i] <= end for start, end in covered)
            if excused or i in changed or (position is not None and segment_of[i] != position):
                if len(open_run) > limit:
                    failures.append(f"R3 FAIL stage {segments[position].name}: {frames_of(open_run[0], open_run[-1])} "
                                    f"identical ({len(open_run)} frames, limit {limit}), not covered by a declared hold")
                open_run, position = [], None
            if not excused:
                position = segment_of[i]
                open_run.append(i)
    return failures


def unfinished_failures(stages, frame_ms, interval_ms, tail_ms=STAGE_TAIL_MS) -> list:
    """R2: every stage, the last included, must have its end marker and `tail_ms` after it inside the film."""
    film_end = (frame_ms[-1] + interval_ms) if frame_ms else 0.0
    return [f"R2 FAIL stage {stage.id}: the film ends at {film_end / 1000.0:.2f} s, "
            f"{abs(film_end - stage.end_ms) / 1000.0:.2f} s {'after' if film_end >= stage.end_ms else 'before'} "
            f"its end marker, it needs {tail_ms / 1000.0:.2f} s after it"
            for stage in stages if stage.end_ms + tail_ms > film_end]


def frames_tsv(rows) -> str:
    lines = ["f\tluma\tchg\tLMB\tRMB\tcap"]
    for i, row in enumerate(rows):
        lines.append("\t".join(str(v) for v in (i, round(row.luma), round(row.diff * CHANGE_SCALE),
                                                *(max(0, round(row.exc[cap])) for cap in FLAGGED_CAPS),
                                                round(row.cdiff * CHANGE_SCALE))))
    return "\n".join(lines) + "\n"


def event_log_lines(segments, segment_of, bars, frame_ms) -> list:
    """The log as frames: each stage's first and last frame, and the frame each key goes down and comes up at."""
    lines = []
    for position, segment in enumerate(segments):
        frames = [i for i, s in enumerate(segment_of) if s == position]
        if segment.staged and frames:
            lines.append((segment.start_ms, f"- stage {segment.name}: {frames_of(frames[0], frames[-1])}"))
    for key, key_bars in bars.items():
        for bar in key_bars:
            lines.append((bar.start_ms, f"- {key_label(key)} down at frame {frame_at(frame_ms, bar.start_ms)}, "
                                        f"up at frame {frame_at(frame_ms, bar.end_ms)}"))
    return [text for _, text in sorted(lines, key=lambda line: line[0])]


def flags_md(video, count, log_lines, repeats, flags, crops_of, rule_failures=()) -> str:
    lines = [f"# Frame numbers and flags of {Path(video).name}", "",
             f"`{FRAMES_FILE}` has one row for each of the {count} frames, counting from 0: `luma` is the mean "
             f"brightness of a {G_WIDTH}-wide grey picture (0-255), `chg` is the mean change in that brightness from "
             f"the previous frame times {CHANGE_SCALE}, `LMB` and `RMB` are how many levels brighter that cap's strip "
             f"is than the unpressed caps (about 100 when lit, 0 when not), and `cap` is the mean change inside the "
             f"caption box times {CHANGE_SCALE}.", "", "## Game event log", ""]
    lines += log_lines or ["None."]
    lines += ["", "## Runs of identical frames", ""]
    lines += [", ".join(f"{a}-{b}" for a, b in repeats) + "."] if repeats else ["None."]
    lines += ["", "## Flags", ""]
    for flag, names in zip(flags, crops_of):
        lines.append(f"- {flag.kind}, frame {flag.frame}: {flag.text}. Crops: {', '.join(names) or 'none'}.")
    if not flags:
        lines.append("None.")
    lines += ["", "## Rule checks", ""]
    lines += [f"- {failure}" for failure in rule_failures] or ["R2 and R3 pass."]
    return "\n".join(lines) + "\n"


def stretch_cells(kept, frame_ms, segment, video_end_ms):
    """(starts, ends) in ms of the cell each drawn frame of a stretch covers: from its own frame to the next drawn
    frame, the last one to the end of the stretch or of the video, whichever is first."""
    starts = [segment.start_ms if math.isfinite(segment.start_ms) else frame_ms[kept[0]]] \
        + [frame_ms[k] for k in kept[1:]]
    ends = [frame_ms[k] for k in kept[1:]] + [min(segment.end_ms, video_end_ms)]
    return starts, ends


def owned_files(out_dir) -> set:
    """Creates `out_dir` and returns the names an earlier run listed in its manifest. A directory that holds files
    and no manifest is not ours: refuse it and touch nothing. A name ending in a slash is a directory the run made."""
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    manifest = out_dir / MANIFEST
    if manifest.exists():
        names = json.loads(manifest.read_text(encoding="utf-8"))["files"]
        return {name for name in names if not Path(name).is_absolute() and ".." not in Path(name).parts} | {MANIFEST}
    if any(out_dir.iterdir()):
        raise SystemExit(f"{out_dir} holds files and no {MANIFEST}, so this script did not write them: "
                         f"use an empty or new --out directory")
    return set()


def symlinked(out_dir, names) -> list:
    """The names that are, or sit under, a symlink inside `out_dir`: every directory on the way to a file, and a
    directory name (a trailing slash) itself. A file name that is a symlink is not listed: removing it unlinks the
    link and writing it is refused as a taken name."""
    found = []
    for name in names:
        parts = Path(name).parts
        directories = parts if name.endswith("/") else parts[:-1]
        if any(out_dir.joinpath(*parts[:end]).is_symlink() for end in range(1, len(directories) + 1)):
            found.append(name)
    return sorted(found)


def claim_out_dir(out_dir, owned, planned):
    """Writes a manifest of `planned` after removing the `owned` files and directories. A planned name taken by a
    file, directory or symlink that is not owned is refused first, with nothing removed or written, and so is any
    owned or planned name under a symlinked directory, even one the manifest lists."""
    out_dir = Path(out_dir)
    linked = symlinked(out_dir, {*owned, *planned})
    if linked:
        raise SystemExit(f"{out_dir}: {', '.join(linked)} is or is inside a symlink, so nothing is removed or written "
                         f"outside the directory: use an empty or new --out directory")
    held = sorted(name for name in planned
                  if name not in owned and ((out_dir / name).exists() or (out_dir / name).is_symlink()))
    if held:
        raise SystemExit(f"{out_dir} already holds {', '.join(held)}, which this script did not write: "
                         f"use an empty or new --out directory")
    for name in sorted(owned, key=lambda n: -len(Path(n).parts)):
        if name.endswith("/"):
            with contextlib.suppress(OSError):
                (out_dir / name).rmdir()
        else:
            (out_dir / name).unlink(missing_ok=True)
    for name in planned:
        if name.endswith("/"):
            (out_dir / name).mkdir(parents=True, exist_ok=True)
    (out_dir / MANIFEST).write_text(json.dumps({"files": planned}), encoding="utf-8")


class Stretch(NamedTuple):
    name: str
    staged: bool
    lanes: list
    tiles: list


class Row(NamedTuple):
    name: str
    staged: bool
    lanes: list
    tiles: list
    continued: bool


def pack(stretches) -> list:
    """Sheets of up to ROWS rows. A row holds up to COLUMNS tiles of one stretch, so an input strip never spans two
    stretches, and the rows of the stretches follow each other down the sheets."""
    rows = [Row(s.name, s.staged, s.lanes, tiles, index > 0)
            for s in stretches for index, tiles in enumerate(pages(s.tiles, COLUMNS))]
    return pages(rows, ROWS)


def headers_of(sheet) -> list:
    """The name band above each row of a sheet: above a stretch's first row and the sheet's first row, else None."""
    return [row.name + (" (continued)" if row.continued else "") if not row.continued or index == 0 else None
            for index, row in enumerate(sheet)]


def sheet_name(number, sheet) -> str:
    first, last = sheet[0].name, sheet[-1].name
    return f"{number:02d}-{safe(first)}" + (f"-to-{safe(last)}" if last != first else "")


def tick_at(ticks, t_ms):
    """(tick, client_tick) of the last tick line at or before t_ms; (0, 0) before the first. `ticks` holds
    (time_millis, tick, client_tick) in time order."""
    index = bisect.bisect_right(ticks, (t_ms, math.inf, math.inf)) - 1
    return ticks[index][1:] if index >= 0 else (0, 0)


class Take(NamedTuple):
    """A recording and what its log says, before any picture is read."""
    video: str
    out_dir: Path
    owned: set
    events: list
    width: int
    height: int
    pts: list
    frame_ms: list
    interval_ms: float
    segments: list
    segment_of: list
    sheet_stages: set | None
    geometry: Geometry
    layout: GLayout
    pixel_delta: int
    min_changed: int


def read_take(video, events_path, meta_path, out_dir, pixel_delta=PIXEL_DELTA, min_changed=CHANGED_PIXELS, gui_scale=None,
              caps=None, caption=None, *, sheet_stages=None) -> Take:
    video = str(Path(video).resolve())
    events = read_events(events_path)
    meta = json.loads(Path(meta_path).read_text(encoding="utf-8"))
    try:
        start_ms = float(meta["boundaries"]["selectedStartEpochSeconds"]) * 1000.0
    except (KeyError, TypeError):
        raise SystemExit(f"{meta_path} has no boundaries.selectedStartEpochSeconds")
    out_dir = Path(out_dir)
    owned = owned_files(out_dir)
    width, height, pts = probe(video)
    frame_ms = [start_ms + p * 1000.0 for p in pts]
    interval_ms = statistics.median(b - a for a, b in zip(frame_ms, frame_ms[1:])) if len(frame_ms) > 1 else 0.0
    segments = segments_from(film_stages_from(events))
    segment_of = segment_of_frames(frame_ms, segments)
    if sheet_stages:
        missing = sheet_stages - {segments[i].name for i in set(segment_of) if segments[i].staged}
        if missing:
            raise SystemExit(f"No recorded frames for stage: {', '.join(sorted(missing))}")
    geometry = overlay_geometry(width, height, meta.get("profile", SHOWCASE_PROFILE), gui_scale, caps, caption)
    return Take(video, out_dir, owned, events, width, height, pts, frame_ms, interval_ms, segments, segment_of,
                sheet_stages, geometry, g_layout(geometry, width, height), pixel_delta, min_changed)


def measure(take, command, directory, feed=None) -> tuple:
    """(decision, FrameNumbers) for every frame of the take. Runs `command`, whose outputs include those of `measuring`,
    in `directory`; `feed` writes to its standard input while its pictures are read."""
    size = ANALYSIS_WIDTH * analysis_height(take.width, take.height) * CHANNELS
    with subprocess.Popen(command, stdout=subprocess.PIPE, stdin=subprocess.PIPE if feed else subprocess.DEVNULL,
                          cwd=directory) as ffmpeg, ThreadPoolExecutor(1) as feeder:
        fed = feeder.submit(feed, ffmpeg.stdin) if feed else None
        decisions = classify(itertools.islice(raw_frames(ffmpeg.stdout, size), len(take.pts)), take.segment_of,
                             take.pixel_delta, take.min_changed)
        beyond = len(ffmpeg.stdout.read()) // size
    if ffmpeg.returncode != 0:
        raise SystemExit(f"ffmpeg could not read {take.video}: exit {ffmpeg.returncode}")
    if fed:
        fed.result()
    if len(decisions) + beyond != len(take.pts):
        raise SystemExit(f"{take.video}: ffmpeg decoded {len(decisions) + beyond} frames but ffprobe lists "
                         f"{len(take.pts)} packets")
    return decisions, frame_numbers(Path(directory), take.layout)


def build(video, events_path, meta_path, out_dir, *args, **options):
    take = read_take(video, events_path, meta_path, out_dir, *args, **options)
    with tempfile.TemporaryDirectory() as directory:
        graph, outputs = measuring(take.layout, take.width, take.height)
        decisions, numbers = measure(take, ["ffmpeg", "-v", "error", *CARD.decode, "-i", take.video,
                                            "-filter_complex", graph, *outputs], directory)
    return report(take, decisions, numbers)


def write_sheets(take, sheets, tile_height, write) -> None:
    """Reads the video once and hands each sheet, by its number, the pictures of its tiles."""
    wanted = [[frame for row in sheet for frame, _, _ in row.tiles] for sheet in sheets]
    size = TILE_WIDTH * tile_height * 3 // 2
    command = ["ffmpeg", "-v", "error", *CARD.decode, "-i", take.video, "-an", "-vf",
               ",".join([*shrink(take.width, take.height, TILE_WIDTH, tile_height), CARD.fetch,
                         "format=yuv420p"]),
               "-fps_mode", "passthrough", "-frames:v", str(wanted[-1][-1] + 1), "-f", "rawvideo", "-"]
    waiting = collections.deque()
    with ThreadPoolExecutor(SHEET_WRITERS) as writers, subprocess.Popen(command, stdout=subprocess.PIPE) as ffmpeg:
        number, tiles = 0, []
        for frame, picture in enumerate(raw_frames(ffmpeg.stdout, size)):
            if frame != wanted[number][len(tiles)]:
                continue
            tiles.append(picture)
            if len(tiles) < len(wanted[number]):
                continue
            if len(waiting) == 2 * SHEET_WRITERS:
                waiting.popleft().result()
            waiting.append(writers.submit(write, number, tiles))
            number, tiles = number + 1, []
        for sheet in waiting:
            sheet.result()
    if ffmpeg.returncode != 0:
        raise SystemExit(f"ffmpeg could not read {take.video} for the sheets: exit {ffmpeg.returncode}")


def list_entry(video) -> str:
    """The line that names a video in a list for ffmpeg's concat demuxer."""
    return "file '" + str(video).replace("'", "'\\''") + "'\n"


def save_crops(take, crops) -> None:
    """Writes every crop with one ffmpeg, which reads only the pictures around the flagged frames: a list names the video
    once for each frame, and `SLOT_SECONDS` apart in the list's time, the wanted picture is the first of its slot."""
    frames = sorted({crop.frame for crop in crops})
    gap = min(b - a for a, b in zip(take.pts, take.pts[1:])) if len(take.pts) > 1 else 1.0
    listed = ["ffconcat version 1.0"]
    for frame in frames:
        at = take.pts[frame]
        listed.append(f"{list_entry(take.video)}inpoint {at - gap / 4:.6f}\noutpoint {at + REORDER_FRAMES * gap:.6f}\n"
                      f"duration {SLOT_SECONDS}")
    by_filter = {}
    for crop in crops:
        by_filter.setdefault(crop.filter, {})[frames.index(crop.frame)] = crop.name
    chains = [f"[0:v]select='gte(t,0)*lt(mod(t,{SLOT_SECONDS}),{gap / 2:.6f})',{CARD.fetch},"
              f"split={len(by_filter)}" + "".join(f"[in{i}]" for i in range(len(by_filter)))]
    outputs = []
    for index, (filter, names) in enumerate(by_filter.items()):
        chosen = "+".join(f"eq(n,{position})" for position in names)
        chains.append(f"[in{index}]select='{chosen}',{filter}[out{index}]")
        outputs += ["-map", f"[out{index}]", "-fps_mode", "passthrough", f"{index}-%d.png"]
    with tempfile.TemporaryDirectory() as directory:
        directory = Path(directory)
        (directory / "frames.ffconcat").write_text("\n".join(listed) + "\n", encoding="utf-8")
        run(["ffmpeg", "-v", "error", "-copyts", *CARD.decode, "-f", "concat", "-safe", "0", "-i",
             "frames.ffconcat", "-filter_complex", ";".join(chains), *outputs], cwd=directory)
        for index, names in enumerate(by_filter.values()):
            for number, (_, crop) in enumerate(sorted(names.items()), start=1):
                shutil.move(directory / f"{index}-{number}.png", take.out_dir / crop)


def report(take, decisions, numbers):
    """Writes the sheets, the numbers, the flags and the index, and returns (images, index, rule failures)."""
    video, out_dir, owned, events, width, height, pts, frame_ms, interval_ms, segments, segment_of, \
        sheet_stages, geometry, _, pixel_delta, min_changed = take
    bars, marks = input_timeline(events)
    flags = raise_flags(numbers, logged_frames(bars, frame_ms, keyboard_away(events)))
    crops_of = [flag_crops([flag], geometry, width, height, len(pts)) for flag in flags]
    crops = list({crop.name: crop for group in crops_of for crop in group}.values())
    ticks = [(e["time_millis"], e["tick"], e["client_tick"]) for e in events if e["event"] == "tick"]
    tile_height = round(TILE_WIDTH * height / width / 2) * 2
    video_end_ms = frame_ms[-1] + interval_ms if frame_ms else 0.0
    stretches = []
    for position, segment in enumerate(segments):
        if sheet_stages is not None and (not segment.staged or segment.name not in sheet_stages):
            continue
        kept = [i for i, d in enumerate(decisions) if segment_of[i] == position and d.kept]
        if not kept:
            continue
        starts, ends = stretch_cells(kept, frame_ms, segment, video_end_ms)
        lanes = lanes_in(bars, marks, starts[0], ends[-1])
        stretches.append(Stretch(segment.name, segment.staged, lanes, list(zip(kept, starts, ends))))
    sheets = pack(stretches)
    font = find_font() if sheets else None
    names = [sheet_name(number, sheet) for number, sheet in enumerate(sheets, start=1)]
    claim_out_dir(out_dir, owned, [f"{name}.png" for name in names] + [f".{name}.graph" for name in names]
                  + ["index.md", "changed-pixels.csv", FRAMES_FILE, FLAGS_FILE] + ([CROPS_DIR] if crops else [])
                  + [crop.name for crop in crops])

    def write_sheet(number, tiles):
        name, sheet = names[number], sheets[number]
        position = itertools.count()
        rows, strips = [], []
        for row in sheet:
            cells = [(s, e) for _, s, e in row.tiles]
            rows.append([(next(position), "f%d tick %d (client %d)" % ((frame,) + tick_at(ticks, frame_ms[frame])))
                         for frame, _, _ in row.tiles])
            strips.append(strip_layout(cells, bars, marks, lanes_for_row(row.lanes, bars, marks, cells)))
        script = out_dir / f".{name}.graph"
        script.write_text(image_graph(rows, strips, headers_of(sheet), font), encoding="utf-8")
        try:
            run(["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "yuv420p", "-video_size",
                 f"{TILE_WIDTH}x{tile_height}", "-i", "-", "-filter_complex_script", str(script), "-map", "[out]",
                 "-fps_mode", "passthrough", "-frames:v", "1", str(out_dir / f"{name}.png")], input=b"".join(tiles))
        finally:
            script.unlink()

    if sheets:
        write_sheets(take, sheets, tile_height, write_sheet)
    images = [{"file": f"{name}.png", "rows": [
        {"segment": row.name, "frames": [f for f, _, _ in row.tiles],
         "start_ms": row.tiles[0][1], "end_ms": row.tiles[-1][2]} for row in sheet]}
        for name, sheet in zip(names, sheets)]
    (out_dir / "changed-pixels.csv").write_text(
        "frame,segment,kept,reference,changed_pixels\n" + "".join(
            f"{i},{segments[segment_of[i]].name},{int(d.kept)},{d.reference},{d.changed}\n"
            for i, d in enumerate(decisions)), encoding="utf-8")
    (out_dir / FRAMES_FILE).write_text(frames_tsv(numbers), encoding="utf-8")
    if crops:
        save_crops(take, crops)
    repeats = [span for span in flag_runs(repeat_flags(numbers)) if span[1] > span[0]]
    rule_failures = frozen_failures(numbers, segments, segment_of, frame_ms, holds_from(events),
                                    unseen_changes(events)) \
        + unfinished_failures(film_stages_from(events), frame_ms, interval_ms)
    (out_dir / FLAGS_FILE).write_text(
        flags_md(video, len(pts), event_log_lines(segments, segment_of, bars, frame_ms), repeats, flags,
                 [[crop.name for crop in group] for group in crops_of], rule_failures), encoding="utf-8")
    index = write_index(out_dir, video, segments, segment_of, decisions, images, marks, frame_ms, len(pts),
                        interval_ms, pixel_delta, min_changed, flags)
    return images, index, rule_failures


def image_of(images, t_ms):
    """The sheet with a row whose strip covers t_ms, or None."""
    return next((image["file"] for image in images
                 if any(row["start_ms"] <= t_ms < row["end_ms"] for row in image["rows"])), None)


def frame_at(frame_ms, t_ms) -> int:
    return max(0, bisect.bisect_right(frame_ms, t_ms) - 1)


def down_entries(marks, frame_ms, images) -> list:
    """One index line for every press while down, numbered `(n of m)` when a tick has several of a key."""
    down = [m for m in marks if m.kind == PRESS_WHILE_DOWN]
    totals = collections.Counter((m.key, m.time_ms) for m in down)
    seen = collections.Counter()
    lines = []
    for m in down:
        seen[m.key, m.time_ms] += 1
        count = f" ({seen[m.key, m.time_ms]} of {totals[m.key, m.time_ms]})" if totals[m.key, m.time_ms] > 1 else ""
        frame = frame_at(frame_ms, m.time_ms)
        lines.append(f"- {m.key} at tick {m.tick} (client tick {m.client_tick}), frame {frame}: "
                     f"{image_of(images, m.time_ms) or 'not on a sheet'}{count}")
    return lines


def repeated_entries(marks, frame_ms, images) -> list:
    """One index line for every key and tick with two or more events of one kind, with the count of each kind."""
    ticks = {}
    for m in marks:
        ticks.setdefault((m.key, m.time_ms), []).append(m)
    names = {PRESS: ("press", "presses"), PRESS_WHILE_DOWN: ("press while down", "presses while down"),
             RELEASE: ("release", "releases")}
    lines = []
    for (key, time_ms), group in ticks.items():
        counts = collections.Counter(m.kind for m in group)
        if max(counts.values()) < 2:
            continue
        what = ", ".join(f"{n} {names[kind][n > 1]}" for kind, n in counts.items())
        lines.append(f"- {key} at tick {group[0].tick} (client tick {group[0].client_tick}), frame "
                     f"{frame_at(frame_ms, time_ms)}: {what}: {image_of(images, time_ms) or 'not on a sheet'}")
    return lines


def write_index(out_dir, video, segments, segment_of, decisions, images, marks, frame_ms, total, interval_ms,
                pixel_delta, min_changed, flags):
    kept_total = sum(d.kept for d in decisions)
    fps = 1000.0 / interval_ms if interval_ms else 0.0
    lines = [f"# Flipbook of {Path(video).name}", "",
             f"{total} frames at about {fps:.2f} a second, {total - kept_total} repeats. "
             f"{sum(len(row['frames']) for image in images for row in image['rows'])} frames shown on "
             f"{len(images)} sheets.", "",
             f"A frame is a repeat when fewer than {min_changed} of the pixels of its {ANALYSIS_WIDTH}-wide colour "
             f"picture have a channel more than {pixel_delta} levels away from the last drawn frame of its stretch. "
             f"A sheet holds up to {ROWS} rows of {COLUMNS} tiles, {TILE_WIDTH} px wide, labelled `f<frame> tick "
             f"<world tick> (client <client tick>)`. A band with the stretch's name starts every stretch and every "
             f"sheet, and a row never holds tiles of two stretches. Frames count from 0, `changed-pixels.csv` has "
             f"the count behind every decision.", "",
             "Under each row of tiles is that row's input strip: one lane per key active under those tiles, a blue "
             "bar while down, a green mark at a press, an orange mark at a release, a red mark and `t<tick>` at a "
             "press while the key was already down. Column c of the strip covers the time from tile c's frame to "
             "the next drawn frame. Every press and release is a mark of its own: several in one tick sit side by "
             "side, and their order says nothing about which came first within the tick.", "",
             "## Presses while down", ""]
    lines += down_entries(marks, frame_ms, images) or ["None."]
    lines += ["", "## Several events of one kind in one tick", ""]
    lines += repeated_entries(marks, frame_ms, images) or ["None."]
    lines += ["", "## Images", "", "| File | Stretch | Frames drawn | First | Last |", "| --- | --- | --- | --- | --- |"]
    for image in images:
        by_stretch = {}
        for row in image["rows"]:
            by_stretch.setdefault(row["segment"], []).extend(row["frames"])
        for segment, frames in by_stretch.items():
            lines.append(f"| {image['file']} | {segment} | {len(frames)} | {frames[0]} | {frames[-1]} |")
    lines += ["", "## Stretches and repeated frames", ""]
    ranges = repeat_ranges(decisions)
    for position, segment in enumerate(segments):
        frames = [i for i, s in enumerate(segment_of) if s == position]
        if not frames:
            continue
        kept = sum(decisions[i].kept for i in frames)
        lines.append(f"### {segment.name}")
        lines.append("")
        lines.append(f"{'Stage' if segment.staged else 'Unstaged'}, frames {frames[0]}-{frames[-1]}: "
                     f"{kept} distinct, {len(frames) - kept} repeats.")
        mine = [r for r in ranges if segment_of[r[0]] == position]
        if mine:
            lines.append("")
            lines.append("Repeats: " + ", ".join(f"{a}-{b} (of {c})" if a != b else f"{a} (of {c})"
                                                   for a, b, c in mine) + ".")
        lines.append("")
    lines += ["## Frame numbers and flags", "",
              f"`{FRAMES_FILE}` has a row of numbers for every frame and `{FLAGS_FILE}` the game event log as frames, "
              f"the runs of identical frames and the flags below, each with its crops in `{CROPS_DIR}`. "
              f"{len(flags)} flagged.", ""] + [f"- {flag.kind}, frame {flag.frame}: {flag.text}" for flag in flags] + [""]
    path = out_dir / "index.md"
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return path


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description="Change-only flipbook and input strip of a recording.")
    parser.add_argument("video")
    parser.add_argument("events")
    parser.add_argument("meta")
    parser.add_argument("--out", help="output directory, default VIDEO.flipbook")
    selection = parser.add_mutually_exclusive_group()
    selection.add_argument("--stage", action="append", metavar="ID",
                           help="draw sheets only for this stage (repeatable); check the whole video")
    selection.add_argument("--no-sheets", action="store_true",
                           help="check the whole video and save flagged crops without drawing sheets")
    parser.add_argument("--pixel-delta", type=int, default=PIXEL_DELTA,
                        help=f"levels a colour channel must differ by to count as changed (default {PIXEL_DELTA})")
    parser.add_argument("--changed-pixels", type=int, default=CHANGED_PIXELS,
                        help=f"changed pixels that make a frame a change (default {CHANGED_PIXELS})")
    parser.add_argument("--gui-scale", type=int,
                        help="GUI scale of the recording, when it is not the one its profile sets")
    parser.add_argument("--cap", action="append", default=[], metavar="NAME=X,Y,W,H",
                        help=f"where a cap of the input overlay is in the video, in pixels, when the overlay is not "
                             f"where the recorder puts it. NAME is one of {', '.join(CAP_CELLS)}")
    parser.add_argument("--caption-box", type=parse_rect, metavar="X,Y,W,H",
                        help="where the caption panel can appear, in pixels, when it is not where the recorder puts it")
    args = parser.parse_args(argv)
    caps = {}
    for option in args.cap:
        name, _, rect = option.partition("=")
        if name not in CAP_CELLS:
            raise SystemExit(f"--cap {option}: {name!r} is not one of {', '.join(CAP_CELLS)}")
        caps[name] = parse_rect(rect)
    sheet_stages = set(args.stage or ()) if args.stage or args.no_sheets else None
    suffix = ".checks" if args.no_sheets else ".selected" if args.stage else ".flipbook"
    out = args.out or str(Path(args.video).with_suffix("")) + suffix
    images, index, rule_failures = build(args.video, args.events, args.meta, out, args.pixel_delta,
                                         args.changed_pixels, args.gui_scale, caps, args.caption_box,
                                         sheet_stages=sheet_stages)
    print(f"flipbook: {len(images)} images, index {index}")
    for failure in rule_failures:
        print(failure)
    return RULE_FAILURE_STATUS if rule_failures else 0


if __name__ == "__main__":
    sys.exit(main())
