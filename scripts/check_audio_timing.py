#!/usr/bin/env python3
"""Checks that hit-sound onsets in a recording match the spacing and causality of attack inputs.

usage: check_audio_timing.py VIDEO.mp4 [EVENTS.jsonl] [META.json]

For every marked stage with at least MIN_STAGE_INPUTS regularly spaced attack inputs (`key.mouse.left`
presses in the event log), decodes mono 48 kHz PCM from VIDEO.mp4 with PTS alignment, detects sharp
hit-sound onsets, and fails when:
  (a) a sound starts more than MAX_EARLY_MS before the input that caused it,
  (b) any consecutive onset gap differs from the expected input spacing by more than MAX_GAP_DEVIATION_MS, or
  (c) the spread (max - min) of consecutive onset gaps exceeds MAX_GAP_SPREAD_MS.

When EVENTS.jsonl or META.json is omitted, looks beside VIDEO.mp4 for `<stem>.events.jsonl` and
`<stem>.json` (using META.json's `events` path first when it exists). Exits 0 when every checked
stage passes, 1 when any stage fails, and 2 on invalid arguments or malformed inputs.
"""
from __future__ import annotations

import argparse
import array
import json
import math
import statistics
import subprocess
import sys
from pathlib import Path
from typing import NamedTuple

SAMPLE_RATE = 48_000
INT16_FULL_SCALE = 32768.0
MILLIS_PER_SECOND = 1000.0
SERVER_TICK_MS = 50.0

ATTACK_KEY = "key.mouse.left"
MIN_STAGE_INPUTS = 4
# At 30 fps, 5-tick presses alternate 233 and 267 ms (+/-17 ms around 250 ms). Round 11 regular attack
# stages stayed within 230 to 270 ms (max deviation 20 ms).
INPUT_REGULARITY_TOLERANCE_MS = 45.0

# Thresholds derived from AcceleratedDamage round 11 (20261130-182145):
# (a) Causality: 5 ms covers timestamp rounding and AAC frame alignment. Round 11 FIFO stalls pulled
# hits 48.7 to 123.3 ms before their triggering press (melee-on -78.4/-48.7 ms, melee-off -110.5 ms,
# cooldown-on -97.0/-85.2 ms, thorns-on -123.3 ms).
MAX_EARLY_MS = 5.0
# (b) Gap deviation: unblocked 30 fps hits in round 11 (melee-on Hits 4-7, cooldown-on Hits 4-7)
# measured 234 to 268 ms around 250 ms (max deviation 18 ms). 60 ms allows 16.7 ms tick quantization,
# one 33.3 ms frame shift and 10 ms onset margin. Round 11 stalls deviated by 167 ms in melee-on and
# 260 ms in cooldown-off.
MAX_GAP_DEVIATION_MS = 60.0
# (c) Gap spread: unblocked 30 fps hits in round 11 had a 34 ms spread. Round 11 stalls reached
# 279 ms in melee-on, 267 ms in cooldown-on, 387 ms in cooldown-off and 160 ms in melee-off.
MAX_GAP_SPREAD_MS = 80.0

# Onset detection parameters calibrated on round 11 raw audio:
# Sword and mace hit cracks reached dmax 0.074 to 0.149 and peak 0.113 to 0.279, while mob hurt-groan
# tails stayed near dmax 0.035 and peak 0.082.
HOP_MS = 1.0
WINDOW_MS = 4.0
# Leaving a 3 ms guard before the candidate window prevents a hit sound's 2 to 3 ms attack ramp from
# masking itself while still rejecting sustained tails.
PRE_WINDOW_START_MS = 8.0
PRE_WINDOW_END_MS = 3.0
REFINE_LOOKBACK_MS = 4.0
MIN_PEAK = 0.05
MIN_DMAX = 0.04
REL_PEAK_FRACTION = 0.60
REL_DMAX_FRACTION = 0.55
# 99.5th percentile across the stage window resists a single merged double-amplitude burst
# (round 11 cooldown-off Hit 5+6 reached peak 0.309 vs 0.165 normal).
REF_QUANTILE = 0.995
QUIET_PRE_RATIO = 0.45
REFINE_THRESHOLD_RATIO = 0.45
# Round 11's tightest bunched hit pairs were 46.3 ms (thorns-on) and 71.0 ms (cooldown-on).
MIN_ONSET_GAP_MS = 45.0

