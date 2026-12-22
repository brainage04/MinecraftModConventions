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
from fractions import Fraction
from pathlib import Path

MILLIS_PER_SECOND = 1000.0
TRAIL = 0.12
# A clip is asked to start this fraction of a frame interval before its first frame and to end this far after its last.
# ffmpeg keeps a frame whose time is at or after `-ss` and less than `-to - -ss` after the first kept frame's time.
# Half a frame leaves a tie: probing 30 fps parts cut at `pts - 0.5 / fps` and `pts + 0.5 / fps` gave one frame too
# many for some first frames and not for others. A quarter frame left every probed part (30 and 60 fps, first frames
# 0 to 140) at exactly the planned frames.
CUT_MARGIN_FRAMES = 0.25
# The cut may be shorter than its windows by this much (a frame at 30 fps, and the rounding of the encoder's last
# packet) before the cut counts as having lost the end of a stage.
CUT_TOLERANCE_S = 0.1
RULE_FAILURE_STATUS = 3
EVENTS_SUFFIX = ".events.jsonl"
# The stopwatch at the top left, in the recording HUD's look: its margin, padding and pixel size (GUI scale 3 at 1080p).
CLOCK_ROWS = 360
CLOCK_MARGIN = 5
CLOCK_PADDING = 4
CLOCK_BACKDROP = bytes((0, 0, 0, 144))
CLOCK_COLOUR = bytes((255, 255, 255, 255))
CLOCK_SHADOW = bytes((62, 62, 62, 255))
CLOCK_GLYPH_HEIGHT = 7
CLOCK_GLYPHS = {
    "0": (" ### ", "#   #", "#  ##", "# # #", "##  #", "#   #", " ### "),
    "1": ("  #  ", " ##  ", "  #  ", "  #  ", "  #  ", "  #  ", "#####"),
    "2": (" ### ", "#   #", "    #", "  ## ", " #   ", "#   #", "#####"),
    "3": (" ### ", "#   #", "    #", "  ## ", "    #", "#   #", " ### "),
    "4": ("   ##", "  # #", " #  #", "#   #", "#####", "    #", "    #"),
    "5": ("#####", "#    ", "#### ", "    #", "    #", "#   #", " ### "),
    "6": ("  ## ", " #   ", "#    ", "#### ", "#   #", "#   #", " ### "),
    "7": ("#####", "#   #", "    #", "   # ", "  #  ", "  #  ", "  #  "),
    "8": (" ### ", "#   #", "#   #", " ### ", "#   #", "#   #", " ### "),
    "9": (" ### ", "#   #", "#   #", " ####", "    #", "   # ", " ##  "),
    ":": (" ", "#", " ", " ", " ", "#", " "),
    ".": (" ", " ", " ", " ", " ", " ", "#"),
}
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
        if not isinstance(event, dict):
            raise SystemExit(f"R5 not evaluated: {path} line {number} is not a JSON object")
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
    """[epoch ms, caption id, stage id or None, text or None] for every `caption` event, in the order of the log."""
    return [[event["time_millis"], event["caption_id"], event.get("stage_id"), event.get("text")]
            for event in events if event.get("event") == "caption"]


def check_record_ids(record: tuple, pushes: list) -> None:
    known = {push[1] for push in pushes}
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


def start_failure(frame: int, start_ms: float, expected, pushes: list, record: tuple, frame_ms: list):
    """The failure for a clip that opens on `frame` when the caption `expected` is in force at the start marker, else
    None. The frame may show that caption or one pushed since the marker."""
    if expected is None or not 0 <= frame < len(record):
        return None
    if record[frame] == expected or any(
            push[1] == record[frame] and start_ms <= push[0] <= frame_ms[frame] for push in pushes):
        return None
    return f"caption {expected} is in force at the start marker but source frame {frame} shows {shown(record[frame])}"


