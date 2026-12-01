#!/usr/bin/env python3
"""Cuts a client GameTest recording down to its filmed stages.

usage: trim_stages.py LOG VIDEO.mp4 OUT.mp4 META.json

The test logs `STAGE_START <epoch ms> <id>` and `STAGE_END <epoch ms> <id>` around everything that is meant to be on
screen; the join, the dimension change, chunk loading and the off-camera rehearsal sit between the markers and are cut.
A stage is kept from the first frame whose caption box shows its caption, found in the recorded pictures with the
flipbook's caption box and threshold, to `TRAIL` after its end marker. Stages that touch or overlap are kept as one
continuous clip, so nothing is repeated or dropped between them.

The video starts at the recorder's selected start, which the metadata records as
`boundaries.selectedStartEpochSeconds`; a stage whose id repeats is paired with the first end that follows its start.
The recording's event log (the metadata's `events`, else `<metadata name>.events.jsonl` beside it) says which stages
push a caption. A log that is missing, malformed or does not cover the stages stops the trim before it cuts anything.
"""
import bisect
import json
import re
import statistics
import subprocess
import sys
from pathlib import Path

import flipbook

MILLIS_PER_SECOND = 1000.0
TRAIL = 0.12
# The screen shows a caption up to this many frames after the first frame at or after its push in the event log:
# the README's "Time" measurement of the two Accelerated Damage takes of 28 Nov 2026 found the new text from one
# frame after the log's time to seven (README.md:545).
MAX_CAPTION_LAG_FRAMES = 7
# The least mean change, in grey levels over the caption box, that counts as a caption having appeared. The smallest
# caption change of the Accelerated Damage take client-gametest-20261130-174225 (a stage that only swaps "Vanilla
# behaviour (slow)" for "much faster") changed the box by 3.1 levels, below the flipbook's `CAPTION_SPIKE` (5.0), and
# the digits of a live counter by 0.5 or less.
MIN_CAPTION_CHANGE = 1.0
# ffmpeg starts a clip at the first frame whose presentation time is at or after the `-ss` time, so the clip is asked
# to start half a frame before the frame it must keep.
HALF_FRAME = 0.5
# The cut may be shorter than its windows by this much (a frame at 30 fps, and the rounding of the encoder's last
# packet) before the cut counts as having lost the end of a stage.
CUT_TOLERANCE_S = 0.1
RULE_FAILURE_STATUS = 3
EVENTS_SUFFIX = ".events.jsonl"


def stage_spans(log: str) -> list:
    """[start ms, end ms, stage] for each stage in the order it starts. A start is paired with the first end of its id
    that follows it."""
    starts = [(int(m.group(1)), m.group(2)) for m in re.finditer(r"STAGE_START (\d+) (\S+)", log)]
    ends = [(int(m.group(1)), m.group(2)) for m in re.finditer(r"STAGE_END (\d+) (\S+)", log)]
    if not starts:
        raise SystemExit("no STAGE_START markers in the log")
    used = [False] * len(ends)
    unmatched = []
    spans = []
    for start_ms, stage in starts:
        finish_ms = None
        for index, (end_ms, end_stage) in enumerate(ends):
            if not used[index] and end_stage == stage and end_ms >= start_ms:
                used[index] = True
                finish_ms = end_ms
                break
        if finish_ms is None:
            unmatched.append(stage)
            continue
        spans.append([start_ms, finish_ms, stage])
    if unmatched:
        raise SystemExit("STAGE_START without a following STAGE_END: " + ", ".join(unmatched))
    return spans


def events_path_for(meta: dict, meta_path: Path) -> Path:
    named = Path(meta["events"]) if meta.get("events") else None
    if named is not None and named.exists():
        return named
    beside = meta_path.with_suffix(EVENTS_SUFFIX)
    if beside.exists():
        return beside
    raise SystemExit(f"R5 not evaluated: no event log at {named or '(the metadata names none)'} or {beside}")


