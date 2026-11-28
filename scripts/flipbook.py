#!/usr/bin/env python3
"""Turns a recording into a flipbook a reviewer can read in full: tiles of the frames that changed, and under
each row of tiles the player's input drawn from the event log.

usage: flipbook.py VIDEO.mp4 EVENTS.jsonl META.json [--out DIR]

DIR defaults to VIDEO.flipbook beside the video. It holds one PNG per stretch of at most TILES_PER_IMAGE changed
frames, `index.md` (the images, the stages, the repeated frames and every press while down) and
`changed-pixels.csv` (the measurement behind every keep or drop). Needs ffmpeg, ffprobe and Python 3.

Stages. The event log's `stage_start` and `stage_end` lines cut the film into stages. The frames before the first
stage, between two stages and after the last one are stretches of their own, named `unstaged-N`, so every frame of
the video is in exactly one stretch. A stretch's first frame is always drawn. A frame's time is the metadata's
`boundaries.selectedStartEpochSeconds` plus its presentation time in the video, the same clock as `time_millis`.

Repeats. ffmpeg reduces every frame to a grey ANALYSIS_WIDTH-wide picture. A frame is a repeat when fewer than
CHANGED_PIXELS of its pixels differ by more than PIXEL_DELTA levels from the last frame that was drawn in its
stretch (not from the frame just before it, so a slow change that adds up over many frames is still drawn when it
passes the threshold). Repeats are listed in `index.md` as frame ranges and not drawn. Both thresholds come from
the measurement in the README's "Flipbook" section: the encoder's noise on a repeated frame sits well under them
and the smallest change a viewer sees (a health number in the caption) well over.

Input strip. A band sits under each row of tiles. Its columns are the tiles' columns: column c covers the time from
tile c's frame to the next drawn frame (or the end of the stretch), so a mark's x tells which tile it belongs to and
how far into the gap after it. One lane per key pressed or held in the stretch: a blue bar while the key is down, a
green mark at each press, an orange mark at each release, and a red mark with the tick number at a press that found
the key already down. A press and release in one client tick has no bar to show, so it gets a short bar with the
two marks side by side. The strip is drawn from `tick` and `input_end` lines only, never from pixels.
"""
import argparse
import bisect
import json
import math
import re
import shutil
import statistics
import subprocess
import sys
from pathlib import Path
from typing import Iterable, NamedTuple

TILE_WIDTH = 384
COLUMNS = 5
ROWS = 4
TILES_PER_IMAGE = COLUMNS * ROWS

ANALYSIS_WIDTH = 256
PIXEL_DELTA = 12
CHANGED_PIXELS = 20

LANE_HEIGHT = 24
BAR_HEIGHT = 8
MARK_WIDTH = 4
PRESS_WHILE_DOWN_WIDTH = 6
LANE_LABEL_SIZE = 14
TILE_LABEL_SIZE = 16

DOWN = "down"
PRESS = "press"
RELEASE = "release"
PRESS_WHILE_DOWN = "press_while_down"
BACKGROUND = "background"
GRID = "grid"
COLORS = {BACKGROUND: "0x202020", GRID: "0x555555", DOWN: "0x4aa3ff", PRESS: "0x2ecc40",
          RELEASE: "0xffa500", PRESS_WHILE_DOWN: "0xff0000"}
INPUT_EVENTS = ("tick", "input_end")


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


