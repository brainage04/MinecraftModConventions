#!/usr/bin/env python3
"""Cuts a client GameTest recording down to its filmed stages.

usage: trim_stages.py LOG VIDEO.mp4 OUT.mp4 META.json [--flipbook DIR]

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

The recording is decoded once and the film compressed once, both on the graphics card, and the film checks read the
finished film once. `--flipbook DIR` also runs `flipbook.py --no-sheets` on the recording, from the same decode. A host
without an NVIDIA card gets an error.
"""
import argparse
import bisect
import contextlib
import itertools
import json
import re
import statistics
import struct
import subprocess
import sys
import tempfile
from concurrent.futures import ThreadPoolExecutor
from fractions import Fraction
from pathlib import Path

import film_checks
import flipbook
from film_clock import clock_picture, clock_place, clock_scale, clock_text, video_height_and_rate

MILLIS_PER_SECOND = 1000.0
TRAIL = 0.12
# A window begins this fraction of a frame interval before its first frame, so a stage that starts that close after the
# end of the one before is one clip with it.
CUT_MARGIN_FRAMES = 0.25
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


def endpoint_failures(clip: list, held: list, pushes: list, record: tuple, frame_ms: list) -> list:
    """R5 on one clip of the cut, which holds the source frames `held`. ffmpeg names the source time of every picture it
    compresses, whatever the pictures look like. A clip that starts or ends on another frame than planned fails even
    when it holds the right number of frames, and the frames it really starts and ends on must show the captions the
    plan requires of them."""
    _, _, name, first, last, (start_ms, expected), (end_stage, end_ms, live) = clip
    if not held:
        return [f"R5 FAIL stage {name}: the cut part holds no frames"]
    opened, closed = held[0], held[-1]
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


# ffmpeg writes the source time of every picture of the film to this file.
KEPT_TIMES = "kept.txt"
READ_FRAMES = "read.txt"
# An output that writes one line to READ_FRAMES for every picture decoded from the source, and no video.
COUNT_READ = ("-map", "0:v", "-fps_mode", "passthrough", "-stats_enc_pre:v", READ_FRAMES, "-stats_enc_pre_fmt:v", "{ptsi}",
              "-c:v", "wrapped_avframe", "-f", "null", "-")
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


def selection(clips: list) -> str:
    """The `select` expression that keeps the source frames of the clips."""
    return "+".join(f"between(n,{first},{last})" for _, _, _, first, last, *_ in clips)