# Search margins around a stage's attack presses (round 11 jumps reached 136 ms early).
PRE_SEARCH_S = 0.150
POST_SEARCH_S = 0.150
MIN_TAIL_SEARCH_S = 0.250
# Under vanilla i-frames (e.g. round 11 melee-off, thorns-off), only every second 5-tick swing lands
# a loud hit at 2 * T_nom (500 ms).
STRIDE_TWO_RATIO = 1.5
# Unblocked 30 fps hit sound lag in round 11 was 62 to 101 ms after the press.
DEFAULT_HIT_LAG_S = 0.080
MAX_REF_LAG_S = 0.150


class Press(NamedTuple):
    time_s: float
    server_tick: int | None


class Stage(NamedTuple):
    stage_id: str
    start_s: float
    end_s: float
    presses: list[Press]


class StageResult(NamedTuple):
    stage_id: str
    press_count: int
    onset_count: int
    expected_gap_ms: float
    min_lag_ms: float | None
    max_gap_deviation_ms: float | None
    gap_spread_ms: float | None
    failures: list[str]


def decode_mono_pcm(video: Path) -> array.array:
    """Decodes mono 48 kHz 16-bit PCM with PTS alignment from video."""
    probe = subprocess.run(
        ["ffprobe", "-v", "error", "-select_streams", "a:0",
         "-show_entries", "stream=codec_type", "-of", "csv=p=0", str(video)],
        capture_output=True, text=True,
    )
    if probe.returncode != 0 or not probe.stdout.strip():
        raise SystemExit(f"no audio stream found in {video}")
    proc = subprocess.run(
        ["ffmpeg", "-v", "error", "-i", str(video),
         "-af", "aresample=async=1:min_hard_comp=0.001:first_pts=0",
         "-ac", "1", "-ar", str(SAMPLE_RATE), "-f", "s16le", "-"],
        capture_output=True,
    )
    if proc.returncode != 0:
        detail = proc.stderr.decode("utf-8", errors="replace").strip()
        raise SystemExit(f"ffmpeg could not decode audio from {video}: {detail}")
    samples = array.array("h")
    samples.frombytes(proc.stdout)
    if sys.byteorder == "big":
        samples.byteswap()
    return samples


