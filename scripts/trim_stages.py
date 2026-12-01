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
# A clip is asked to start this fraction of a frame interval before its first frame and to end this far after its last.
# ffmpeg keeps a frame whose time is at or after `-ss` and less than `-to - -ss` after the first kept frame's time, and
# writes the part with its first frame at 0. Half a frame leaves a tie: probing 30 fps parts cut at `pts - 0.5 / fps`
# and `pts + 0.5 / fps` gave one frame too many for some first frames and not for others, and the part's first time
# was one frame off. A quarter frame left every probed part (30 and 60 fps, first frames 0 to 140) at exactly the
# planned frames, with the part's first time exactly the margin before the frame's own.
CUT_MARGIN_FRAMES = 0.25
# The pictures that tell which source frame a part starts or ends on are this many pixels wide and high, in grey.
PICTURE_WIDTH = 320
PICTURE_HEIGHT = 180
# A frame next to the planned one counts as the one a part really shows only when its picture is nearer to the part's
# by more than this many grey levels (mean over the picture). The part is the planned frame re-encoded at crf 18: in
# the fixtures its mean difference from that frame was 0.12 to 0.21 levels and from its neighbours 2.3 to 3.2, and a
# static scene, where neighbours look the same, keeps the plan.
FRAME_MATCH_MARGIN = 1.0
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


def frame_pictures(video, indices) -> dict:
    """{frame index: grey picture of `PICTURE_WIDTH` x `PICTURE_HEIGHT` bytes} for the frames of `indices`."""
    wanted = sorted(set(indices))
    selection = "+".join(f"eq(n\\,{index})" for index in wanted)
    decoded = subprocess.run([
        "ffmpeg", "-v", "error", "-i", str(video), "-vf",
        f"select='{selection}',scale={PICTURE_WIDTH}:{PICTURE_HEIGHT}:flags=area,format=gray",
        "-fps_mode", "passthrough", "-frames:v", str(len(wanted)), "-f", "rawvideo", "-",
    ], check=True, capture_output=True).stdout
    size = PICTURE_WIDTH * PICTURE_HEIGHT
    return {index: decoded[position * size:(position + 1) * size] for position, index in enumerate(wanted)
            if len(decoded) >= (position + 1) * size}


def picture_distance(a: bytes, b: bytes) -> float:
    return sum(abs(x - y) for x, y in zip(a, b)) / len(a)


def real_frame(picture: bytes, planned: int, pictures: dict) -> int:
    """The source frame, among the planned frame and its neighbours in `pictures`, that `picture` shows."""
    nearest = min(pictures, key=lambda index: picture_distance(picture, pictures[index]))
    if picture_distance(picture, pictures[nearest]) + FRAME_MATCH_MARGIN < picture_distance(picture, pictures[planned]):
        return nearest
    return planned


def endpoint_failures(clip: list, part_frames: int, part_pictures: dict, source_pictures: dict, pushes: list,
                      record: tuple, frame_ms: list) -> list:
    """R5 on one part of the cut: the part's first and last frame are matched against the planned source frame and
    the one on each side of it, so a part cut one frame early or late is named even when it holds the right number of
    frames. The frames the part really starts and ends on must show the captions the plan requires of them."""
    begin, _, name, first, last, (start_ms, expected), (end_stage, end_ms, live) = clip
    last_part = part_frames - 1
    if part_frames < 1 or last_part not in part_pictures or 0 not in part_pictures or first not in source_pictures \
            or last not in source_pictures:
        return [f"R5 FAIL stage {name}: the pictures of the cut part's first and last frame, and of source frames "
                f"{first} and {last}, could not be read"]

    def near(frame: int) -> dict:
        return {index: source_pictures[index] for index in (frame - 1, frame, frame + 1) if index in source_pictures}

    opened = real_frame(part_pictures[0], first, near(first))
    closed = real_frame(part_pictures[last_part], last, near(last))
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
    margin = CUT_MARGIN_FRAMES * frame_interval(pts)
    lives = [live_caption(events, start_ms, stage) for start_ms, _, stage in spans]
    windows, failures = windows_from(spans, lives, pushes, record, frame_ms, video_start_ms)
    merged = merge(windows)
    neighbours = {index for clip in merged for frame in clip[3:5] for index in (frame - 1, frame, frame + 1)
                  if 0 <= index < len(pts)}
    source_pictures = frame_pictures(video_path, neighbours) if neighbours else {}

    parts = []
    counts = []
    for index, clip in enumerate(merged):
        begin, finish, stage, _, last = clip[:5]
        end = pts[last] + margin if 0 <= last < len(pts) else finish
        print(f"clip {index}: {begin:.2f}s - {end:.2f}s ({end - begin:.2f}s) {stage}")
        part = out_path.with_name(f"{out_path.stem}-part{index}.mp4")
        cut_clip(video_path, begin, end, part)
        parts.append(part)
        held = frame_count(part)
        counts.append(held)
        failures += endpoint_failures(clip, held, frame_pictures(part, {0, held - 1}) if held else {},
                                      source_pictures, pushes, record, frame_ms)

    listing = out_path.with_name(f"{out_path.stem}-concat.txt")
    listing.write_text("".join(f"file '{part.name}'\n" for part in parts))
    subprocess.run([
        "ffmpeg", "-v", "error", "-y", "-f", "concat", "-safe", "0", "-i", str(listing),
        "-c:v", "libx264", "-preset", "medium", "-crf", "18", "-pix_fmt", "yuv420p",
        "-c:a", "aac", "-b:a", "128k", str(out_path),
    ], check=True)
    stages = []
    frame = 0
    for held, (_, _, stage, *_) in zip(counts, merged):
        stages.append({"stage": stage, "startFrame": frame, "endFrameExclusive": frame + held})
        frame += held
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