def caption_frame(start_ms: float, finish_ms: float, stage: str, pushes: list, record: tuple, frame_ms: list):
    """(frame, failure, expected): the first frame of the stage's clip and the caption it must open on. A stage that
    opens with a caption of other text than the one in force starts at the first frame the record shows that caption
    in. Any other stage, including one that pushes the text already on screen, starts at its start marker's frame, or
    at the first frame that shows the caption in force at the marker, if that comes later."""
    marker = bisect.bisect_left(frame_ms, start_ms)
    opening = next((push for push in pushes if push[2] == stage and start_ms <= push[0] <= finish_ms), None)
    in_force = next((push for push in reversed(pushes) if push[0] <= start_ms and push is not opening), None)
    if opening is not None and (in_force is None or opening[3] is None or opening[3] != in_force[3]):
        frame = first_frame_showing(record, opening[1])
        if frame is None:
            return (marker, f"caption {opening[1]}, which opens the stage, is not drawn into any frame of the recording",
                    opening[1])
        return frame, None, opening[1]
    if in_force is None:
        return marker, None, None
    expected = in_force[1]
    drawn = first_frame_showing(record, expected)
    if drawn is None:
        return (marker, f"caption {expected}, in force at the start marker, is not drawn into any frame of the "
                        f"recording", expected)
    frame = max(marker, drawn)
    return frame, start_failure(frame, start_ms, expected, pushes, record, frame_ms), expected


def clip_end_failure(finish_ms: float, live: bool, last: int, pushes: list, record: tuple):
    """The failure for a clip whose last frame shows a caption the stage may not end on, else None. A stage may end
    on a caption pushed at or before its end marker, a live stage also on a counter update (a push with no stage)
    pushed within `TRAIL` after it. With no caption pushed by then, the panel is not drawn."""
    if not 0 <= last < len(record):
        return None
    trail_ms = finish_ms + TRAIL * MILLIS_PER_SECOND
    allowed = {push[1] for push in pushes if push[0] <= finish_ms}
    if live:
        allowed |= {push[1] for push in pushes if push[2] is None and finish_ms < push[0] <= trail_ms}
    if not allowed:
        allowed = {NO_CAPTION}
    if record[last] in allowed:
        return None
    if record[last] == NO_CAPTION:
        return "the clip ends on a frame with no caption drawn"
    return f"the clip ends on caption {record[last]}, pushed after the stage's end marker"


def frame_interval(times: list) -> float:
    return statistics.median(b - a for a, b in zip(times, times[1:])) if len(times) > 1 else 0.0


def windows_from(spans: list, lives: list, pushes: list, record: tuple, frame_ms: list, video_start_ms: float):
    """([begin s, finish s, stage, first frame, last frame, (start ms, caption to open on), (stage, end ms, live)]
    for each stage, R5 failures). A window runs from the frame that first shows the stage's caption to `TRAIL` after
    its end marker; the frames are the source frames it names. The clip's end is judged where the clips are merged."""
    interval_ms = frame_interval(frame_ms)
    windows = []
    failures = []
    for (start_ms, finish_ms, stage), live in zip(spans, lives):
        frame, failure, expected = caption_frame(start_ms, finish_ms, stage, pushes, record, frame_ms)
        if failure:
            failures.append(f"R5 FAIL stage {stage}: {failure}")
        begin_ms = (frame_ms[frame] if frame < len(frame_ms) else start_ms) - video_start_ms
        finish = (finish_ms - video_start_ms) / MILLIS_PER_SECOND + TRAIL
        last = min(bisect.bisect_left(frame_ms, video_start_ms + finish * MILLIS_PER_SECOND) - 1, len(record) - 1)
        windows.append([max(0.0, (begin_ms - CUT_MARGIN_FRAMES * interval_ms) / MILLIS_PER_SECOND), finish, stage,
                        frame, last, (start_ms, expected), (stage, finish_ms, live)])
    return windows, failures


