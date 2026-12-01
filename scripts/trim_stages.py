#!/usr/bin/env python3
"""Cuts a client GameTest recording down to its filmed stages.

usage: trim_stages.py LOG VIDEO.mp4 OUT.mp4 META.json

The test logs `STAGE_START <epoch ms> <id>` and `STAGE_END <epoch ms> <id>` around everything that is meant to be on
screen; the join, the dimension change, chunk loading and the off-camera rehearsal sit between the markers and are cut.
A stage is kept from the first frame that shows its caption to `TRAIL` after its end marker. Stages that touch or
overlap are kept as one continuous clip, so nothing is repeated or dropped between them.

The video starts at the recorder's selected start, which the metadata records as
`boundaries.selectedStartEpochSeconds`; a stage whose id repeats is paired with the first end that follows its start.
Which caption is in which frame comes from two files the recorder writes: the event log (the metadata's `events`, else
`<metadata name>.events.jsonl` beside it), whose `caption` events say when each caption was pushed, and the caption
record (the metadata's `frameCaptions`, else `<metadata name>.captions.bin` beside it), which holds the id of the
caption drawn into each frame of the video. A file that is missing or malformed, a record that does not match the
video, or a log that does not cover a stage stops the trim before it cuts anything.
"""
import bisect
import json
import re
import statistics
import struct
import subprocess
import sys
from pathlib import Path

MILLIS_PER_SECOND = 1000.0
TRAIL = 0.12
# ffmpeg starts a clip at the first frame whose presentation time is at or after the `-ss` time, so the clip is asked
# to start half a frame before the frame it must keep.
HALF_FRAME = 0.5
# The cut may be shorter than its windows by this much (a frame at 30 fps, and the rounding of the encoder's last
# packet) before the cut counts as having lost the end of a stage.
CUT_TOLERANCE_S = 0.1
RULE_FAILURE_STATUS = 3
EVENTS_SUFFIX = ".events.jsonl"
RECORD_SUFFIX = ".captions.bin"
RECORD_MAGIC = b"MMCFCAP1"
RECORD_COUNT_BYTES = 4
RECORD_HEADER_BYTES = len(RECORD_MAGIC) + RECORD_COUNT_BYTES
RECORD_ENTRY_BYTES = 4
# The record's id for a frame in which the recording's caption panel was not drawn.
NO_CAPTION = 0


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


def record_path_for(meta: dict, meta_path: Path) -> Path:
    named = Path(meta["frameCaptions"]) if meta.get("frameCaptions") else None
    if named is not None and named.exists():
        return named
    beside = meta_path.with_suffix(RECORD_SUFFIX)
    if beside.exists():
        return beside
    raise SystemExit(f"R5 not evaluated: no caption record at {named or '(the metadata names none)'} or {beside}")


def read_caption_record(path: Path, frames: int) -> tuple:
    """The caption id of every frame of the video, read from the record at `path`. A record whose magic, size or
    count is wrong, or whose count is not the video's frame count, stops the trim."""
    data = path.read_bytes()
    if len(data) < RECORD_HEADER_BYTES or data[:len(RECORD_MAGIC)] != RECORD_MAGIC:
        raise SystemExit(f"R5 not evaluated: {path} is not a caption record (it does not start with {RECORD_MAGIC.decode()})")
    (count,) = struct.unpack_from("<I", data, len(RECORD_MAGIC))
    if len(data) != RECORD_HEADER_BYTES + RECORD_ENTRY_BYTES * count:
        raise SystemExit(f"R5 not evaluated: {path} is {len(data)} bytes, but a record of {count} frames is "
                         f"{RECORD_HEADER_BYTES + RECORD_ENTRY_BYTES * count}")
    if count != frames:
        raise SystemExit(f"R5 not evaluated: {path} names {count} frames, the video has {frames}")
    return struct.unpack_from(f"<{count}I", data, RECORD_HEADER_BYTES)