def read_event_log(path: Path) -> list:
    events = []
    for number, line in enumerate(path.read_text(errors="replace").splitlines(), start=1):
        if not line.strip():
            continue
        try:
            event = json.loads(line)
        except ValueError as failure:
            raise SystemExit(f"R5 not evaluated: {path} line {number} is not a JSON event ({failure})")
        if event.get("event") == "tick" and not isinstance(event.get("time_millis"), (int, float)):
            raise SystemExit(f"R5 not evaluated: {path} line {number} is a tick with no time_millis")
        events.append(event)
    return events


def uncovered_stages(events: list, spans: list) -> list:
    """The stages that have no tick of the event log between their markers."""
    times = sorted(event["time_millis"] for event in events if event.get("event") == "tick")
    return [stage for start_ms, finish_ms, stage in spans
            if bisect.bisect_right(times, finish_ms) == bisect.bisect_left(times, start_ms)]


def caption_pushes(events: list) -> list:
    """[epoch ms, caption] for every tick whose caption differs from the tick before. A tick with no caption leaves the
    next caption to count as a push, even if it is the one shown before."""
    pushes = []
    current = None
    for event in events:
        if event.get("event") != "tick":
            continue
        caption = event.get("caption")
        if caption != current:
            if caption is not None:
                pushes.append([float(event["time_millis"]), caption])
            current = caption
    return pushes


def caption_frame(start_ms: float, finish_ms: float, pushes: list, frame_ms: list, boxes: list):
    """(frame, failure): the first frame, from the stage's start marker on, whose caption box is nearer, by the
    flipbook's `caption_change`, to the box that has settled on the new caption than to the box before the marker. The
    settled box is the one `MAX_CAPTION_LAG_FRAMES` after the first frame at or after the stage's first caption push.
    A stage that pushes no caption keeps its start marker's frame. A push the pictures never show (the settled box is
    less than `MIN_CAPTION_CHANGE` from the one before) is a failure."""
    first = bisect.bisect_left(frame_ms, start_ms)
    push_ms = next((ms for ms, _ in pushes if start_ms <= ms <= finish_ms), None)
    if push_ms is None:
        return first, None
    last = min(len(frame_ms) - 1, bisect.bisect_left(frame_ms, push_ms) + MAX_CAPTION_LAG_FRAMES)
    if first > last:
        return first, f"the recording ends before the stage's start marker at {start_ms:.0f} ms"
    before, settled = boxes[max(first - 1, 0)], boxes[last]
    if flipbook.caption_change(settled, before) < MIN_CAPTION_CHANGE:
        return first, (f"frames {first}-{last} of the recording show no caption change although the event log "
                       f"pushes one at {push_ms:.0f} ms")
    for frame in range(first, last + 1):
        if flipbook.caption_change(boxes[frame], settled) < flipbook.caption_change(boxes[frame], before):
            return frame, None
    return last, None


def windows_from(spans: list, pushes: list, frame_ms: list, boxes: list, video_start_ms: float):
    """([begin s, finish s, stage, first frame, last frame] for each stage, R5 failures). A window runs from the frame
    that first shows the stage's caption to `TRAIL` after its end marker; the frames are the source frames it names."""
    interval_ms = statistics.median(b - a for a, b in zip(frame_ms, frame_ms[1:])) if len(frame_ms) > 1 else 0.0
    windows = []
    failures = []
    for start_ms, finish_ms, stage in spans:
        frame, failure = caption_frame(start_ms, finish_ms, pushes, frame_ms, boxes)
        if failure:
            failures.append(f"R5 FAIL stage {stage}: {failure}")
        begin_ms = (frame_ms[frame] if frame < len(frame_ms) else start_ms) - video_start_ms
        finish = (finish_ms - video_start_ms) / MILLIS_PER_SECOND + TRAIL
        last = bisect.bisect_left(frame_ms, video_start_ms + finish * MILLIS_PER_SECOND) - 1
        windows.append([max(0.0, (begin_ms - HALF_FRAME * interval_ms) / MILLIS_PER_SECOND), finish, stage, frame, last])
    return windows, failures


