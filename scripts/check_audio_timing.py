#!/usr/bin/env python3
"""Checks that hit-sound onsets in a raw recording match the spacing and causality of attack inputs.

usage: check_audio_timing.py [--stride STAGE=N[:PHASE] ...] VIDEO.mp4 [EVENTS.jsonl] [META.json]

For every marked stage with at least MIN_STAGE_INPUTS regularly spaced attack inputs (`key.mouse.left`
presses in the event log), decodes mono 48 kHz PCM from VIDEO.mp4 with PTS alignment, detects sharp
hit-sound onsets, and fails when:
  (a) the detected onset count differs from the stage's expected hit count,
  (b) a sound starts more than MAX_EARLY_MS before the input that caused it,
  (c) any consecutive onset gap differs from the expected input spacing by more than MAX_GAP_DEVIATION_MS, or
  (d) the spread (max - min) of consecutive onset gaps exceeds MAX_GAP_SPREAD_MS.

By default every attack press is expected to produce one hit sound (stride 1, phase 0). Pass
`--stride STAGE=2` for a stage where every second press starting at press 0 lands a hit (such as vanilla
invulnerability frames), or `--stride STAGE=2:1` when the audible hits start at press 1 (0 <= PHASE < N).

When EVENTS.jsonl or META.json is omitted, looks beside VIDEO.mp4 for `<stem>.events.jsonl` and
`<stem>.json` (using META.json's `events` path first when it exists). Exits 0 only when at least one
stage was evaluated and every checked stage passed, 1 when any stage failed or could not be evaluated
(or when no eligible stage was evaluated), and 2 on invalid arguments or malformed inputs.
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

EXIT_PASS = 0
EXIT_FAIL = 1
EXIT_INPUT_ERROR = 2

STATUS_PASS = "PASS"
STATUS_FAIL = "FAIL"
STATUS_NOT_EVALUATED = "NOT EVALUATED"

SAMPLE_RATE = 48_000
INT16_FULL_SCALE = 32768.0
MILLIS_PER_SECOND = 1000.0
SERVER_TICK_MS = 50.0

ATTACK_KEY = "key.mouse.left"
MIN_STAGE_INPUTS = 4
MIN_EVALUABLE_HITS = 2
DEFAULT_STRIDE = 1
DEFAULT_PHASE = 0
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
QUIET_PRE_RATIO = 0.45
# Round 11 real hits reached prev_pk/pk <= 0.054 when unblocked and <= 0.454 when bunched on top of a
# previous hurt groan, whereas internal steps inside sustained hit tails measured 0.969 to 1.122.
QUIET_PRE_PEAK_RATIO = 0.70
REFINE_THRESHOLD_RATIO = 0.45
# Round 11's tightest bunched hit pairs were 46.3 ms (thorns-on) and 71.0 ms (cooldown-on).
MIN_ONSET_GAP_MS = 45.0

# Search margins around a stage's attack presses (round 11 jumps reached 136 ms early).
PRE_SEARCH_S = 0.150
POST_SEARCH_S = 0.150
MIN_TAIL_SEARCH_S = 0.250
# Unblocked 30 fps hit sound lag in round 11 was 62 to 101 ms after the press.
DEFAULT_HIT_LAG_S = 0.080
MAX_REF_LAG_S = 0.150


class InputError(Exception):
    """Raised when CLI arguments, metadata, event logs or media inputs are missing or malformed."""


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
    status: str
    press_count: int
    expected_hit_count: int
    onset_count: int
    expected_gap_ms: float
    min_lag_ms: float | None
    max_gap_deviation_ms: float | None
    gap_spread_ms: float | None
    failures: list[str]
    reason: str | None = None


class StrideSpec(NamedTuple):
    stride: int = DEFAULT_STRIDE
    phase: int = DEFAULT_PHASE


DEFAULT_STRIDE_SPEC = StrideSpec(DEFAULT_STRIDE, DEFAULT_PHASE)


def format_stride_spec(spec: StrideSpec) -> str:
    return f"{spec.stride}" if spec.phase == DEFAULT_PHASE else f"{spec.stride}:{spec.phase}"


def expected_hit_count(press_count: int, stride: int, phase: int = DEFAULT_PHASE) -> int:
    """Expected audible hit count when every stride-th press starting at `phase` lands."""
    if press_count <= phase:
        return 0
    return (press_count - phase + stride - 1) // stride


def parse_strides(raw_strides: list[str]) -> dict[str, StrideSpec]:
    """Parses repeatable `--stride STAGE=N[:PHASE]` specs into a stage-id to StrideSpec mapping."""
    strides: dict[str, StrideSpec] = {}
    for spec in raw_strides:
        if "=" not in spec:
            raise InputError(f"invalid --stride value {spec!r}: expected STAGE=N[:PHASE]")
        stage_id, raw_value = spec.split("=", 1)
        stage_id = stage_id.strip()
        raw_value = raw_value.strip()
        if not stage_id:
            raise InputError(f"invalid --stride value {spec!r}: stage id is empty")
        parts = raw_value.split(":")
        if len(parts) > 2:
            raise InputError(f"invalid --stride value {spec!r}: expected STAGE=N[:PHASE]")
        raw_n = parts[0].strip()
        try:
            stride = int(raw_n)
        except ValueError as exc:
            raise InputError(f"invalid --stride value {spec!r}: stride must be a positive integer") from exc
        if stride < 1:
            raise InputError(f"invalid --stride value {spec!r}: stride must be >= 1")
        if len(parts) == 2:
            raw_phase = parts[1].strip()
            try:
                phase = int(raw_phase)
            except ValueError as exc:
                raise InputError(f"invalid --stride value {spec!r}: phase must be an integer") from exc
            if phase < 0 or phase >= stride:
                raise InputError(
                    f"invalid --stride value {spec!r}: phase must satisfy 0 <= phase < stride ({stride})"
                )
        else:
            phase = DEFAULT_PHASE
        parsed = StrideSpec(stride, phase)
        if stage_id in strides and strides[stage_id] != parsed:
            raise InputError(
                f"conflicting --stride values for {stage_id}: "
                f"{format_stride_spec(strides[stage_id])} and {format_stride_spec(parsed)}"
            )
        strides[stage_id] = parsed
    return strides


def _require_finite_number(value: object, label: str) -> float:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise InputError(f"{label} must be a finite number, got {value!r}")
    num = float(value)
    if not math.isfinite(num):
        raise InputError(f"{label} must be a finite number, got {value!r}")
    return num


def _require_int(value: object, label: str) -> int:
    if isinstance(value, bool) or not isinstance(value, int):
        raise InputError(f"{label} must be an integer, got {value!r}")
    return value


def decode_mono_pcm(video: Path) -> array.array:
    """Decodes mono 48 kHz 16-bit PCM with PTS alignment from video."""
    try:
        probe = subprocess.run(
            ["ffprobe", "-v", "error", "-select_streams", "a:0",
             "-show_entries", "stream=codec_type", "-of", "csv=p=0", str(video)],
            capture_output=True, text=True,
        )
    except OSError as exc:
        raise InputError(f"could not run ffprobe on {video}: {exc}") from exc
    if probe.returncode != 0 or not probe.stdout.strip():
        raise InputError(f"no audio stream found in {video}")
    try:
        proc = subprocess.run(
            ["ffmpeg", "-v", "error", "-i", str(video),
             "-af", "aresample=async=1:min_hard_comp=0.001:first_pts=0",
             "-ac", "1", "-ar", str(SAMPLE_RATE), "-f", "s16le", "-"],
            capture_output=True,
        )
    except OSError as exc:
        raise InputError(f"could not run ffmpeg on {video}: {exc}") from exc
    if proc.returncode != 0:
        detail = proc.stderr.decode("utf-8", errors="replace").strip()
        raise InputError(f"ffmpeg could not decode audio from {video}: {detail}")
    samples = array.array("h")
    try:
        samples.frombytes(proc.stdout)
    except ValueError as exc:
        raise InputError(f"ffmpeg produced unaligned PCM data for {video}: {exc}") from exc
    if sys.byteorder == "big":
        samples.byteswap()
    return samples


def read_meta(meta_path: Path) -> dict:
    try:
        meta = json.loads(meta_path.read_text(encoding="utf-8"))
    except (OSError, UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise InputError(f"could not read metadata {meta_path}: {exc}") from exc
    if not isinstance(meta, dict):
        raise InputError(f"metadata {meta_path} must be a JSON object")
    return meta


def read_selected_start_ms(meta_path: Path, meta: dict | None = None) -> float:
    loaded = read_meta(meta_path) if meta is None else meta
    boundaries = loaded.get("boundaries")
    if not isinstance(boundaries, dict) or "selectedStartEpochSeconds" not in boundaries:
        raise InputError(f"metadata {meta_path} has no boundaries.selectedStartEpochSeconds")
    start_s = _require_finite_number(
        boundaries["selectedStartEpochSeconds"],
        f"{meta_path}: boundaries.selectedStartEpochSeconds",
    )
    return start_s * MILLIS_PER_SECOND


def load_stages(events_path: Path, selected_start_ms: float) -> list[Stage]:
    """Reads marked stages and their ATTACK_KEY press timestamps from an MMC events.jsonl file."""
    stages: list[Stage] = []
    open_stage: dict | None = None
    last_time_s = 0.0
    try:
        lines = events_path.read_text(encoding="utf-8").splitlines()
    except (OSError, UnicodeDecodeError) as exc:
        raise InputError(f"could not read event log {events_path}: {exc}") from exc
    for line_no, raw_line in enumerate(lines, 1):
        if not raw_line.strip():
            continue
        try:
            ev = json.loads(raw_line)
        except json.JSONDecodeError as exc:
            raise InputError(f"malformed JSON at {events_path}:{line_no}: {exc}") from exc
        if not isinstance(ev, dict):
            raise InputError(f"expected JSON object at {events_path}:{line_no}")
        tm = ev.get("time_millis")
        if tm is None:
            continue
        tm_val = _require_finite_number(tm, f"{events_path}:{line_no} time_millis")
        t_s = (tm_val - selected_start_ms) / MILLIS_PER_SECOND
        last_time_s = t_s
        kind = ev.get("event")
        if kind == "stage_start":
            stage_id = ev.get("stage_id")
            if not isinstance(stage_id, str) or not stage_id:
                raise InputError(f"missing or invalid stage_id at {events_path}:{line_no}")
            if open_stage is not None:
                stages.append(Stage(
                    open_stage["id"], open_stage["start_s"], t_s, open_stage["presses"]
                ))
            open_stage = {"id": stage_id, "start_s": t_s, "presses": []}
        elif kind == "stage_end":
            stage_id = ev.get("stage_id")
            if not isinstance(stage_id, str) or not stage_id:
                raise InputError(f"missing or invalid stage_id at {events_path}:{line_no}")
            if open_stage is not None and open_stage["id"] == stage_id:
                stages.append(Stage(
                    open_stage["id"], open_stage["start_s"], t_s, open_stage["presses"]
                ))
                open_stage = None
        elif kind == "tick" and open_stage is not None:
            pressed = ev.get("press")
            if pressed is not None and not isinstance(pressed, list):
                raise InputError(f"invalid press field at {events_path}:{line_no}: expected list")
            if isinstance(pressed, list) and ATTACK_KEY in pressed:
                st = ev.get("server_tick")
                server_tick = _require_int(st, f"{events_path}:{line_no} server_tick") if st is not None else None
                open_stage["presses"].append(Press(t_s, server_tick))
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


def _top_separated_peaks(
    frames: list[tuple[int, float, float]],
    value_idx: int,
    count: int,
    min_sep_frames: int,
    min_value: float,
) -> list[float]:
    """Selects up to `count` highest frame values separated by at least `min_sep_frames` hops."""
    ranked = sorted(range(len(frames)), key=lambda idx: frames[idx][value_idx], reverse=True)
    picked: list[float] = []
    picked_idxs: list[int] = []
    for idx in ranked:
        val = frames[idx][value_idx]
        if val < min_value:
            break
        if any(abs(idx - prev) < min_sep_frames for prev in picked_idxs):
            continue
        picked.append(val)
        picked_idxs.append(idx)
        if len(picked) >= count:
            break
    return picked


def _reference_level(top_peaks: list[float]) -> float:
    return statistics.median(top_peaks) if top_peaks else 0.0


def detect_onsets(
    samples: array.array, start_s: float, end_s: float, expected_hits: int
) -> list[float]:
    """Detects sharp transient hit-sound onsets in [start_s, end_s], returning timestamps in seconds."""
    hop = int(SAMPLE_RATE * HOP_MS / MILLIS_PER_SECOND)
    win = int(SAMPLE_RATE * WINDOW_MS / MILLIS_PER_SECOND)
    pre_start = int(PRE_WINDOW_START_MS / HOP_MS)
    pre_end = int(PRE_WINDOW_END_MS / HOP_MS)
    min_sep_frames = int(MIN_ONSET_GAP_MS / HOP_MS)
    refine_back = int(SAMPLE_RATE * REFINE_LOOKBACK_MS / MILLIS_PER_SECOND)

    # Start reading PRE_WINDOW_START_MS early so an onset right at start_s has a full quiet-pre window.
    padded_start_s = max(0.0, start_s - PRE_WINDOW_START_MS / MILLIS_PER_SECOND)
    i0 = max(0, int(padded_start_s * SAMPLE_RATE))
    i1 = min(len(samples), int(end_s * SAMPLE_RATE))
    frames: list[tuple[int, float, float]] = []
    for i in range(i0, max(i0, i1 - win), hop):
        seg = samples[i:i + win]
        pk = max(abs(x) for x in seg) / INT16_FULL_SCALE
        dm = max(abs(seg[j] - seg[j - 1]) for j in range(1, len(seg))) / INT16_FULL_SCALE
        frames.append((i, pk, dm))
    if len(frames) <= pre_start:
        return []

    cand_frames = [f for f in frames if f[0] / SAMPLE_RATE >= start_s]
    ref_count = max(1, expected_hits)
    top_pks = _top_separated_peaks(cand_frames, 1, ref_count, min_sep_frames, MIN_PEAK)
    top_dms = _top_separated_peaks(cand_frames, 2, ref_count, min_sep_frames, MIN_DMAX)
    pk_thresh = max(MIN_PEAK, _reference_level(top_pks) * REL_PEAK_FRACTION)
    dm_thresh = max(MIN_DMAX, _reference_level(top_dms) * REL_DMAX_FRACTION)

    onsets: list[float] = []
    last_t = -1.0
    for idx in range(pre_start, len(frames)):
        i, pk, dm = frames[idx]
        if i / SAMPLE_RATE < start_s:
            continue
        if pk < pk_thresh or dm < dm_thresh:
            continue
        prev_pk = max(frames[m][1] for m in range(idx - pre_start, idx - pre_end))
        if prev_pk >= pk * QUIET_PRE_PEAK_RATIO:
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
        if exact >= start_s and exact - last_t >= MIN_ONSET_GAP_MS / MILLIS_PER_SECOND:
            onsets.append(exact)
            last_t = exact
    return onsets


def _estimate_ref_lag_s(onsets: list[float], press_times: list[float]) -> float:
    positive_lags: list[float] = []
    for onset in onsets:
        candidates = [
            onset - pt for pt in press_times
            if -MAX_EARLY_MS / MILLIS_PER_SECOND <= onset - pt <= MAX_REF_LAG_S
        ]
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
    onsets: list[float], press_times: list[float], stride: int, phase: int = DEFAULT_PHASE
) -> list[tuple[float, float]]:
    expected_presses = press_times[phase::stride]
    if not onsets or not expected_presses:
        return []
    ref_lag_s = _estimate_ref_lag_s(onsets, expected_presses)
    if len(onsets) <= len(expected_presses):
        return _monotonic_match(onsets, expected_presses, ref_lag_s)
    return [(onset, min(expected_presses, key=lambda pt: abs(onset - (pt + ref_lag_s)))) for onset in onsets]


def check_stage(
    samples: array.array,
    stage: Stage,
    stride: int = DEFAULT_STRIDE,
    phase: int = DEFAULT_PHASE,
    prev_stage_end_s: float = 0.0,
) -> StageResult | None:
    """Checks one stage; returns None if the stage does not have >= 4 regularly spaced attack inputs."""
    nominal_ms = nominal_input_spacing_ms(stage.presses)
    if nominal_ms is None:
        return None
    press_times = [p.time_s for p in stage.presses]
    exp_hits = expected_hit_count(len(press_times), stride, phase)
    expected_gap_ms = nominal_ms * stride
    stride_desc = f"stride {stride}" if phase == DEFAULT_PHASE else f"stride {stride} phase {phase}"
    if exp_hits < MIN_EVALUABLE_HITS:
        return StageResult(
            stage.stage_id, STATUS_NOT_EVALUATED, len(press_times), exp_hits, 0,
            expected_gap_ms, None, None, None, [],
            reason=(
                f"expected {exp_hits} hit(s) for {len(press_times)} presses with {stride_desc}; "
                f"need at least {MIN_EVALUABLE_HITS} to check spacing"
            ),
        )

    # Search before the first press regardless of stage.start_s (bounded by the previous checked stage's
    # end) so an early Hit 1 is not clipped when stage_start sits just milliseconds before press 0.
    win_start = max(0.0, prev_stage_end_s, press_times[0] - PRE_SEARCH_S)
    win_end = min(
        stage.end_s + POST_SEARCH_S,
        press_times[-1] + max(nominal_ms / MILLIS_PER_SECOND, MIN_TAIL_SEARCH_S),
    )
    onsets = detect_onsets(samples, win_start, win_end, exp_hits)
    failures: list[str] = []
    if len(onsets) < exp_hits:
        video_duration_s = len(samples) / SAMPLE_RATE
        extra = ""
        if len(onsets) == 0 and (press_times[-1] < 0.0 or press_times[0] > video_duration_s):
            extra = f" (stage presses outside 0.0..{video_duration_s:.3f} s video duration)"
        failures.append(
            f"missing or merged hits: detected {len(onsets)} onset(s), expected {exp_hits} "
            f"({len(press_times)} presses, {stride_desc}){extra}"
        )
    elif len(onsets) > exp_hits:
        failures.append(
            f"extra hits: detected {len(onsets)} onset(s), expected {exp_hits} "
            f"({len(press_times)} presses, {stride_desc})"
        )

    min_lag_ms: float | None = None
    max_dev_ms: float | None = None
    spread_ms: float | None = None

    if onsets:
        pairs = pair_onsets_to_presses(onsets, press_times, stride, phase)
        lags_ms = [(onset - press) * MILLIS_PER_SECOND for onset, press in pairs]
        min_lag_ms = min(lags_ms)
        early_hits = [(idx + 1, lag) for idx, lag in enumerate(lags_ms) if lag < -MAX_EARLY_MS]
        if early_hits:
            worst_idx, worst_lag = min(early_hits, key=lambda item: item[1])
            failures.append(
                f"early sound: hit #{worst_idx} started {worst_lag:+.1f} ms from its press "
                f"(limit {-MAX_EARLY_MS:+.1f} ms, {len(early_hits)} early hit(s))"
            )

    if len(onsets) >= 2:
        gaps_ms = [(onsets[i] - onsets[i - 1]) * MILLIS_PER_SECOND for i in range(1, len(onsets))]
        deviations_ms = [abs(gap - expected_gap_ms) for gap in gaps_ms]
        max_dev_ms = max(deviations_ms)
        spread_ms = max(gaps_ms) - min(gaps_ms)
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

    status = STATUS_FAIL if failures else STATUS_PASS
    return StageResult(
        stage.stage_id, status, len(press_times), exp_hits, len(onsets),
        expected_gap_ms, min_lag_ms, max_dev_ms, spread_ms, failures,
    )


def resolve_sidecars(
    video: Path, events: Path | None, meta: Path | None
) -> tuple[Path, Path, dict]:
    if not video.is_file():
        raise InputError(f"video not found: {video}")
    meta_path = meta if meta is not None else video.with_suffix(".json")
    if not meta_path.is_file():
        raise InputError(f"metadata not found: {meta_path}")
    loaded_meta = read_meta(meta_path)
    if events is not None:
        events_path = events
    else:
        named = loaded_meta.get("events")
        if named is not None and not isinstance(named, str):
            raise InputError(f"metadata {meta_path} has non-string events path: {named!r}")
        if isinstance(named, str) and named and Path(named).is_file():
            events_path = Path(named)
        else:
            events_path = video.with_suffix(".events.jsonl")
    if not events_path.is_file():
        raise InputError(f"event log not found: {events_path}")
    return events_path, meta_path, loaded_meta


def stage_bounds_next(samples: array.array, stage: Stage) -> bool:
    """Whether a stage's end limits the next stage's pre-search.

    A stage with presses, or with sound before its last PRE_SEARCH_S, may leave a sound just
    before the next stage's first press, so its end bounds that search. A press-free stage that is
    silent until then does not: a sound in its last PRE_SEARCH_S can only be the next stage's
    early hit.
    """
    if stage.presses:
        return True
    start = max(0, int(stage.start_s * SAMPLE_RATE))
    end = min(len(samples), int((stage.end_s - PRE_SEARCH_S) * SAMPLE_RATE))
    peak = max((abs(x) for x in samples[start:end]), default=0)
    return peak / INT16_FULL_SCALE >= MIN_PEAK


def check_recording(
    video: Path,
    events: Path,
    meta: Path,
    strides: dict[str, StrideSpec] | None = None,
    loaded_meta: dict | None = None,
) -> list[StageResult]:
    stride_map = strides or {}
    selected_start_ms = read_selected_start_ms(meta, loaded_meta)
    stages = load_stages(events, selected_start_ms)
    samples = decode_mono_pcm(video)
    results: list[StageResult] = []
    checked_ids: set[str] = set()
    prev_end_s = 0.0
    for stage in stages:
        spec = stride_map.get(stage.stage_id, DEFAULT_STRIDE_SPEC)
        result = check_stage(
            samples, stage, stride=spec.stride, phase=spec.phase, prev_stage_end_s=prev_end_s
        )
        if result is not None:
            results.append(result)
            checked_ids.add(stage.stage_id)
        # An unchecked stage can still leave a sound inside the next stage's pre-search.
        if result is not None or stage_bounds_next(samples, stage):
            prev_end_s = max(prev_end_s, stage.end_s)
    for stage_id, spec in stride_map.items():
        if stage_id not in checked_ids:
            results.append(StageResult(
                stage_id, STATUS_NOT_EVALUATED, 0, 0, 0, 0.0, None, None, None, [],
                reason=(
                    f"requested by --stride {stage_id}={format_stride_spec(spec)}, "
                    f"but stage was not found or lacked at least {MIN_STAGE_INPUTS} regularly spaced presses"
                ),
            ))
    return results


def arguments(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Checks hit-sound onset timing and causality against attack inputs."
    )
    parser.add_argument(
        "--stride",
        action="append",
        default=[],
        metavar="STAGE=N[:PHASE]",
        help=(
            "Expected attack-press stride and optional 0-based starting phase for STAGE "
            "(default 1:0; pass STAGE=2 for vanilla i-frames starting at press 0, or STAGE=2:1 for press 1)."
        ),
    )
    parser.add_argument("video", type=Path)
    parser.add_argument("events", type=Path, nargs="?")
    parser.add_argument("meta", type=Path, nargs="?")
    return parser.parse_args(argv)


def main(argv: list[str]) -> int:
    args = arguments(argv)
    try:
        strides = parse_strides(args.stride)
        events_path, meta_path, loaded_meta = resolve_sidecars(args.video, args.events, args.meta)
        results = check_recording(args.video, events_path, meta_path, strides=strides, loaded_meta=loaded_meta)
    except InputError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return EXIT_INPUT_ERROR

    evaluated = 0
    failed = 0
    not_evaluated = 0
    for result in results:
        if result.status == STATUS_FAIL:
            evaluated += 1
            failed += 1
            for reason in result.failures:
                print(f"FAIL {result.stage_id}: {reason}")
        elif result.status == STATUS_NOT_EVALUATED:
            not_evaluated += 1
            print(f"NOT EVALUATED {result.stage_id}: {result.reason}")
        else:
            evaluated += 1
            print(
                f"PASS {result.stage_id}: {result.onset_count}/{result.expected_hit_count} onsets, "
                f"expected gap {result.expected_gap_ms:.1f} ms, "
                f"min lag {result.min_lag_ms:+.1f} ms, max dev {result.max_gap_deviation_ms:.1f} ms, "
                f"spread {result.gap_spread_ms:.1f} ms"
            )
    if evaluated == 0 and not_evaluated == 0:
        print(
            f"NOT EVALUATED: no marked stage with at least {MIN_STAGE_INPUTS} "
            f"regularly spaced {ATTACK_KEY} presses"
        )
        print(f"{args.video}: checked 0 stage(s), 0 failed, 0 not evaluated")
        return EXIT_FAIL
    print(f"{args.video}: checked {evaluated} stage(s), {failed} failed, {not_evaluated} not evaluated")
    return EXIT_PASS if (evaluated > 0 and failed == 0 and not_evaluated == 0) else EXIT_FAIL


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
