#!/usr/bin/env python3
import array
import json
import math
from pathlib import Path
import subprocess
import sys

SAMPLE_RATE = 48000
MARKER_STEPS = 16
COLOR_TOLERANCE = 5
PITCH_STEPS = 8
BASE_FREQUENCY = 1000
MIN_TONE_AMPLITUDE = 10


def command(*args):
    return subprocess.run(args, check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE).stdout


def main():
    video = Path(sys.argv[1])
    metadata = json.loads(video.with_suffix(".json").read_text())
    tick = int(metadata["boundaries"]["worldTickCount"])
    rate = int(metadata["fps"])
    streams = json.loads(command("ffprobe", "-v", "error", "-show_streams", "-of", "json", str(video)))["streams"]
    picture = next(stream for stream in streams if stream["codec_type"] == "video")
    width, height = int(picture["width"]), int(picture["height"])
    raw = command("ffmpeg", "-hide_banner", "-loglevel", "error", "-sseof", "-1", "-i", str(video),
                  "-an", "-f", "rawvideo", "-pix_fmt", "rgb24", "-")
    final_picture = raw[-width * height * 3:]
    green = final_picture[(height // 2 * width + width // 2) * 3 + 1]
    expected_green = tick % MARKER_STEPS * MARKER_STEPS
    pcm = array.array("h", command("ffmpeg", "-hide_banner", "-loglevel", "error", "-i", str(video),
                                  "-vn", "-ac", "1", "-ar", str(SAMPLE_RATE), "-f", "s16le", "-"))
    if sys.byteorder != "little":
        pcm.byteswap()
    end = round(float(picture["duration"]) * SAMPLE_RATE)
    frame_samples = SAMPLE_RATE // rate
    tail = pcm[max(0, end - frame_samples):end]
    amplitudes = []
    for step in range(PITCH_STEPS):
        frequency = BASE_FREQUENCY * (1 + step / PITCH_STEPS)
        real = sum(value * math.cos(math.tau * frequency * index / SAMPLE_RATE) for index, value in enumerate(tail))
        imaginary = sum(value * math.sin(math.tau * frequency * index / SAMPLE_RATE) for index, value in enumerate(tail))
        amplitudes.append(math.hypot(real, imaginary) / len(tail))
    observed_step = max(range(PITCH_STEPS), key=amplitudes.__getitem__)
    expected_step = tick % PITCH_STEPS
    failures = []
    if abs(green - expected_green) > COLOR_TOLERANCE:
        failures.append("final picture is not the final world tick")
    if observed_step != expected_step or amplitudes[expected_step] < MIN_TONE_AMPLITUDE:
        failures.append("final audio interval does not contain the final world's tick tone")
    result = {"verdict": "FAIL" if failures else "PASS", "world_tick_count": tick, "fps": rate,
              "observed_green": green, "expected_green": expected_green,
              "observed_tone_step": observed_step, "expected_tone_step": expected_step,
              "tone_amplitudes": amplitudes, "failures": failures}
    print(json.dumps(result, indent=2))
    return int(bool(failures))


if __name__ == "__main__":
    raise SystemExit(main())
