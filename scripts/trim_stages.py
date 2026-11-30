#!/usr/bin/env python3
"""Cuts a client GameTest recording down to its filmed stages.

usage: trim_stages.py LOG VIDEO.mp4 OUT.mp4 META.json

The test logs `STAGE_START <epoch ms> <id>` and `STAGE_END <epoch ms> <id>` around everything that is meant to be on
screen; the join, the dimension change, chunk loading and the off-camera rehearsal sit between the markers and are cut.
A stage is kept from the frame that shows its caption, found in the recording's event log, to `TRAIL` after its end.
Stages that touch or overlap are kept as one continuous clip, so nothing is repeated or dropped between them.

The video starts at the recorder's selected start, which the metadata records as
`boundaries.selectedStartEpochSeconds`; a stage whose id repeats is paired with the first end that follows its start.
"""
import json
import math
import re
import statistics
import subprocess
import sys
from fractions import Fraction
from pathlib import Path

TRAIL = 0.12
# The screen shows a caption pushed in a game tick this many video frames after the first frame at or after that
# tick's time in the event log. Measured on the Accelerated Damage take client-gametest-20261130-174225: the caption
# box changed on the frame after the stage's start frame for 30 of its 31 stages (the 31st changed too little to
# register), and it is `SCREEN_LAG_FRAMES` in `flipbook.py`, whose test asserts the two agree.
CAPTION_LAG_FRAMES = 1
# A float rounding of a frame's time is not a frame.
FRAME_TIME_EPSILON = 1e-6
# The cut may be shorter than its windows by this much (a frame at 30 fps, and the rounding of the encoder's last
# packet) before the cut counts as having lost the end of a stage.
CUT_TOLERANCE_S = 0.1
RULE_FAILURE_STATUS = 3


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


def caption_pushes(events: str) -> list:
    """[epoch ms, caption] for every tick of the event log whose caption differs from the tick before."""
    pushes = []
    current = None
    for line in events.splitlines():
        try:
            event = json.loads(line)
        except ValueError:
            continue
        if event.get("event") == "tick" and "caption" in event and event["caption"] != current:
            current = event["caption"]
            pushes.append([float(event["time_millis"]), current])
    return pushes


def caption_frame(start_ms: float, finish_ms: float, pushes: list, video_start_ms: float, frame_s: float) -> int:
    """The video frame that first shows the stage's caption: `CAPTION_LAG_FRAMES` after the first frame at or after the
    first caption push inside the stage. A stage with no push of its own (no event log, or the same caption as the stage
    before) counts from its start marker."""
    push_ms = next((ms for ms, _ in pushes if start_ms <= ms <= finish_ms), start_ms)
    return math.ceil((push_ms - video_start_ms) / 1000.0 / frame_s - FRAME_TIME_EPSILON) + CAPTION_LAG_FRAMES


def windows_from(log: str, video_start_ms: float, frame_s: float, pushes: list = ()) -> list:
    """[begin, finish, stage] in seconds of the video for each stage: from the frame that shows its caption to `TRAIL`
    after its end."""
    return [[max(0.0, caption_frame(start_ms, finish_ms, pushes, video_start_ms, frame_s) * frame_s),
             (finish_ms - video_start_ms) / 1000.0 + TRAIL, stage]
            for start_ms, finish_ms, stage in stage_spans(log)]


def caption_failures(windows: list, log: str, video_start_ms: float, frame_s: float, pushes: list = ()) -> list:
    """R5, from the event log alone: every frame a window keeps lies between the frame that shows its stage's caption
    and the stage's end plus `TRAIL`, so no kept frame shows the caption of the stage before or after. Frames are
    counted from 0 in the recording."""
    spans = {}
    for start_ms, finish_ms, stage in stage_spans(log):
        spans.setdefault(stage, []).append((start_ms, finish_ms))
    failures = []
    for begin, finish, stage in windows:
        start_ms, finish_ms = spans[stage].pop(0)
        shown = caption_frame(start_ms, finish_ms, pushes, video_start_ms, frame_s)
        first_kept = math.floor(begin / frame_s + FRAME_TIME_EPSILON)
        if first_kept < shown:
            failures.append(f"R5 FAIL stage {stage}: frames {first_kept}-{shown - 1} of the recording are kept before "
                            f"the stage's caption shows on frame {shown}")
        last_allowed = (finish_ms - video_start_ms) / 1000.0 + TRAIL
        if finish > last_allowed + frame_s * FRAME_TIME_EPSILON:
            failures.append(f"R5 FAIL stage {stage}: frames {math.ceil(last_allowed / frame_s)}-"
                            f"{math.ceil(finish / frame_s) - 1} of the recording are kept after the stage's end plus "
                            f"its {TRAIL:.2f} s tail")
    return failures