def merge(windows: list) -> list:
    """The windows in order, those that touch or overlap joined into one clip named after all their stages. A clip
    keeps the first frame of its first window and the last frame of its last, and the opening and ending details
    (what `windows_from` puts after the last frame) of the windows that supply them."""
    merged = []
    for begin, finish, stage, first, last, *details in sorted(windows, key=lambda window: window[:5]):
        if merged and begin <= merged[-1][1]:
            clip = merged[-1]
            clip[1] = max(clip[1], finish)
            clip[2] += "+" + stage
            if last > clip[4]:
                clip[4] = last
                clip[6:] = details[1:]
        else:
            merged.append([begin, finish, stage, first, last, *details])
    return merged


def cut_failures(windows: list, source_seconds: float, cut_seconds: float) -> list:
    """R2 after the cut: every stage, the last included, must still be in the film through its end marker and the
    TRAIL after it. The source's video must hold that tail, and the cut's video must be as long as its windows add up
    to. Both lengths are where the video stream ends (`video_end_seconds`), not the container's duration."""
    failures = [f"R2 FAIL stage {stage}: the recording ends at {source_seconds:.2f} s, before its end marker plus "
                f"the {TRAIL:.2f} s tail ({finish:.2f} s)"
                for begin, finish, stage, *_ in sorted(windows, key=lambda window: window[:5])
                if finish > source_seconds]
    expected = sum(min(finish, source_seconds) - begin for begin, finish, *_ in merge(windows))
    last = max(windows, key=lambda window: window[1])[2]
    if cut_seconds < expected - CUT_TOLERANCE_S:
        failures.append(f"R2 FAIL stage {last}: the cut film is {cut_seconds:.2f} s, its stage windows add up to "
                        f"{expected:.2f} s, so the end of its last stage is cut short")
    return failures


def nearest_frame(times: list, seconds: float) -> int:
    """The index of the frame whose time is nearest to `seconds`."""
    above = bisect.bisect_left(times, seconds)
    if above == 0:
        return 0
    if above == len(times):
        return len(times) - 1
    return above if times[above] - seconds < seconds - times[above - 1] else above - 1


def endpoint_failures(clip: list, part_times: list, source_times: list, pushes: list, record: tuple,
                      frame_ms: list) -> list:
    """R5 on one part of the cut. `cut_clip` keeps the source's timestamps in the part (`-copyts`), so the part's first
    and last time name the source frames it starts and ends on, whatever the pictures look like. A part that starts or
    ends on another frame than planned fails even when it holds the right number of frames, and the frames it really
    starts and ends on must show the captions the plan requires of them."""
    _, _, name, first, last, (start_ms, expected), (end_stage, end_ms, live) = clip
    if not part_times:
        return [f"R5 FAIL stage {name}: the cut part holds no frames"]
    opened = nearest_frame(source_times, part_times[0])
    closed = nearest_frame(source_times, part_times[-1])
    failures = []

    def show(frame: int) -> str:
        return shown(record[frame]) if 0 <= frame < len(record) else "no frame"

    if opened != first:
        failures.append(f"R5 FAIL stage {name}: the clip starts on source frame {opened} ({show(opened)}), "
                        f"the plan starts on frame {first} ({show(first)})")
    failure = start_failure(opened, start_ms, expected, pushes, record, frame_ms)
    if failure:
        failures.append(f"R5 FAIL stage {name}: {failure}")
    if closed != last:
        failures.append(f"R5 FAIL stage {end_stage}: the clip ends on source frame {closed} ({show(closed)}), "
                        f"the plan ends on frame {last} ({show(last)})")
    failure = clip_end_failure(end_ms, live, closed, pushes, record)
    if failure:
        failures.append(f"R5 FAIL stage {end_stage}: {failure}")
    return failures


def cut_frame_failures(clips: list, stages: list) -> list:
    """R5 on the film that was cut: each clip must hold exactly the source frames its window names, first to last, so
    a clip that opens early shows the caption of the stage before and one that ends early loses the stage's end."""
    failures = []
    for (_, _, name, first, last, *_), span in zip(clips, stages):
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