def merge(windows: list) -> list:
    """The windows in order, those that touch or overlap joined into one clip named after all their stages. A clip
    keeps the first frame of its first window and the last frame of its last."""
    merged = []
    for begin, finish, stage, first, last in sorted(windows):
        if merged and begin <= merged[-1][1]:
            merged[-1][1] = max(merged[-1][1], finish)
            merged[-1][2] += "+" + stage
            merged[-1][4] = max(merged[-1][4], last)
        else:
            merged.append([begin, finish, stage, first, last])
    return merged


def cut_failures(windows: list, source_seconds: float, cut_seconds: float) -> list:
    """R2 after the cut: every stage, the last included, must still be in the film through its end marker and the
    TRAIL after it. The source's video must hold that tail, and the cut's video must be as long as its windows add up
    to. Both lengths are where the video stream ends (`video_end_seconds`), not the container's duration."""
    failures = [f"R2 FAIL stage {stage}: the recording ends at {source_seconds:.2f} s, before its end marker plus "
                f"the {TRAIL:.2f} s tail ({finish:.2f} s)"
                for begin, finish, stage, *_ in sorted(windows) if finish > source_seconds]
    expected = sum(min(finish, source_seconds) - begin for begin, finish, *_ in merge(windows))
    last = max(windows, key=lambda window: window[1])[2]
    if cut_seconds < expected - CUT_TOLERANCE_S:
        failures.append(f"R2 FAIL stage {last}: the cut film is {cut_seconds:.2f} s, its stage windows add up to "
                        f"{expected:.2f} s, so the end of its last stage is cut short")
    return failures


def cut_caption_failures(clips: list, stages: list, source_boxes: list, cut_boxes: list) -> list:
    """R5 on the film that was cut: the first frame of each clip must show the caption of the source frame its first
    stage starts on, and the last frame the picture of the source frame its last stage ends on, by the flipbook's
    caption comparison. A clip that opens on an earlier frame shows the caption of the stage before."""
    failures = []
    for (_, _, name, first, last), span in zip(clips, stages):
        opening, closing = span["startFrame"], span["endFrameExclusive"] - 1
        names = name.split("+")
        if first < len(source_boxes) and flipbook.caption_change(cut_boxes[opening], source_boxes[first]) \
                > flipbook.CAPTION_SPIKE:
            failures.append(f"R5 FAIL stage {names[0]}: frame {opening} of the cut, the first of its clip, differs "
                            f"from source frame {first}, where the stage's caption first shows")
        if 0 <= last < len(source_boxes) and flipbook.caption_change(cut_boxes[closing], source_boxes[last]) \
                > flipbook.CAPTION_SPIKE:
            failures.append(f"R5 FAIL stage {names[-1]}: frame {closing} of the cut, the last of its clip, differs "
                            f"from source frame {last}, the last frame its window names")
    return failures


def frame_count(video):
    return int(subprocess.run([
        "ffprobe", "-v", "error", "-count_frames", "-select_streams", "v:0",
        "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", str(video),
    ], check=True, capture_output=True, text=True).stdout.strip())


def video_end_seconds(video) -> float:
    """The end of the video stream: the largest `pts_time + duration_time` over its packets, so audio that runs past
    the last picture does not count. A packet with no duration lasts one frame interval, the median gap between the
    stream's presentation times."""
    probe = subprocess.run(
        ["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "packet=pts_time,duration_time",
         "-of", "csv=p=0", str(video)], check=True, capture_output=True, text=True)
    packets = []
    for line in probe.stdout.splitlines():
        fields = line.strip().strip(",").split(",")
        if fields and fields[0] not in ("", "N/A"):
            packets.append((float(fields[0]), float(fields[1]) if len(fields) > 1 and fields[1] != "N/A" else None))
    if not packets:
        return 0.0
    times = sorted(pts for pts, _ in packets)
    interval = statistics.median(b - a for a, b in zip(times, times[1:])) if len(times) > 1 else 0.0
    return max(pts + (interval if length is None else length) for pts, length in packets)