def read_event_log(path: Path) -> list:
    events = []
    for number, line in enumerate(path.read_text(errors="replace").splitlines(), start=1):
        if not line.strip():
            continue
        try:
            event = json.loads(line)
        except ValueError as failure:
            raise SystemExit(f"R5 not evaluated: {path} line {number} is not a JSON event ({failure})")
        kind = event.get("event")
        if kind in ("tick", "caption") and not isinstance(event.get("time_millis"), (int, float)):
            raise SystemExit(f"R5 not evaluated: {path} line {number} is a {kind} with no time_millis")
        if kind == "caption" and (type(event.get("caption_id")) is not int or event["caption_id"] <= NO_CAPTION):
            raise SystemExit(f"R5 not evaluated: {path} line {number} is a caption with no caption_id of 1 or more")
        events.append(event)
    if not any(event.get("event") == "manifest" for event in events):
        raise SystemExit(f"R5 not evaluated: {path} has no manifest line")
    if not any(event.get("event") == "tick" for event in events):
        raise SystemExit(f"R5 not evaluated: {path} has no tick")
    return events


def check_coverage(events: list, spans: list) -> None:
    """Every stage needs a tick of the event log at or before its start marker and one at or after its end marker, so
    the log shows which caption was in force when the stage began and that it ran on to the stage's end."""
    times = sorted(event["time_millis"] for event in events if event.get("event") == "tick")
    uncovered = [stage for start_ms, finish_ms, stage in spans
                 if bisect.bisect_right(times, start_ms) == 0 or bisect.bisect_left(times, finish_ms) == len(times)]
    if uncovered:
        raise SystemExit("R5 not evaluated: the event log has no tick at or before the start marker and at or after "
                         "the end marker of stage " + ", stage ".join(uncovered))


def caption_pushes(events: list) -> list:
    """[epoch ms, caption id, stage id or None] for every `caption` event, in the order of the log."""
    return [[event["time_millis"], event["caption_id"], event.get("stage_id")]
            for event in events if event.get("event") == "caption"]


def check_record_ids(record: tuple, pushes: list) -> None:
    known = {caption_id for _, caption_id, _ in pushes}
    unknown = sorted(set(record) - known - {NO_CAPTION})
    if unknown:
        raise SystemExit("R5 not evaluated: the caption record shows caption " + ", caption ".join(map(str, unknown))
                         + ", which the event log never pushed")


def live_caption(events: list, start_ms: float, stage: str) -> bool:
    """Whether the `stage_start` event nearest to the stage's start marker was marked with a live caption."""
    starts = [event for event in events if event.get("event") == "stage_start" and event.get("stage_id") == stage
              and isinstance(event.get("time_millis"), (int, float))]
    if not starts:
        return False
    return bool(min(starts, key=lambda event: abs(event["time_millis"] - start_ms)).get("live_caption"))


def shown(caption_id: int) -> str:
    return "no caption" if caption_id == NO_CAPTION else f"caption {caption_id}"


def first_frame_showing(record: tuple, caption_id: int):
    try:
        return record.index(caption_id)
    except ValueError:
        return None


def caption_frame(start_ms: float, finish_ms: float, stage: str, pushes: list, record: tuple, frame_ms: list):
    """(frame, failure): the first frame of the stage's clip. A stage that opens with its own caption starts at the
    first frame the record shows that caption in. Any other stage starts at its start marker's frame, or at the first
    frame that shows the caption in force at the marker, if that comes later."""
    marker = bisect.bisect_left(frame_ms, start_ms)
    opening = next((push for push in pushes if push[2] == stage and start_ms <= push[0] <= finish_ms), None)
    if opening is not None:
        frame = first_frame_showing(record, opening[1])
        if frame is None:
            return marker, f"caption {opening[1]}, which opens the stage, is not drawn into any frame of the recording"
        return frame, None
    in_force = next((push for push in reversed(pushes) if push[0] <= start_ms), None)
    if in_force is None:
        return marker, None
    expected = in_force[1]
    drawn = first_frame_showing(record, expected)
    if drawn is None:
        return marker, f"caption {expected}, in force at the start marker, is not drawn into any frame of the recording"
    frame = max(marker, drawn)
    if frame >= len(record):
        return frame, None
    if record[frame] != expected and not any(
            push[1] == record[frame] and start_ms <= push[0] <= frame_ms[frame] for push in pushes):
        return frame, (f"caption {expected} is in force at the start marker but source frame {frame} shows "
                       f"{shown(record[frame])}")
    return frame, None