VIDEO_CODEC_ARGS = ("-c:v", "libx264", "-preset", "medium", "-crf", "18", "-pix_fmt", "yuv420p")
AUDIO_CODEC_ARGS = ("-c:a", "aac", "-b:a", "128k")
# Seek this far outside each clip's video window when reading source audio so the AAC decoder has warm-up packets
# before `atrim` starts and still covers the full final video frame.
AUDIO_SEEK_MARGIN_S = 0.1
# Require at least two samples of overlap between decoded source audio and a clip's [v_start, v_end] window so
# `atrim` cannot emit zero frames after 6-decimal timestamp formatting.
MIN_AUDIO_OVERLAP_SAMPLES = 2


def audio_stream_info(video):
    """(sample_rate, channel_layout) of the first audio stream, or None if the file has no audio."""
    probe = subprocess.run([
        "ffprobe", "-v", "error", "-select_streams", "a:0",
        "-show_entries", "stream=sample_rate,channel_layout", "-of", "csv=p=0", str(video),
    ], check=True, capture_output=True, text=True)
    for line in probe.stdout.splitlines():
        fields = [field.strip() for field in line.strip().strip(",").split(",")]
        if fields and fields[0]:
            if len(fields) < 2 or not fields[1] or fields[1] == "unknown":
                raise SystemExit(f"Cannot join audio from {video}: ffprobe did not report a channel layout")
            layout = fields[1]
            return fields[0], layout
    return None


def audio_frame_spans(video, sample_rate: int) -> list:
    """[(start s, end s)] for every decoded audio frame of `a:0`, sorted by start time."""
    probe = subprocess.run([
        "ffprobe", "-v", "error", "-select_streams", "a:0",
        "-show_frames", "-show_entries", "frame=best_effort_timestamp_time,duration_time,nb_samples",
        "-of", "csv=p=0", str(video),
    ], check=True, capture_output=True, text=True)
    spans = []
    for line in probe.stdout.splitlines():
        fields = [field.strip() for field in line.strip().strip(",").split(",")]
        if not fields or fields[0] in ("", "N/A"):
            continue
        start = float(fields[0])
        if len(fields) > 1 and fields[1] not in ("", "N/A"):
            duration = float(fields[1])
        elif len(fields) > 2 and fields[2] not in ("", "N/A") and sample_rate > 0:
            duration = int(fields[2]) / sample_rate
        else:
            duration = 0.0
        if duration > 0.0:
            spans.append((start, start + duration))
    spans.sort()
    return spans


def audio_overlaps(spans: list, start_s: float, end_s: float, min_overlap_s: float) -> bool:
    """Whether decoded audio frames cover at least `min_overlap_s` inside `[start_s, end_s]`."""
    overlap = 0.0
    for frame_start, frame_end in spans:
        if frame_end <= start_s:
            continue
        if frame_start >= end_s:
            break
        overlap += min(frame_end, end_s) - max(frame_start, start_s)
        if overlap >= min_overlap_s:
            return True
    return False


def video_height_and_rate(path: Path) -> tuple:
    """The video's height in pixels and its exact frame rate, as a fraction."""
    height, rate = subprocess.run(
        ["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=height,r_frame_rate",
         "-of", "csv=p=0", str(path)], check=True, capture_output=True, text=True).stdout.strip().split(",")[:2]
    return int(height), Fraction(rate)


def cut_clip(video, begin, finish, part):
    subprocess.run([
        "ffmpeg", "-v", "error", "-y",
        "-copyts", "-ss", f"{begin:.3f}", "-to", f"{finish:.3f}", "-i", str(video),
        "-an", *VIDEO_CODEC_ARGS, str(part),
    ], check=True)


def clock_text(seconds: Fraction) -> str:
    """The film's own time as MM:SS.cc."""
    hundredths = int(seconds * 100)
    return f"{hundredths // 6000:02d}:{hundredths // 100 % 60:02d}.{hundredths % 100:02d}"