def cut_film(source_video: Path, clips: list, pts: list, out_path: Path, review: flipbook.Take | None,
             clock: tuple[int, int]) -> tuple:
    """Writes the clips as one film, from one decode of the source. Returns the source time of every picture in it, and
    with a `review` what `flipbook.measure` measured on the source.

    Audio is read from `source_video` from the first picture of each clip on, for exactly as long as the clip's pictures
    last in the film, shifted against `v_start` so late-starting audio keeps its leading silence via
    `aresample=first_pts=0`, and padded at the tail with `apad` only where source audio ends before `v_end`. Clips whose
    window does not overlap source audio use `anullsrc` so `atrim` never runs on zero frames.

    The stopwatch goes on here too, with its left and top edge at `clock`: one picture for each picture of the film.
    """
    audio_info = audio_stream_info(source_video)
    with_audio = audio_info is not None
    if with_audio:
        sample_rate, layout = audio_info
        audio_spans = audio_frame_spans(source_video, int(sample_rate))
        min_overlap_s = MIN_AUDIO_OVERLAP_SAMPLES / int(sample_rate)
    else:
        audio_spans = []
        min_overlap_s = 0.0

    card = flipbook.CARD
    source = str(source_video.resolve())
    video_height, rate = video_height_and_rate(source_video)
    scale = clock_scale(video_height)
    width, height, _ = clock_picture(clock_text(Fraction(0)), scale)
    frames = sum(max(0, last - first + 1) for _, _, _, first, last, *_ in clips)
    command = ["ffmpeg", "-v", "error", "-y", "-copyts", *card.decode, "-i", source,
               "-f", "rawvideo", "-pix_fmt", "rgba", "-s", f"{width}x{height}", "-framerate", str(rate), "-i", "-"]

    # The card pads a picture of 1080 rows to 1088, and a filter that copies one for drawing on it hands on all 1088
    # (ffmpeg 8.1). `format=yuv420p` makes a new picture of the right size on the processor, which `overlay_cuda` has no
    # way to do on the card.
    filters = [
        f"[0:v]select='{selection(clips)}',settb={1 / rate},setpts=N,{card.fetch},format=yuv420p[kept]",
        f"[1:v]settb={1 / rate},setpts=N[clock]",
        f"[kept][clock]overlay={clock[0]}:{clock[1]}:eof_action=repeat[v]",
    ]
    sounds = []
    next_input = 2
    for index, (_, _, _, first, last, *_) in enumerate(clips):
        v_dur = float(max(0, last - first + 1) / rate)
        v_start_s = pts[first] if v_dur else 0.0
        v_end_s = v_start_s + v_dur
        if with_audio:
            if audio_overlaps(audio_spans, v_start_s, v_end_s, min_overlap_s):
                seek_start = max(0.0, v_start_s - AUDIO_SEEK_MARGIN_S)
                seek_end = v_end_s + AUDIO_SEEK_MARGIN_S
                command += ["-vn"]
                if seek_start > 0.0:
                    command += ["-ss", f"{seek_start:.6f}"]
                command += ["-to", f"{seek_end:.6f}", "-i", source]
                filters.append(
                    f"[{next_input}:a]atrim=start={v_start_s:.6f}:end={v_end_s:.6f},"
                    f"asetpts=PTS-{v_start_s:.6f}/TB,aresample=first_pts=0,"
                    f"apad=whole_dur={v_dur:.6f}[a{index}]"
                )
                next_input += 1
            else:
                filters.append(f"anullsrc=r={sample_rate}:cl={layout},atrim=duration={v_dur:.6f}[a{index}]")
            sounds.append(f"[a{index}]")

    outputs = ["-map", "[v]", "-fps_mode", "passthrough", "-enc_time_base:v", str(1 / rate), *card.encode,
               "-stats_enc_pre:v", KEPT_TIMES, "-stats_enc_pre_fmt:v", "{ptsi} {tbi}"]
    if with_audio:
        filters.append(f"{''.join(sounds)}concat=n={len(sounds)}:v=0:a=1[a]")
        outputs += ["-map", "[a]", *AUDIO_CODEC_ARGS]
    outputs += [str(out_path.resolve()), *COUNT_READ]
    graphs = ["-filter_complex", ";".join(filters)]
    if review:
        # A graph of its own, which ffmpeg runs beside the other one on the same decoded pictures.
        graph, measured = flipbook.measuring(review.layout, review.width, review.height)
        graphs += ["-filter_complex", graph]
        outputs += measured

    def write_clocks(pipe) -> None:
        # An ffmpeg that stops early, as on a host without a card, is reported by its exit status.
        with contextlib.suppress(BrokenPipeError), pipe:
            for frame in range(frames):
                pipe.write(clock_picture(clock_text(frame / rate), scale)[2])

    command += [*graphs, *outputs]
    with tempfile.TemporaryDirectory() as directory:
        if review:
            results = flipbook.measure(review, command, directory, write_clocks)
        else:
            results = None
            with subprocess.Popen(command, stdin=subprocess.PIPE, cwd=directory) as encoder:
                write_clocks(encoder.stdin)
            if encoder.returncode != 0:
                raise SystemExit(f"ffmpeg could not cut {source_video}: exit {encoder.returncode}")
        require_every_frame(source_video, Path(directory), pts)
        return kept_times(Path(directory) / KEPT_TIMES), results


def require_every_frame(video: Path, directory: Path, pts: list) -> None:
    """The caption record and the plan count packets, so a packet that decodes to no picture would shift both."""
    read = len((directory / READ_FRAMES).read_text().splitlines())
    if read != len(pts):
        raise SystemExit(f"R5 not evaluated: {video} has {read} frames but ffprobe lists {len(pts)} packets")


def check_every_frame(video: Path, pts: list) -> None:
    with tempfile.TemporaryDirectory() as directory:
        subprocess.run(["ffmpeg", "-v", "error", "-nostdin", *flipbook.CARD.decode, "-i", str(video.resolve()),
                        *COUNT_READ], check=True, cwd=directory)
        require_every_frame(video, Path(directory), pts)


def kept_times(path: Path) -> list:
    """The times in seconds in a file that ffmpeg wrote as `{ptsi} {tbi}`, one picture on each line."""
    times = []
    for line in path.read_text().splitlines():
        ticks, base = line.split()
        times.append(float(int(ticks) * Fraction(base)))
    return times