def changed_pixels(a: bytes, b: bytes, delta: int) -> int:
    if a == b:
        return 0
    return sum(1 for x, y in zip(a, b) if abs(x - y) > delta)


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
    `press_while_down` names the presses that found the key already down: they leave the bar running and get a red
    mark. A press and release in one tick on a key that was up is a bar of zero length. What `down` says after the
    tick wins over the press and release lists, and a key still down at the last line ends there."""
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
        pressed, released, held = e.get("press", []), e.get("release", []), e.get("down", [])
        while_down = set(e.get("press_while_down", []))
        for key in dict.fromkeys([*pressed, *released, *held]):
            was_down = key in open_since
            is_press, is_release = key in pressed, key in released
            release_first = was_down and is_release and is_press and key not in while_down
            if release_first:
                marks.append(Mark(RELEASE, key, t, e["tick"], e["client_tick"]))
                close(key, t)
            if is_press:
                kind = PRESS_WHILE_DOWN if key in while_down else PRESS
                marks.append(Mark(kind, key, t, e["tick"], e["client_tick"]))
                if key not in open_since:
                    open_since[key] = t
            if is_release and not release_first:
                marks.append(Mark(RELEASE, key, t, e["tick"], e["client_tick"]))
                if key in open_since:
                    close(key, t)
            if key in held and key not in open_since:
                open_since[key] = t
            if key not in held and key in open_since:
                close(key, t)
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
    x from c * TILE_WIDTH. An empty `lanes` gives a one-lane band that says there was no input."""
    height = max(1, len(lanes)) * LANE_HEIGHT
    boxes, labels = [], []
    for column in range(1, COLUMNS):
        boxes.append(Box(column * TILE_WIDTH, 0, 1, height, GRID))
    if not lanes:
        labels.append(Label(4, 2, "no input in this stretch", GRID))
        return Strip(height, boxes, labels)
    for lane, key in enumerate(lanes):
        top = lane * LANE_HEIGHT
        if lane:
            boxes.append(Box(0, top, COLUMNS * TILE_WIDTH, 1, GRID))
        labels.append(Label(4, top + 2, key_label(key), GRID))
    row = {key: lane for lane, key in enumerate(lanes)}
    pulse_times = {(m.key, m.time_ms) for m in marks if m.kind == PRESS}
    for column, (t0, t1) in enumerate(cells):
        left = column * TILE_WIDTH
        for key in lanes:
            top = row[key] * LANE_HEIGHT
            for bar in bars.get(key, []):
                if bar.start_ms == bar.end_ms:
                    if not t0 <= bar.start_ms < t1:
                        continue
                    x = cell_x(bar.start_ms, (t0, t1), column)
                    boxes.append(Box(min(x, left + TILE_WIDTH - 2 * MARK_WIDTH), top + (LANE_HEIGHT - BAR_HEIGHT) // 2,
                                     2 * MARK_WIDTH, BAR_HEIGHT, DOWN))
                    continue
                start, end = max(bar.start_ms, t0), min(bar.end_ms, t1)
                if start >= end:
                    continue
                x0, x1 = cell_x(start, (t0, t1), column), cell_x(end, (t0, t1), column)
                boxes.append(Box(x0, top + (LANE_HEIGHT - BAR_HEIGHT) // 2, max(1, x1 - x0), BAR_HEIGHT, DOWN))
        for mark in marks:
            if mark.key not in row or not t0 <= mark.time_ms < t1:
                continue
            width = PRESS_WHILE_DOWN_WIDTH if mark.kind == PRESS_WHILE_DOWN else MARK_WIDTH
            x = cell_x(mark.time_ms, (t0, t1), column)
            if mark.kind == RELEASE and (mark.key, mark.time_ms) in pulse_times:
                x += MARK_WIDTH
            x = min(x, left + TILE_WIDTH - width)
            boxes.append(Box(x, row[mark.key] * LANE_HEIGHT + 1, width, LANE_HEIGHT - 2, mark.kind))
            if mark.kind == PRESS_WHILE_DOWN:
                labels.append(Label(min(x + width + 2, left + TILE_WIDTH - 40), row[mark.key] * LANE_HEIGHT + 2,
                                    f"t{mark.tick}", PRESS_WHILE_DOWN))
    return Strip(height, boxes, labels)


def drawtext(text, x, y, size, color, font, enable=None) -> str:
    parts = [f"text='{text}'", f"x={x}", f"y={y}", f"fontsize={size}", f"fontcolor={color}",
             "box=1", "boxcolor=black@0.6", "boxborderw=2"]
    if font:
        parts.insert(0, f"fontfile='{font}'")
    if enable is not None:
        parts.append(f"enable='eq(n,{enable})'")
    return "drawtext=" + ":".join(parts)


def image_graph(rows, strips, tile_height, font) -> str:
    """The filter graph of one image. `rows` holds, per row of tiles, (frame number counted from the first frame the
    input yields, label) for each tile; `strips` the matching Strip. Rows are stacked, each followed by its strip."""
    chains = []
    splits = "".join(f"[s{r}]" for r in range(len(rows)))
    chains.append(f"[0:v]split={len(rows)}{splits}" if len(rows) > 1 else "[0:v]null[s0]")
    stacked = ""
    for r, (row, strip) in enumerate(zip(rows, strips)):
        select = "+".join(f"eq(n,{n})" for n, _ in row)
        text = ",".join(drawtext(label, 4, 4, TILE_LABEL_SIZE, "white", font, enable=k)
                        for k, (_, label) in enumerate(row))
        chains.append(f"[s{r}]select='{select}',setpts=N/FRAME_RATE/TB,scale={TILE_WIDTH}:{tile_height},{text},"
                      f"tile={COLUMNS}x1:padding=0:color=black[t{r}]")
        draw = [drawtext(l.text, l.x, l.y, LANE_LABEL_SIZE, COLORS[l.kind].replace("0x", "#"), font)
                for l in strip.labels]
        draw += [f"drawbox=x={b.x}:y={b.y}:w={b.w}:h={b.h}:color={COLORS[b.kind]}:t=fill" for b in strip.boxes]
        chains.append(f"color=c={COLORS[BACKGROUND]}:s={COLUMNS * TILE_WIDTH}x{strip.height}:r=1:d=1,"
                      + ",".join(draw) + f"[b{r}]")
        stacked += f"[t{r}][b{r}]"
    chains.append(f"{stacked}vstack=inputs={2 * len(rows)}[out]")
    return ";\n".join(chains) + "\n"


def run(command, **kwargs) -> subprocess.CompletedProcess:
    result = subprocess.run(command, capture_output=True, text=True, **kwargs)
    if result.returncode != 0:
        raise SystemExit(f"{' '.join(map(str, command[:3]))} failed ({result.returncode}): {result.stderr.strip()}")
    return result


def probe(video):
    size = json.loads(run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
                           "stream=width,height", "-of", "json", video]).stdout)["streams"][0]
    packets = run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "packet=pts_time",
                   "-of", "csv=p=0", video]).stdout.split()
    return size["width"], size["height"], sorted(float(p.strip(",")) for p in packets)