def merge(windows: list) -> list:
    """The windows in order, those that touch or overlap joined into one clip named after all their stages."""
    merged = []
    for begin, finish, stage in sorted(windows):
        if merged and begin <= merged[-1][1]:
            merged[-1][1] = max(merged[-1][1], finish)
            merged[-1][2] += "+" + stage
        else:
            merged.append([begin, finish, stage])
    return merged


def cut_failures(windows: list, source_seconds: float, cut_seconds: float) -> list:
    """R2 after the cut: every stage, the last included, must still be in the film through its end marker and the
    TRAIL after it. The source's video must hold that tail, and the cut's video must be as long as its windows add up
    to. Both lengths are where the video stream ends (`video_end_seconds`), not the container's duration."""
    failures = [f"R2 FAIL stage {stage}: the recording ends at {source_seconds:.2f} s, before its end marker plus "
                f"the {TRAIL:.2f} s tail ({finish:.2f} s)"
                for begin, finish, stage in sorted(windows) if finish > source_seconds]
    expected = sum(min(finish, source_seconds) - begin for begin, finish, _ in merge(windows))
    last = max(windows, key=lambda window: window[1])[2]
    if cut_seconds < expected - CUT_TOLERANCE_S:
        failures.append(f"R2 FAIL stage {last}: the cut film is {cut_seconds:.2f} s, its stage windows add up to "
                        f"{expected:.2f} s, so the end of its last stage is cut short")
    return failures


def frame_seconds(video) -> float:
    """The duration of one frame of the video stream, from its frame rate."""
    rate = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=r_frame_rate",
                           "-of", "csv=p=0", str(video)], check=True, capture_output=True, text=True).stdout.strip()
    return float(1 / Fraction(rate))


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


def main(argv) -> int:
    log_path = Path(argv[1])
    video_path = Path(argv[2])
    out_path = Path(argv[3])
    meta_path = Path(argv[4])
    meta = json.loads(meta_path.read_text())
    video_start_ms = float(meta["boundaries"]["selectedStartEpochSeconds"]) * 1000.0
    log = log_path.read_text(errors="replace")
    frame_s = frame_seconds(video_path)
    events_path = Path(meta["events"]) if meta.get("events") else meta_path.with_suffix(".events.jsonl")
    if not events_path.exists():
        events_path = meta_path.with_suffix(".events.jsonl")
    if events_path.exists():
        pushes = caption_pushes(events_path.read_text(errors="replace"))
    else:
        pushes = []
        print("R5 not judged on caption pushes: no event log beside the metadata, so each stage is kept from the "
              "frame after its start marker")
    windows = windows_from(log, video_start_ms, frame_s, pushes)
    merged = merge(windows)

    parts = []
    for index, (begin, finish, stage) in enumerate(merged):
        print(f"clip {index}: {begin:.2f}s - {finish:.2f}s ({finish - begin:.2f}s) {stage}")
        part = out_path.with_name(f"{out_path.stem}-part{index}.mp4")
        subprocess.run([
            "ffmpeg", "-v", "error", "-y",
            "-ss", f"{begin:.3f}", "-to", f"{finish:.3f}", "-i", str(video_path),
            "-c:v", "libx264", "-preset", "medium", "-crf", "18", "-pix_fmt", "yuv420p",
            "-c:a", "aac", "-b:a", "128k", str(part),
        ], check=True)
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
    for part, (_, _, stage) in zip(parts, merged):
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
    failures = cut_failures(windows, video_end_seconds(video_path), video_end_seconds(out_path))
    failures += caption_failures(windows, log, video_start_ms, frame_s, pushes)
    for failure in failures:
        print(failure)
    return RULE_FAILURE_STATUS if failures else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