def read_selected_start_ms(meta_path: Path) -> float:
    try:
        meta = json.loads(meta_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise SystemExit(f"could not read metadata {meta_path}: {exc}")
    boundaries = meta.get("boundaries")
    if not isinstance(boundaries, dict) or "selectedStartEpochSeconds" not in boundaries:
        raise SystemExit(f"metadata {meta_path} has no boundaries.selectedStartEpochSeconds")
    start_s = float(boundaries["selectedStartEpochSeconds"])
    if not math.isfinite(start_s):
        raise SystemExit(f"metadata {meta_path} has non-finite selectedStartEpochSeconds")
    return start_s * MILLIS_PER_SECOND


def load_stages(events_path: Path, selected_start_ms: float) -> list[Stage]:
    """Reads marked stages and their ATTACK_KEY press timestamps from an MMC events.jsonl file."""
    stages: list[Stage] = []
    open_stage: dict | None = None
    last_time_s = 0.0
    try:
        lines = events_path.read_text(encoding="utf-8").splitlines()
    except OSError as exc:
        raise SystemExit(f"could not read event log {events_path}: {exc}")
    for line_no, raw_line in enumerate(lines, 1):
        if not raw_line.strip():
            continue
        try:
            ev = json.loads(raw_line)
        except json.JSONDecodeError as exc:
            raise SystemExit(f"malformed JSON at {events_path}:{line_no}: {exc}")
        tm = ev.get("time_millis")
        if tm is None:
            continue
        t_s = (float(tm) - selected_start_ms) / MILLIS_PER_SECOND
        last_time_s = t_s
        kind = ev.get("event")
        if kind == "stage_start":
            if open_stage is not None:
                stages.append(Stage(
                    open_stage["id"], open_stage["start_s"], t_s, open_stage["presses"]
                ))
            open_stage = {"id": str(ev["stage_id"]), "start_s": t_s, "presses": []}
        elif kind == "stage_end":
            if open_stage is not None and open_stage["id"] == str(ev.get("stage_id")):
                stages.append(Stage(
                    open_stage["id"], open_stage["start_s"], t_s, open_stage["presses"]
                ))
                open_stage = None
        elif kind == "tick" and open_stage is not None:
            pressed = ev.get("press")
            if isinstance(pressed, list) and ATTACK_KEY in pressed:
                st = ev.get("server_tick")
                open_stage["presses"].append(Press(t_s, int(st) if st is not None else None))
    if open_stage is not None:
        stages.append(Stage(
            open_stage["id"], open_stage["start_s"], last_time_s, open_stage["presses"]
        ))
    return stages


def nominal_input_spacing_ms(presses: list[Press]) -> float | None:
    """Nominal spacing in ms when presses are regularly spaced, else None."""
    if len(presses) < MIN_STAGE_INPUTS:
        return None
    gaps_ms = [(presses[i].time_s - presses[i - 1].time_s) * MILLIS_PER_SECOND
               for i in range(1, len(presses))]
    mean_ms = (presses[-1].time_s - presses[0].time_s) * MILLIS_PER_SECOND / (len(presses) - 1)
    if mean_ms <= 0.0:
        return None
    if all(p.server_tick is not None for p in presses):
        tick_gaps = [presses[i].server_tick - presses[i - 1].server_tick
                     for i in range(1, len(presses))]
        if len(set(tick_gaps)) == 1 and tick_gaps[0] > 0:
            nominal_ms = tick_gaps[0] * SERVER_TICK_MS
        else:
            nominal_ms = mean_ms
    else:
        nominal_ms = mean_ms
    if any(abs(g - nominal_ms) > INPUT_REGULARITY_TOLERANCE_MS for g in gaps_ms):
        return None
    return nominal_ms


def detect_onsets(samples: array.array, start_s: float, end_s: float) -> list[float]:
    """Detects sharp transient hit-sound onsets in [start_s, end_s], returning timestamps in seconds."""
    hop = int(SAMPLE_RATE * HOP_MS / MILLIS_PER_SECOND)
    win = int(SAMPLE_RATE * WINDOW_MS / MILLIS_PER_SECOND)
    pre_start = int(PRE_WINDOW_START_MS / HOP_MS)
    pre_end = int(PRE_WINDOW_END_MS / HOP_MS)
    refine_back = int(SAMPLE_RATE * REFINE_LOOKBACK_MS / MILLIS_PER_SECOND)
    i0 = max(0, int(start_s * SAMPLE_RATE))
    i1 = min(len(samples), int(end_s * SAMPLE_RATE))
    frames: list[tuple[int, float, float]] = []
    for i in range(i0, max(i0, i1 - win), hop):
        seg = samples[i:i + win]
        pk = max(abs(x) for x in seg) / INT16_FULL_SCALE
        dm = max(abs(seg[j] - seg[j - 1]) for j in range(1, len(seg))) / INT16_FULL_SCALE
        frames.append((i, pk, dm))
    if len(frames) <= pre_start:
        return []
    pks_sorted = sorted(f[1] for f in frames)
    dms_sorted = sorted(f[2] for f in frames)
    q_idx = min(len(frames) - 1, int(len(frames) * REF_QUANTILE))
    pk_thresh = max(MIN_PEAK, pks_sorted[q_idx] * REL_PEAK_FRACTION)
    dm_thresh = max(MIN_DMAX, dms_sorted[q_idx] * REL_DMAX_FRACTION)

    onsets: list[float] = []
    last_t = -1.0
    for idx in range(pre_start, len(frames)):
        i, pk, dm = frames[idx]
        if pk < pk_thresh or dm < dm_thresh:
            continue
        prev_dm = max(frames[m][2] for m in range(idx - pre_start, idx - pre_end))
        if prev_dm >= dm * QUIET_PRE_RATIO:
            continue
        exact = i / SAMPLE_RATE
        s0 = max(1, i - refine_back)
        s1 = min(len(samples), i + win)
        dm_ref = dm_thresh * REFINE_THRESHOLD_RATIO
        pk_ref = pk_thresh * REFINE_THRESHOLD_RATIO
        for si in range(s0, s1):
            if (abs(samples[si] - samples[si - 1]) / INT16_FULL_SCALE >= dm_ref
                    or abs(samples[si]) / INT16_FULL_SCALE >= pk_ref):
                exact = si / SAMPLE_RATE
                break
        if exact - last_t >= MIN_ONSET_GAP_MS / MILLIS_PER_SECOND:
            onsets.append(exact)
            last_t = exact
    return onsets


def _estimate_ref_lag_s(onsets: list[float], press_times: list[float]) -> float:
    positive_lags: list[float] = []
    for onset in onsets:
        candidates = [onset - pt for pt in press_times if -MAX_EARLY_MS / MILLIS_PER_SECOND <= onset - pt <= MAX_REF_LAG_S]
        if candidates:
            positive_lags.append(min(candidates))
    if not positive_lags:
        return DEFAULT_HIT_LAG_S
    return max(0.0, min(MAX_REF_LAG_S, statistics.median(positive_lags)))


def _monotonic_match(onsets: list[float], press_times: list[float], ref_lag_s: float) -> list[tuple[float, float]]:
    """Order-preserving 1-to-1 match of m onsets to k >= m presses minimizing |onset - (press + ref_lag)|."""
    m = len(onsets)
    k = len(press_times)
    if m == k:
        return list(zip(onsets, press_times))
    inf = float("inf")
    dp = [[inf] * k for _ in range(m)]
    parent = [[-1] * k for _ in range(m)]
    for i in range(k - m + 1):
        dp[0][i] = abs(onsets[0] - (press_times[i] + ref_lag_s))
    for j in range(1, m):
        for i in range(j, k - m + j + 1):
            best_cost = inf
            best_prev = -1
            for prev in range(j - 1, i):
                if dp[j - 1][prev] < best_cost:
                    best_cost = dp[j - 1][prev]
                    best_prev = prev
            dp[j][i] = best_cost + abs(onsets[j] - (press_times[i] + ref_lag_s))
            parent[j][i] = best_prev
    end_i = min(range(m - 1, k), key=lambda i: dp[m - 1][i])
    indices = [0] * m
    cur = end_i
    for j in range(m - 1, -1, -1):
        indices[j] = cur
        cur = parent[j][cur]
    return [(onsets[j], press_times[indices[j]]) for j in range(m)]


def pair_onsets_to_presses(
    onsets: list[float], press_times: list[float], stride: int
) -> list[tuple[float, float]]:
    if not onsets or not press_times:
        return []
    ref_lag_s = _estimate_ref_lag_s(onsets, press_times)
    if stride == 2:
        even_subset = press_times[0::2]
        odd_subset = press_times[1::2]
        candidates = [sub for sub in (even_subset, odd_subset) if len(sub) >= len(onsets)]
        if candidates:
            matches = [_monotonic_match(onsets, sub, ref_lag_s) for sub in candidates]
            return min(matches, key=lambda pairs: sum(abs(a - (p + ref_lag_s)) for a, p in pairs))
    if len(onsets) <= len(press_times):
        return _monotonic_match(onsets, press_times, ref_lag_s)
    return [(onset, min(press_times, key=lambda pt: abs(onset - (pt + ref_lag_s)))) for onset in onsets]


def check_stage(samples: array.array, stage: Stage) -> StageResult | None:
    """Checks one stage; returns None if the stage does not have >= 4 regularly spaced attack inputs."""
    nominal_ms = nominal_input_spacing_ms(stage.presses)
    if nominal_ms is None:
        return None
    press_times = [p.time_s for p in stage.presses]
    win_start = max(stage.start_s, press_times[0] - PRE_SEARCH_S)
    win_end = min(
        stage.end_s + POST_SEARCH_S,
        press_times[-1] + max(nominal_ms / MILLIS_PER_SECOND, MIN_TAIL_SEARCH_S),
    )
    onsets = detect_onsets(samples, win_start, win_end)
    if len(onsets) < 2:
        return StageResult(stage.stage_id, len(press_times), len(onsets), nominal_ms, None, None, None, [])

    gaps_ms = [(onsets[i] - onsets[i - 1]) * MILLIS_PER_SECOND for i in range(1, len(onsets))]
    stride = 1
    if len(onsets) <= (len(press_times) + 1) // 2 and statistics.median(gaps_ms) >= STRIDE_TWO_RATIO * nominal_ms:
        stride = 2
    expected_gap_ms = nominal_ms * stride

    pairs = pair_onsets_to_presses(onsets, press_times, stride)
    lags_ms = [(onset - press) * MILLIS_PER_SECOND for onset, press in pairs]
    min_lag_ms = min(lags_ms)
    deviations_ms = [abs(gap - expected_gap_ms) for gap in gaps_ms]
    max_dev_ms = max(deviations_ms)
    spread_ms = max(gaps_ms) - min(gaps_ms)

    failures: list[str] = []
    early_hits = [(idx + 1, lag) for idx, lag in enumerate(lags_ms) if lag < -MAX_EARLY_MS]
    if early_hits:
        worst_idx, worst_lag = min(early_hits, key=lambda item: item[1])
        failures.append(
            f"early sound: hit #{worst_idx} started {worst_lag:+.1f} ms from its press "
            f"(limit {-MAX_EARLY_MS:+.1f} ms, {len(early_hits)} early hit(s))"
        )
    if max_dev_ms > MAX_GAP_DEVIATION_MS:
        worst_gap = max(gaps_ms, key=lambda g: abs(g - expected_gap_ms))
        failures.append(
            f"uneven gap: {worst_gap:.1f} ms vs expected {expected_gap_ms:.1f} ms "
            f"(deviation {max_dev_ms:.1f} ms, limit {MAX_GAP_DEVIATION_MS:.1f} ms)"
        )
    if spread_ms > MAX_GAP_SPREAD_MS:
        failures.append(
            f"gap spread: {spread_ms:.1f} ms ({min(gaps_ms):.1f} to {max(gaps_ms):.1f} ms, "
            f"limit {MAX_GAP_SPREAD_MS:.1f} ms)"
        )
    return StageResult(
        stage.stage_id, len(press_times), len(onsets), expected_gap_ms,
        min_lag_ms, max_dev_ms, spread_ms, failures,
    )


def resolve_sidecars(video: Path, events: Path | None, meta: Path | None) -> tuple[Path, Path]:
    meta_path = meta if meta is not None else video.with_suffix(".json")
    if events is not None:
        return events, meta_path
    if meta_path.is_file():
        try:
            loaded = json.loads(meta_path.read_text(encoding="utf-8"))
            named = loaded.get("events")
            if named and Path(named).is_file():
                return Path(named), meta_path
        except (OSError, json.JSONDecodeError):
            pass
    return video.with_suffix(".events.jsonl"), meta_path


def check_recording(video: Path, events: Path, meta: Path) -> list[StageResult]:
    selected_start_ms = read_selected_start_ms(meta)
    stages = load_stages(events, selected_start_ms)
    samples = decode_mono_pcm(video)
    results: list[StageResult] = []
    for stage in stages:
        result = check_stage(samples, stage)
        if result is not None:
            results.append(result)
    return results


def arguments(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Checks hit-sound onset timing and causality against attack inputs."
    )
    parser.add_argument("video", type=Path)
    parser.add_argument("events", type=Path, nargs="?")
    parser.add_argument("meta", type=Path, nargs="?")
    return parser.parse_args(argv)


def main(argv: list[str]) -> int:
    args = arguments(argv)
    events_path, meta_path = resolve_sidecars(args.video, args.events, args.meta)
    if not args.video.is_file():
        print(f"error: video not found: {args.video}", file=sys.stderr)
        return 2
    if not events_path.is_file():
        print(f"error: event log not found: {events_path}", file=sys.stderr)
        return 2
    if not meta_path.is_file():
        print(f"error: metadata not found: {meta_path}", file=sys.stderr)
        return 2

    results = check_recording(args.video, events_path, meta_path)
    failed = 0
    for result in results:
        if result.failures:
            failed += 1
            for reason in result.failures:
                print(f"FAIL {result.stage_id}: {reason}")
        elif result.onset_count < 2:
            print(f"SKIP {result.stage_id}: only {result.onset_count} onset(s) detected for {result.press_count} presses")
        else:
            print(
                f"PASS {result.stage_id}: {result.onset_count} onsets, expected gap {result.expected_gap_ms:.1f} ms, "
                f"min lag {result.min_lag_ms:+.1f} ms, max dev {result.max_gap_deviation_ms:.1f} ms, "
                f"spread {result.gap_spread_ms:.1f} ms"
            )
    print(f"{args.video}: checked {len(results)} stage(s), {failed} failed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