def analysis_frames(video, width, height):
    command = ["ffmpeg", "-v", "error", "-i", video, "-vf", f"scale={width}:{height}:flags=area,format=gray",
               "-fps_mode", "passthrough", "-f", "rawvideo", "-pix_fmt", "gray", "-"]
    size = width * height
    with subprocess.Popen(command, stdout=subprocess.PIPE) as ffmpeg:
        while len(frame := ffmpeg.stdout.read(size)) == size:
            yield frame
    if ffmpeg.returncode != 0:
        raise SystemExit(f"ffmpeg failed reading {video} ({ffmpeg.returncode})")


def find_font():
    path = shutil.which("fc-match") and subprocess.run(["fc-match", "-f", "%{file}", "monospace"],
                                                       capture_output=True, text=True).stdout.strip()
    return path if path and Path(path).is_file() else None


def safe(name: str) -> str:
    return re.sub(r"[^A-Za-z0-9._-]", "-", name)


def tick_at(ticks, t_ms):
    """(tick, client_tick) of the last tick line at or before t_ms; (0, 0) before the first. `ticks` holds
    (time_millis, tick, client_tick) in time order."""
    index = bisect.bisect_right(ticks, (t_ms, math.inf, math.inf)) - 1
    return ticks[index][1:] if index >= 0 else (0, 0)