def caption_boxes(video, profile) -> tuple:
    """(frame times in seconds from the video's start, the caption box of every frame), the box and the picture the
    flipbook compares."""
    width, height, pts = flipbook.probe(str(video))
    layout = flipbook.g_layout(flipbook.overlay_geometry(width, height, profile), width, height)
    boxes = [flipbook.caption_box_of(frame, layout) for frame in flipbook.g_frames(str(video), layout, width, height)]
    if len(boxes) != len(pts):
        raise SystemExit(f"{video}: ffmpeg decoded {len(boxes)} frames but ffprobe lists {len(pts)} packets")
    return pts, boxes


def cut_clip(video, begin, finish, part):
    subprocess.run([
        "ffmpeg", "-v", "error", "-y",
        "-ss", f"{begin:.3f}", "-to", f"{finish:.3f}", "-i", str(video),
        "-c:v", "libx264", "-preset", "medium", "-crf", "18", "-pix_fmt", "yuv420p",
        "-c:a", "aac", "-b:a", "128k", str(part),
    ], check=True)


def main(argv) -> int:
    log_path = Path(argv[1])
    video_path = Path(argv[2])
    out_path = Path(argv[3])
    meta_path = Path(argv[4])
    meta = json.loads(meta_path.read_text())
    video_start_ms = float(meta["boundaries"]["selectedStartEpochSeconds"]) * MILLIS_PER_SECOND
    spans = stage_spans(log_path.read_text(errors="replace"))
    events = read_event_log(events_path_for(meta, meta_path))
    missing = uncovered_stages(events, spans)
    if missing:
        raise SystemExit("R5 not evaluated: the event log has no tick between the markers of stage "
                         + ", stage ".join(missing))
    pushes = caption_pushes(events)

    pts, source_boxes = caption_boxes(video_path, meta.get("profile"))
    frame_ms = [video_start_ms + p * MILLIS_PER_SECOND for p in pts]
    windows, failures = windows_from(spans, pushes, frame_ms, source_boxes, video_start_ms)
    merged = merge(windows)

    parts = []
    for index, (begin, finish, stage, _, _) in enumerate(merged):
        print(f"clip {index}: {begin:.2f}s - {finish:.2f}s ({finish - begin:.2f}s) {stage}")
        part = out_path.with_name(f"{out_path.stem}-part{index}.mp4")
        cut_clip(video_path, begin, finish, part)
        parts.append(part)

    listing = out_path.with_name(f"{out_path.stem}-concat.txt")
    listing.write_text("".join(f"file '{part.name}'\n" for part in parts))
    subprocess.run([
        "ffmpeg", "-v", "error", "-y", "-f", "concat", "-safe", "0", "-i", str(listing),
        "-c:v", "libx264", "-preset", "medium", "-crf", "18", "-pix_fmt", "yuv420p",
        "-c:a", "aac", "-b:a", "128k", str(out_path),
    ], check=True)
    stages = []
    frame = 0
    for part, (_, _, stage, _, _) in zip(parts, merged):
        frames = frame_count(part)
        stages.append({"stage": stage, "startFrame": frame, "endFrameExclusive": frame + frames})
        frame += frames
    joined = frame_count(out_path)
    if joined != frame:
        raise SystemExit(f"the joined video has {joined} frames but its clips add up to {frame}; stage frames would be wrong")
    out_path.with_suffix(".stages.json").write_text(json.dumps(stages, indent=2) + "\n")
    for part in parts:
        part.unlink()
    listing.unlink()
    print("wrote", out_path)
    failures += cut_failures(windows, video_end_seconds(video_path), video_end_seconds(out_path))
    _, cut_boxes = caption_boxes(out_path, meta.get("profile"))
    failures += cut_caption_failures(merged, stages, source_boxes, cut_boxes)
    for failure in failures:
        print(failure)
    return RULE_FAILURE_STATUS if failures else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
