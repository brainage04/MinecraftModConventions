#!/usr/bin/env python3
"""Measure the fixture's UI click onsets against its traced sound starts."""
import argparse
import csv
import json
import math
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
from check_audio_timing import (  # noqa: E402
    INT16_FULL_SCALE,
    MAX_EARLY_MS,
    MAX_GAP_DEVIATION_MS,
    SAMPLE_RATE,
    decode_mono_pcm,
)

PULSES = 8
GAP_MS = 500.0
AMPLITUDE_THRESHOLD = 0.01 * INT16_FULL_SCALE
QUIET_SAMPLES = SAMPLE_RATE // 10
MAX_LAG_MS = 40.0
MICROS_PER_SECOND = 1_000_000


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", type=Path)
    parser.add_argument("--attack-ms", type=float, required=True,
                        help="Measured waveform attack at the detector threshold, before recorder latency")
    args = parser.parse_args()
    if not math.isfinite(args.attack_ms) or args.attack_ms < 0:
        parser.error("--attack-ms must be finite and non-negative")
    stem = args.video.with_suffix("")
    meta = json.loads(stem.with_suffix(".json").read_text())
    selected_start = float(meta["boundaries"]["selectedStartEpochSeconds"])
    with Path(str(stem) + "-boundaries-sounds.csv").open() as source:
        starts = [int(row["playUs"]) / MICROS_PER_SECOND - selected_start
                  for row in csv.DictReader(source) if row["sound"] == "minecraft:ui.button.click"]
    samples = decode_mono_pcm(args.video)
    onsets = []
    last_loud = -QUIET_SAMPLES - 1
    for index, sample in enumerate(samples):
        if abs(sample) > AMPLITUDE_THRESHOLD:
            if index - last_loud > QUIET_SAMPLES:
                onsets.append(index / SAMPLE_RATE)
            last_loud = index
    gaps = [(right - left) * 1000 for left, right in zip(onsets, onsets[1:])]
    lags = [(onset - start) * 1000 for onset, start in zip(onsets, starts)]
    failures = []
    if len(starts) != PULSES or len(onsets) != PULSES:
        failures.append(f"expected {PULSES} starts and onsets, got {len(starts)} starts and {len(onsets)} onsets")
    adjusted_lags = [lag - args.attack_ms for lag in lags]
    if any(abs(gap - GAP_MS) > MAX_GAP_DEVIATION_MS for gap in gaps):
        failures.append(f"onset gaps differ from {GAP_MS} ms by more than {MAX_GAP_DEVIATION_MS} ms")
    if len(onsets) == len(starts) and any(lag < -MAX_EARLY_MS or lag > MAX_LAG_MS for lag in adjusted_lags):
        failures.append(f"attack-adjusted onsets fall outside {-MAX_EARLY_MS}..{MAX_LAG_MS} ms of their traced start")
    result = dict(verdict="FAIL" if failures else "PASS", onsets_s=onsets,
                  onset_gaps_ms=gaps, traced_starts_s=starts, onset_lags_ms=lags,
                  attack_adjusted_lags_ms=adjusted_lags, waveform_attack_ms=args.attack_ms,
                  duration_s=len(samples) / SAMPLE_RATE, failures=failures)
    print(json.dumps(result, indent=2))
    return bool(failures)

if __name__ == "__main__":
    sys.exit(main())