def build(video, events_path, meta_path, out_dir, pixel_delta=PIXEL_DELTA, min_changed=CHANGED_PIXELS):
    events = read_events(events_path)
    meta = json.loads(Path(meta_path).read_text(encoding="utf-8"))
    try:
        start_ms = float(meta["boundaries"]["selectedStartEpochSeconds"]) * 1000.0
    except (KeyError, TypeError):
        raise SystemExit(f"{meta_path} has no boundaries.selectedStartEpochSeconds")
    width, height, pts = probe(video)
    frame_ms = [start_ms + p * 1000.0 for p in pts]
    interval_ms = statistics.median(b - a for a, b in zip(frame_ms, frame_ms[1:])) if len(frame_ms) > 1 else 0.0
    segments = segments_from(stages_from(events))
    segment_of = segment_of_frames(frame_ms, segments)
    analysis_height = round(ANALYSIS_WIDTH * height / width)
    decisions = classify(analysis_frames(video, ANALYSIS_WIDTH, analysis_height), segment_of, pixel_delta, min_changed)
    if len(decisions) != len(pts):
        raise SystemExit(f"{video}: ffmpeg decoded {len(decisions)} frames but ffprobe lists {len(pts)} packets")
    bars, marks = input_timeline(events)
    ticks = [(e["time_millis"], e["tick"], e["client_tick"]) for e in events if e["event"] == "tick"]
    tile_height = round(TILE_WIDTH * height / width / 2) * 2
    font = find_font()

    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    for old in out_dir.glob("*.png"):
        old.unlink()
    images = []
    number = 0
    for position, segment in enumerate(segments):
        kept = [i for i, d in enumerate(decisions) if segment_of[i] == position and d.kept]
        if not kept:
            continue
        number += 1
        ends = [frame_ms[k] for k in kept[1:]] + [segment.end_ms if math.isfinite(segment.end_ms)
                                                      else frame_ms[kept[-1]] + interval_ms]
        starts = [segment.start_ms if math.isfinite(segment.start_ms) else frame_ms[kept[0]]] \
            + [frame_ms[k] for k in kept[1:]]
        stretch_start, stretch_end = starts[0], ends[-1]
        lanes = lanes_in(bars, marks, stretch_start, stretch_end)
        chunks = pages(list(zip(kept, starts, ends)))
        for part, chunk in enumerate(chunks, start=1):
            name = f"{number:02d}-{safe(segment.name)}" + (f"-{part}of{len(chunks)}" if len(chunks) > 1 else "")
            first = chunk[0][0]
            rows, strips = [], []
            for row_start in range(0, len(chunk), COLUMNS):
                row = chunk[row_start:row_start + COLUMNS]
                rows.append([(frame - first, "f%d tick %d (client %d)" % ((frame,) + tick_at(ticks, frame_ms[frame])))
                             for frame, _, _ in row])
                strips.append(strip_layout([(s, e) for _, s, e in row], bars, marks, lanes))
            seek = max(0.0, pts[first] - (pts[first] - pts[first - 1]) / 2) if first else 0.0
            script = out_dir / f".{name}.graph"
            script.write_text(image_graph(rows, strips, tile_height, font), encoding="utf-8")
            run(["ffmpeg", "-v", "error", "-y", "-ss", f"{seek:.6f}", "-i", video, "-filter_complex_script",
                 str(script), "-map", "[out]", "-fps_mode", "passthrough", "-frames:v", "1", str(out_dir / f"{name}.png")])
            script.unlink()
            images.append({"file": f"{name}.png", "segment": segment.name, "frames": [f for f, _, _ in chunk],
                           "start_ms": chunk[0][1], "end_ms": chunk[-1][2]})
    (out_dir / "changed-pixels.csv").write_text(
        "frame,segment,kept,reference,changed_pixels\n" + "".join(
            f"{i},{segments[segment_of[i]].name},{int(d.kept)},{d.reference},{d.changed}\n"
            for i, d in enumerate(decisions)), encoding="utf-8")
    index = write_index(out_dir, video, segments, segment_of, decisions, images, marks, frame_ms, len(pts),
                        interval_ms, pixel_delta, min_changed)
    return images, index