def clock_picture(text: str, scale: int) -> tuple:
    """The clock panel as (width, height, RGBA bytes): white pixel digits with a shadow on the overlay's backdrop."""
    columns = sum(len(CLOCK_GLYPHS[character][0]) + 1 for character in text)
    width, height = columns + 2 * CLOCK_PADDING, CLOCK_GLYPH_HEIGHT + 1 + 2 * CLOCK_PADDING
    cells = [[CLOCK_BACKDROP] * width for _ in range(height)]
    for offset, colour in ((1, CLOCK_SHADOW), (0, CLOCK_COLOUR)):
        left = CLOCK_PADDING + offset
        for character in text:
            glyph = CLOCK_GLYPHS[character]
            for row, line in enumerate(glyph):
                for column, mark in enumerate(line):
                    if mark == "#":
                        cells[CLOCK_PADDING + offset + row][left + column] = colour
            left += len(glyph[0]) + 1
    picture = b"".join(b"".join(cell * scale for cell in row) * scale for row in cells)
    return width * scale, height * scale, picture


def join_clips(source_video: Path, parts: list, part_windows: list, out_path: Path, frames: int) -> None:
    """Joins cut video parts with the concat filter and source audio aligned to each part's video window.

    Video parts keep source timestamps (`-copyts`) so `endpoint_failures` can match frames to the source; here
    `setpts=PTS-STARTPTS` resets each part's video to start at 0. Audio is read from `source_video` across the full
    `[v_start, v_end]` video window rather than the truncated part audio, shifted against `v_start` so late-starting
    audio keeps its leading silence via `aresample=first_pts=0`, and padded at the tail with `apad` only where source
    audio ends before `v_end`. Parts whose window does not overlap source audio use `anullsrc` so `atrim` never runs on
    zero frames.

    The stopwatch goes on here, because only the joined video knows its own time: one picture for each of its `frames`.
    """
    audio_info = audio_stream_info(source_video)
    with_audio = audio_info is not None
    if with_audio:
        rate, layout = audio_info
        audio_spans = audio_frame_spans(source_video, int(rate))
        min_overlap_s = MIN_AUDIO_OVERLAP_SAMPLES / int(rate)
    else:
        audio_spans = []
        min_overlap_s = 0.0

    command = ["ffmpeg", "-v", "error", "-y"]
    if with_audio:
        command.append("-copyts")
    for part in parts:
        command += ["-i", str(part)]

    filters = []
    concat_inputs = []
    next_input = len(parts)
    for index, (v_start, v_end) in enumerate(part_windows):
        v_start_s = float(f"{v_start:.6f}")
        v_end_s = float(f"{v_end:.6f}")
        v_dur = max(0.0, v_end_s - v_start_s)
        filters.append(f"[{index}:v]setpts=PTS-STARTPTS[v{index}]")
        if with_audio:
            if audio_overlaps(audio_spans, v_start_s, v_end_s, min_overlap_s):
                seek_start = max(0.0, v_start_s - AUDIO_SEEK_MARGIN_S)
                seek_end = v_end_s + AUDIO_SEEK_MARGIN_S
                command += ["-vn"]
                if seek_start > 0.0:
                    command += ["-ss", f"{seek_start:.6f}"]
                command += ["-to", f"{seek_end:.6f}", "-i", str(source_video)]
                filters.append(
                    f"[{next_input}:a]atrim=start={v_start_s:.6f}:end={v_end_s:.6f},"
                    f"asetpts=PTS-{v_start_s:.6f}/TB,aresample=first_pts=0,"
                    f"apad=whole_dur={v_dur:.6f}[a{index}]"
                )
                next_input += 1
            else:
                filters.append(f"anullsrc=r={rate}:cl={layout},atrim=duration={v_dur:.6f}[a{index}]")
            concat_inputs.append(f"[v{index}][a{index}]")
        else:
            concat_inputs.append(f"[v{index}]")

    video_height, rate = video_height_and_rate(source_video)
    scale = max(1, round(video_height / CLOCK_ROWS))
    width, height, _ = clock_picture(clock_text(Fraction(0)), scale)
    margin = CLOCK_MARGIN * scale
    command += ["-f", "rawvideo", "-pix_fmt", "rgba", "-s", f"{width}x{height}", "-r", str(rate), "-i", "-"]
    clock = f"[joined][{next_input}:v]overlay={margin}:{margin}:eof_action=repeat[v]"
    if with_audio:
        filters.append(f"{''.join(concat_inputs)}concat=n={len(parts)}:v=1:a=1[joined][a]")
        command += ["-filter_complex", ";".join([*filters, clock]), "-map", "[v]", "-map", "[a]",
                    *VIDEO_CODEC_ARGS, *AUDIO_CODEC_ARGS, str(out_path)]
    else:
        filters.append(f"{''.join(concat_inputs)}concat=n={len(parts)}:v=1:a=0[joined]")
        command += ["-filter_complex", ";".join([*filters, clock]), "-map", "[v]", *VIDEO_CODEC_ARGS, str(out_path)]
    with subprocess.Popen(command, stdin=subprocess.PIPE) as encoder:
        for frame in range(frames):
            encoder.stdin.write(clock_picture(clock_text(frame / rate), scale)[2])
        encoder.stdin.close()
        if encoder.wait() != 0:
            raise SystemExit(f"ffmpeg could not join the clips: exit {encoder.returncode}")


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
    interval = frame_interval(pts)
    margin = CUT_MARGIN_FRAMES * interval
    lives = [live_caption(events, start_ms, stage) for start_ms, _, stage in spans]
    windows, failures = windows_from(spans, lives, pushes, record, frame_ms, video_start_ms)
    merged = merge(windows)

    parts = []
    part_windows = []
    counts = []
    for index, clip in enumerate(merged):
        begin, finish, stage, _, last = clip[:5]
        end = pts[last] + margin if 0 <= last < len(pts) else finish
        print(f"clip {index}: {begin:.2f}s - {end:.2f}s ({end - begin:.2f}s) {stage}")
        part = out_path.with_name(f"{out_path.stem}-part{index}.mp4")
        cut_clip(video_path, begin, end, part)
        parts.append(part)
        part_times = frame_times(part)
        part_end = video_end_seconds(part)
        if part_times and part_end <= part_times[-1]:
            part_end = part_times[-1] + interval
        part_windows.append((part_times[0], part_end) if part_times else (0.0, 0.0))
        counts.append(frame_count(part))
        failures += endpoint_failures(clip, part_times, pts, pushes, record, frame_ms)

    # The join reads the source's audio, so it cannot write over the source itself (OUT.mp4 may be VIDEO.mp4).
    joining = out_path.with_name(f"{out_path.stem}-joining{out_path.suffix}")
    join_clips(video_path, parts, part_windows, joining, sum(counts))
    stages = []
    frame = 0
    for held, (part_start, _), (_, _, stage, *_) in zip(counts, part_windows, merged):
        stages.append({
            "stage": stage,
            "startFrame": frame,
            "endFrameExclusive": frame + held,
            "sourceStartMillis": video_start_ms + part_start * MILLIS_PER_SECOND,
        })
        frame += held
    joined = frame_count(joining)
    if joined != frame:
        raise SystemExit(f"the joined video has {joined} frames but its clips add up to {frame}; stage frames would be wrong")
    source_end = video_end_seconds(video_path)
    joining.replace(out_path)
    out_path.with_suffix(".stages.json").write_text(json.dumps(stages, indent=2) + "\n")
    for part in parts:
        part.unlink()
    print("wrote", out_path)
    failures += cut_failures(windows, source_end, video_end_seconds(out_path))
    failures += cut_frame_failures(merged, stages)
    for failure in failures:
        print(failure)
    return RULE_FAILURE_STATUS if failures else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