def clips_of(shown: list, clips: list) -> list:
    """The source frames `shown` in the film, as one list for each clip. A frame outside the plan counts to the clip it is
    nearest to."""
    held = [[] for _ in clips]
    borders = [(before[4] + after[3]) / 2 for before, after in zip(clips, clips[1:])]
    for frame in shown:
        held[bisect.bisect_left(borders, frame)].append(frame)
    return held


def main(argv) -> int:
    parser = argparse.ArgumentParser(description="Cuts a client GameTest recording down to its filmed stages.")
    for name in ("log", "video", "out", "meta"):
        parser.add_argument(name, type=Path)
    parser.add_argument("--flipbook", type=Path, metavar="DIR",
                        help="also check the whole recording as flipbook.py --no-sheets does, and write its numbers to DIR")
    args = parser.parse_args(argv[1:])
    log_path, video_path, out_path, meta_path = args.log, args.video, args.out, args.meta
    meta = json.loads(meta_path.read_text())
    if software := film_checks.card_failures(meta):
        raise SystemExit("\n".join(software))
    video_start_ms = float(meta["boundaries"]["selectedStartEpochSeconds"]) * MILLIS_PER_SECOND
    spans = stage_spans(log_path.read_text(errors="replace"))
    events_path = events_path_for(meta, meta_path)
    events = read_event_log(events_path)
    check_coverage(events, spans)
    clock = clock_place(events, spans[0][0])
    pushes = caption_pushes(events)
    pts = frame_times(video_path)
    record = read_caption_record(record_path_for(meta, meta_path), len(pts))
    check_record_ids(record, pushes)
    frame_ms = [video_start_ms + p * MILLIS_PER_SECOND for p in pts]
    interval = frame_interval(pts)
    lives = [live_caption(events, start_ms, stage) for start_ms, _, stage in spans]
    windows, failures = windows_from(spans, lives, pushes, record, frame_ms, video_start_ms)
    merged = merge(windows)

    for index, (begin, _, stage, first, last, *_) in enumerate(merged):
        end = pts[last] + interval if first <= last else begin
        print(f"clip {index}: {begin:.2f}s - {end:.2f}s ({end - begin:.2f}s) {stage}")
    review = flipbook.read_take(video_path, events_path, meta_path, args.flipbook, sheet_stages=set()) if args.flipbook else None

    # The cut reads the source, so it cannot write over the source itself (OUT.mp4 may be VIDEO.mp4).
    joining = out_path.with_name(f"{out_path.stem}-joining{out_path.suffix}")
    kept, measured = cut_film(video_path, merged, pts, joining, review, clock)
    held = clips_of([nearest_frame(pts, seconds) for seconds in kept], merged)
    stages = []
    ends = list(itertools.accumulate(map(len, held), initial=0))
    for clip, frames, first, end in zip(merged, held, ends, ends[1:]):
        failures += endpoint_failures(clip, frames, pushes, record, frame_ms)
        stages.append({
            "stage": clip[2],
            "startFrame": first,
            "endFrameExclusive": end,
            "sourceStartMillis": video_start_ms + (pts[frames[0]] if frames else 0.0) * MILLIS_PER_SECOND,
        })
    source_end = video_end_seconds(video_path)
    with ThreadPoolExecutor(1) as reviewer:
        reviewed = reviewer.submit(flipbook.report, review, *measured) if review else None
        pictures = film_checks.read_pictures(joining, clock)
        if len(pictures.clocks) != len(kept):
            raise SystemExit(f"the film has {len(pictures.clocks)} frames but its clips add up to {len(kept)}; stage "
                             "frames would be wrong")
        if reviewed:
            images, index, review_failures = reviewed.result()
            print(f"flipbook: {len(images)} images, index {index}")
            failures += review_failures
    joining.replace(out_path)
    out_path.with_suffix(".stages.json").write_text(json.dumps(stages, indent=2) + "\n")
    print("wrote", out_path)
    rate = video_height_and_rate(out_path)[1]
    failures += cut_failures(windows, source_end, video_end_seconds(out_path))
    failures += cut_frame_failures(merged, stages)
    failures += film_checks.film_failures(pictures, rate, events, stages)
    if note := film_checks.server_note(events, stages, rate):
        print(note)
    for failure in failures:
        print(failure)
    return RULE_FAILURE_STATUS if failures else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