def image_of(images, t_ms):
    """The image whose strip covers t_ms, or None."""
    return next((image["file"] for image in images if image["start_ms"] <= t_ms < image["end_ms"]), None)


def write_index(out_dir, video, segments, segment_of, decisions, images, marks, frame_ms, total, interval_ms,
                pixel_delta, min_changed):
    kept_total = sum(d.kept for d in decisions)
    fps = 1000.0 / interval_ms if interval_ms else 0.0
    lines = [f"# Flipbook of {Path(video).name}", "",
             f"{total} frames at about {fps:.2f} a second, {kept_total} drawn in {len(images)} images, "
             f"{total - kept_total} dropped as repeats.", "",
             f"A frame is a repeat when fewer than {min_changed} pixels of its {ANALYSIS_WIDTH}-wide grey picture "
             f"differ by more than {pixel_delta} levels from the last drawn frame of its stretch. Tiles are "
             f"{COLUMNS} across, {ROWS} down, {TILE_WIDTH} px wide, labelled `f<frame> tick <world tick> (client "
             f"<client tick>)`. Frames count from 0; `changed-pixels.csv` has the count behind every decision.", "",
             "Under each row of tiles is that row's input strip: one lane per key, a blue bar while down, a green "
             "mark at a press, an orange mark at a release, a red mark and `t<tick>` at a press while the key was "
             "already down. Column c of the strip covers the time from tile c's frame to the next drawn frame.", ""]
    down = [m for m in marks if m.kind == PRESS_WHILE_DOWN]
    lines.append("## Presses while down")
    lines.append("")
    if not down:
        lines.append("None.")
    for m in down:
        frame = max(0, bisect.bisect_right(frame_ms, m.time_ms) - 1)
        lines.append(f"- {m.key} at tick {m.tick} (client tick {m.client_tick}), frame {frame}: "
                     f"{image_of(images, m.time_ms) or 'outside the video'}")
    lines += ["", "## Images", "", "| File | Stretch | Frames drawn | First | Last |", "| --- | --- | --- | --- | --- |"]
    for image in images:
        lines.append(f"| {image['file']} | {image['segment']} | {len(image['frames'])} | {image['frames'][0]} "
                     f"| {image['frames'][-1]} |")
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
                     f"{kept} drawn, {len(frames) - kept} repeats.")
        mine = [r for r in ranges if segment_of[r[0]] == position]
        if mine:
            lines.append("")
            lines.append("Repeats: " + ", ".join(f"{a}-{b} (of {c})" if a != b else f"{a} (of {c})"
                                                   for a, b, c in mine) + ".")
        lines.append("")
    path = out_dir / "index.md"
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return path


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description="Change-only flipbook and input strip of a recording.")
    parser.add_argument("video")
    parser.add_argument("events")
    parser.add_argument("meta")
    parser.add_argument("--out", help="output directory, default VIDEO.flipbook")
    parser.add_argument("--pixel-delta", type=int, default=PIXEL_DELTA,
                        help=f"grey levels a pixel must differ by to count as changed (default {PIXEL_DELTA})")
    parser.add_argument("--changed-pixels", type=int, default=CHANGED_PIXELS,
                        help=f"changed pixels that make a frame a change (default {CHANGED_PIXELS})")
    args = parser.parse_args(argv)
    out = args.out or str(Path(args.video).with_suffix("")) + ".flipbook"
    images, index = build(args.video, args.events, args.meta, out, args.pixel_delta, args.changed_pixels)
    print(f"flipbook: {len(images)} images, index {index}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