def clip_end_failure(finish_ms: float, live: bool, last: int, pushes: list, record: tuple):
    """The failure for a clip whose last frame shows a caption the stage may not end on, else None. A stage may end
    on a caption pushed at or before its end marker, a live stage also on a counter update (a push with no stage)
    pushed within `TRAIL` after it. With no caption pushed by then, the panel is not drawn."""
    if not 0 <= last < len(record):
        return None
    trail_ms = finish_ms + TRAIL * MILLIS_PER_SECOND
    allowed = {caption_id for at, caption_id, _ in pushes if at <= finish_ms}
    if live:
        allowed |= {caption_id for at, caption_id, owner in pushes if owner is None and finish_ms < at <= trail_ms}
    if not allowed:
        allowed = {NO_CAPTION}
    if record[last] in allowed:
        return None
    if record[last] == NO_CAPTION:
        return "the clip ends on a frame with no caption drawn"
    return f"the clip ends on caption {record[last]}, pushed after the stage's end marker"


def windows_from(spans: list, lives: list, pushes: list, record: tuple, frame_ms: list, video_start_ms: float):
    """([begin s, finish s, stage, first frame, last frame] for each stage, R5 failures). A window runs from the frame
    that first shows the stage's caption to `TRAIL` after its end marker; the frames are the source frames it names."""
    interval_ms = statistics.median(b - a for a, b in zip(frame_ms, frame_ms[1:])) if len(frame_ms) > 1 else 0.0
    windows = []
    failures = []
    for (start_ms, finish_ms, stage), live in zip(spans, lives):
        frame, failure = caption_frame(start_ms, finish_ms, stage, pushes, record, frame_ms)
        if failure:
            failures.append(f"R5 FAIL stage {stage}: {failure}")
        begin_ms = (frame_ms[frame] if frame < len(frame_ms) else start_ms) - video_start_ms
        finish = (finish_ms - video_start_ms) / MILLIS_PER_SECOND + TRAIL
        last = min(bisect.bisect_left(frame_ms, video_start_ms + finish * MILLIS_PER_SECOND) - 1, len(record) - 1)
        failure = clip_end_failure(finish_ms, live, last, pushes, record)
        if failure:
            failures.append(f"R5 FAIL stage {stage}: {failure}")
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


def cut_frame_failures(clips: list, stages: list) -> list:
    """R5 on the film that was cut: each clip must hold exactly the source frames its window names, first to last, so
    a clip that opens early shows the caption of the stage before and one that ends early loses the stage's end."""
    failures = []
    for (_, _, name, first, last), span in zip(clips, stages):
        held = span["endFrameExclusive"] - span["startFrame"]
        if held != last - first + 1:
            failures.append(f"R5 FAIL stage {name}: the cut holds {held} frames, the source frames {first}-{last} "
                            f"are {last - first + 1}")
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


def frame_times(video) -> list:
    """The presentation time in seconds of every frame of the video stream, in order."""
    probe = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "packet=pts_time",
                            "-of", "csv=p=0", str(video)], check=True, capture_output=True, text=True)
    return sorted(float(p.strip(",")) for p in probe.stdout.split() if p.strip(",") not in ("", "N/A"))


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
    check_coverage(events, spans)
    pushes = caption_pushes(events)
    pts = frame_times(video_path)
    frames = frame_count(video_path)
    if len(pts) != frames:
        raise SystemExit(f"R5 not evaluated: {video_path} has {frames} frames but ffprobe lists {len(pts)} packets")
    record = read_caption_record(record_path_for(meta, meta_path), frames)
    check_record_ids(record, pushes)
    frame_ms = [video_start_ms + p * MILLIS_PER_SECOND for p in pts]
    lives = [live_caption(events, start_ms, stage) for start_ms, _, stage in spans]
    windows, failures = windows_from(spans, lives, pushes, record, frame_ms, video_start_ms)
    merged = merge(windows)

    parts = []
    for index, (begin, finish, stage, _, last) in enumerate(merged):
        # With `-ss` before `-i`, ffmpeg keeps frames up to half a frame past `-to` (measured with `-ss 3.05` on a 30 fps
        # video: `-to 6.12` kept the frame at 6.133 s, `-to 6.10` stopped at 6.100 s), so the clip is asked to end on
        # its last frame's own time, not on `finish`, which can lie nearly a frame after it.
        end = pts[last] if 0 <= last < len(pts) else finish
        print(f"clip {index}: {begin:.2f}s - {end:.2f}s ({end - begin:.2f}s) {stage}")
        part = out_path.with_name(f"{out_path.stem}-part{index}.mp4")
        cut_clip(video_path, begin, end, part)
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
    failures += cut_frame_failures(merged, stages)
    for failure in failures:
        print(failure)
    return RULE_FAILURE_STATUS if failures else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
