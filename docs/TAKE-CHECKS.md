# Take checks

`tools/take-checks/take_checks.py` rejects a take before the recorder keeps it. The helper fixes the scenario and records another take when any check prints `FAIL`.

```shell
python3 tools/take-checks/take_checks.py \
  --ticks samples.csv \
  --events events.jsonl \
  --config tools/take-checks/take-checks.toml
```

The checker prints one `PASS`, `FAIL` or `NOT EVALUATED` line for every check, followed by the `NOT EVALUATED` list and its reasons. Exit 0 means no check failed. Exit 1 means at least one check failed. Exit 2 means the inputs or config are invalid.

A check with missing data never passes. The event file's `manifest` declares which streams exist. A declared but empty stream also produces `NOT EVALUATED` when the check needs samples, such as HUD rectangles or frame events. A declared stream with no relevant event can pass: a take with no `failure` events passes P2, and a take with no `goal_reached` events passes P3.

`--ticks` is optional. Without it, the checks that read tick samples print `NOT EVALUATED`: P1, P4, P5, C4, M5, M1, M2, M3, Path and N3. B4 and B5 read their event evidence first. A harm event still passes B4, and a retry or repeated landings still fail B5. B4 with no harm event and B5 with no retry or repeated landing print `NOT EVALUATED`, because a health drop or a final fall needs samples. The other checks run from the event file alone. Use this for an event file that has no per-tick position, velocity or health, such as MMC's `events.jsonl`.

## Configuration

Every threshold lives in `tools/take-checks/take-checks.toml`. Each check has one entry with `value`, `unit` and `note`. Checks with two thresholds keep both in that entry, such as C4's `value` in degrees and `follow_s` in seconds. Changing a threshold is a one-line edit. Rule checks use `value = 1` and `unit = "rule"` because they have no numeric threshold. Missing or misspelled secondary keys, a check entry that is not a table, non-finite numbers and missing numeric event fields exit 2. M2's `value` (the hazard range) must be at least its `clearance_blocks`, otherwise a hazard inside the clearance could fall outside the range, so the config exits 2.

P1, P2 and P3 use 0.5 s. Thomas approved that trial on 26 Nov 2026. The other plan values remain 5 s, 30 degrees, 1 block and a 1.5 path-length ratio.

## Event file

The event file is JSON lines. Each line has `tick`, `seconds` and `type`. `tick` matches the per-tick file's tick. `seconds` is relative to the take's start. Additional fields depend on the type.

The first event is a `manifest` with `streams`, the names of the event streams the recorder actually wrote. It may also have `role` (`before` or `after`), `take_id` and `pair_id`. Event-dependent checks return `NOT EVALUATED` when their streams are absent from the manifest.

```jsonl
{"type":"manifest","tick":0,"seconds":0.0,"streams":["stage_start","stage_end","chat","command_typed","command_sent","block_change","hud","marker","goal_reached","failure","inventory","screen_step","setting_change","action_intent","action","damage","retry","landing","death","stall","wrong_result","work_plan","frame","audio"],"take_id":"example"}
{"type":"stage_start","tick":0,"seconds":0.0,"stage_id":"portal"}
{"type":"chat","tick":0,"seconds":0.1,"text":"Building the portal"}
{"type":"command_typed","tick":1,"seconds":0.25,"command_id":"c1","text":"/"}
{"type":"command_typed","tick":2,"seconds":0.5,"command_id":"c1","text":"/x"}
{"type":"command_sent","tick":2,"seconds":0.5,"command_id":"c1","command":"/x","source":"hud"}
{"type":"hud","tick":2,"seconds":0.5,"element":"command","rect":[0,0,100,20],"screen":[0,0,640,360],"text":"/x","scale":3,"truncated":false,"values":{}}
{"type":"marker","tick":8,"seconds":2.0,"reason":"deliberate pause to show the frame","pause_s":1.0}
{"type":"goal_reached","tick":12,"seconds":3.0,"stage_id":"portal","reason":"portal lit"}
{"type":"stage_end","tick":13,"seconds":3.25,"stage_id":"portal"}
```

### Event types

| Type | Fields beyond `tick`, `seconds`, `type` | Used by |
| --- | --- | --- |
| `manifest` | `streams`, optional `role`, `take_id`, `pair_id` | Stream completeness, B4, B5 |
| `stage_start`, `stage_end` | `stage_id` | P1-P5, Path, Work size |
| `chat` | `text` | P1, P4, P5, I4, N3 |
| `command_typed` | `command_id`, growing `text` prefix | P1, I1 |
| `command_sent` | `command_id`, `command`, `source` (`chat` or `hud`), optional `target` | P1, P5, I1, I3, N3 |
| `block_change` | `stage_id`, `x`, `y`, `z`, `before`, `after`, `action` (`place` or `break`) | P4, P5, Work size |
| `hud` | `element`, `rect`, `screen`, `text`, `scale`, `truncated`, `values` | P4, P5, I4, H1-H5 |
| `marker` | `reason`, `pause_s` | P4, N3 |
| `goal_reached`, `failure` | `stage_id`, `reason` | P2, P3 |
| `inventory` | `stage_id`, `slots` or changed item fields | P4, P5 |
| `screen_step` | `sequence`, `step`, `phase` (`start` or `end`) | P6 |
| `setting_change` | `stage_id`, `setting`, `value` | I4 |
| `action_intent`, `action` | `action_id`, `stage_id`. The intent also has `target` | M5 |
| `damage` | `stage_id`, `amount`, `values` | H5, B4 |
| `retry` | `stage_id`, `reason` | B5 |
| `landing` | `stage_id`, `x`, `y`, `z` | B5 |
| `death`, `stall`, `wrong_result` | `stage_id`, `reason` | B4 |
| `movement_cause` | `stage_id`, `reason` | N3 |
| `work_plan` | `stage_id`, `lava` block coordinates, `required_blocks` | Work size |
| `planned_path` | `stage_id`, `length_blocks` or `points` (a list of `[x, y, z]` lists) | Path |
| `frame` | `capture_index`, `present_id` | M4 |
| `audio` | `peak_db` | S1 |
| `rule_check` | `rule` (`R1`, `R2`, `R4` or `R6`), `stage_id` (empty for an R6 verdict on drift outside every stage), `ok`, `text` when `ok` is false | R1, R2, R4, R6 |
| `setting_opt_out` | `scope` (`stage` or `take`), `stage_id` (a `stage` scope only), `setting`, `reason` | none; it lists the settings a film may change |
| `span` | `stage_id`, `start_millis`, and `time_millis` for the span's end. One line per caption of a film with no stage markers | R1, R2, R4, R6 (an ended stage occurrence), R3 (read by the flipbook, not this tool) |
| `hold_start`, `hold_end` | `ticks` | R3 (read by the flipbook, not this tool) |
| `caption` | `caption_id`, `text`, `stage_id` when the caption opens a marked stage | none; `scripts/trim_stages.py` reads it with the frame caption record |

Rectangles use `[x, y, width, height]`. A screen rectangle uses `[0, 0, width, height]`. HUD `values` is an object such as `{"health": 18}` so H5 can compare the value on the damage event's tick without parsing display text. An action target is `{"type":"block","x":1,"y":-60,"z":0}` or `{"type":"entity","entity_type":"minecraft:zombie"}`.

A marker is a deliberate pause, not a caption. Its `reason` is required, and P4 prints every marked pause in its verdict. Overlapping pause intervals count once.

### Recording mod mapping

The recording mod's `LevelTraceRecorder` already writes `samples.csv` with the columns this checker reads. Its header lists position, velocity, rotation and deltas, input keys, attack/use, sneaking, on-ground, fall distance, health, selected inventory, nearby blocks, fluid and crosshair target (`LevelTraceRecorder.java:31-91`). The recorder writes those values once per client tick (`LevelTraceRecorder.java:224-313`).

The checker accepts the recording mod's current event aliases:

| Recording mod event | Checker event |
| --- | --- |
| `event` | `type` |
| `time_millis` | `seconds`, relative to the first event |
| `start` | `stage_start`, with the trace label as `stage_id` |
| `finish` | `stage_end`, with the trace label as `stage_id` |

The recording mod's current events contain only those boundaries (`LevelTraceRecorder.java:316-355`). They carry no manifest, chat, typed commands, block changes, HUD samples or scenario markers, so the checks that need those streams print `NOT EVALUATED`.

### Per-tick input

The checker requires these columns from the recording mod:

- `tick` and one clock column: `seconds`, `time_seconds` or `time_millis`.
- `pos_x`, `pos_y`, `pos_z`, `vel_x`, `vel_y`, `vel_z`, `yaw`, `pitch`.
- `on_ground`, `sneaking`, `fall_distance`, `health`.
- `selected_slot`, `selected_item`, `selected_item_count`.
- `forward`, `back`, `left`, `right`, `jump`, `attack`, `use`.
- `below_block`, `feet_block`, `head_block`, `feet_fluid`.
- `hit_type`, `hit_block_x`, `hit_block_y`, `hit_block_z`, `hit_entity_type`, `target_block`.

`yaw_delta`, `pitch_delta`, `selected_item_damage`, `in_water`, `swimming` and `on_climbable` are optional. The checker computes missing rotation deltas and defaults the other optional values.

M2 and M3 need four additional columns from the recording mod's instrumentation step 2 or Baritone step 3:

| Column | Meaning |
| --- | --- |
| `drop_distance_blocks` | Measured distance from the feet to the nearest drop, or `inf` when no drop exists |
| `lava_distance_blocks` | Measured distance from the feet to lava, or `inf` when no lava exists |
| `void_distance_blocks` | Measured distance from the feet to the void, or `inf` when the dimension has no void |
| `drop_adjacent` | `1` or `0`, whether a drop is adjacent to the player |

A blank hazard cell means the scan is missing, so M2 or M3 returns `NOT EVALUATED`. Every other number in the tick file must be finite. A hazard distance also accepts `inf` and rejects `-inf` and `nan`. The checker does not infer solidity or danger from block names. The client instrumentation must measure the hazard against the loaded world.

The Baritone harness currently logs chat, console output, take durations and audio peaks, but has no per-tick sample (`record.py:230-317`). Its later client sample should write the same column names. It can use `seconds` directly, or `time_millis` with the event file's clock. The event adapter should turn the harness's chat and console lines into `chat`, `command_typed`, `command_sent`, `failure` and `goal_reached` events.

MMC's stage helper prints `STAGE_START <epoch ms> <id>` and `STAGE_END <epoch ms> <id>` (`ClientGameTestStages.java:21-53`). Convert those lines to `stage_start` and `stage_end` events on the same clock as the samples. MMC's trace writes `beforePresentUs,afterPresentUs` rows (`ClientGameTestRecordingSession.java:206-220`). A later adapter can pair those presents with captured frame indices and emit the `frame` events M4 reads.

## Automatic requirements (a take that breaks one is rejected)

| Id | Requirement | Implementation and data |
| --- | --- | --- |
| P1 | First movement, command or chat line within 0.5 s of stage start | Implemented. Needs ticks, stage boundaries and the manifest's action streams. A chat or command event belongs to the stage named by its `stage_id`, or to the latest stage covering its time when it has none. |
| P2 | Stop within 0.5 s of a failure line | Implemented. Needs `failure` and a matched `stage_end` for every stage. `stage_id` selects the stage at a shared boundary. |
| P3 | Stop within 0.5 s of goal reached | Implemented. Needs `goal_reached` and a matched `stage_end` for every stage. `stage_id` selects the stage at a shared boundary. |
| P4 | No unmarked stretch over 5 s without visible change | Implemented. A change is a new HUD element state, chat line, inventory snapshot or block change whose before and after differ. A chat line that echoes a command is not a change, and a command sent later in the take does not turn an earlier chat line into an echo. Prints marked pauses. |
| P5 | First visible command effect within 1 s | Implemented. Compares `command_sent` with the next real visible change in the command's stage. A chat line that starts with `/` or repeats a command sent at or before that line's time is an echo and not an effect. An earlier failure stays a FAIL when a later command has an incomplete window. |
| P6 | Each craft, anvil or place step stays visible for at least 0.5 s | Implemented. Needs paired, well-formed `screen_step` events. An earlier short step stays a FAIL when a later step is still open. |
| I1 | Every command grows one visible character per tick | Implemented. Needs `command_typed` and `command_sent`. Typing must finish by the send tick. |
| I3 | Stop, release and cancel commands use the HUD | Implemented. Needs `command_sent.source`. Leading `/`, `#` and `.` are stripped before matching stop words. |
| I4 | Every setting change has a same-tick on-screen line | Implemented. Needs `setting_change` with `setting` and `value`, plus HUD or chat. A shown HUD value must match `setting_change.value`. A change without `value` is NOT EVALUATED. |
| C4 | No turn over 30 degrees followed by 1 s without activity | Implemented from tick rotation, movement, actions and crosshair target. A follow window past the last tick sample is NOT EVALUATED, even when a later event extends the take. |
| M5 | Crosshair holds the intended target at intent and action | Implemented. Needs `action_intent`, `action` and crosshair samples. Missing or duplicate action ids and incomplete targets are NOT EVALUATED. |
| M1 | No rotation or speed sign flip within 3 ticks | Implemented from tick deltas. The config deadband ignores small deltas, each stage is checked separately, and speed loss while airborne is not a reversal. A sample on a boundary shared by two stages counts in both. The first sample of a stage is skipped because its delta starts before the stage, so a turn that begins right after a shared boundary is kept. |
| M2 | Moving feet keep more than 1 block clearance from nearby hazards | Implemented. Needs the three measured hazard-distance columns from step 2/3. Only hazards within the config `value` range count, so the config rejects a range below `clearance_blocks`. |
| M3 | Sneaking matches an adjacent drop on every tick | Implemented. Needs `drop_adjacent` from step 2/3. |
| Path | Path length stays within 1.5 times the optimum | Implemented. Uses `planned_path` when the stage has one. Without a `planned_path` stream in the manifest it falls back to the straight-line distance, which is only a fair optimum for a stage with a clear route. A stage that detours around an obstacle or returns to its start needs planner data. When the manifest declares `planned_path`, a moving stage without a plan is NOT EVALUATED. An earlier failing stage stays a FAIL when a later stage is incomplete. |
| Work size | Scaffold stays within 2 blocks of lava and adds no more blocks than needed | Implemented. Needs `work_plan.required_blocks` and `place` or `break` on every `block_change`. |
| N3 | Movement has input or an explanation within 1 tick | Implemented. A movement key within the configured window explains delayed motion. Command, intent and `movement_cause` events explain other motion. Pause markers, chat and attack or use do not. Emit `movement_cause` for airborne or decelerating motion that lasts beyond the window. |
| H1 | Every HUD rectangle stays inside the screen | Implemented. Needs `hud` rectangles with finite coordinates and non-negative sizes, otherwise exit 2. |
| H2 | HUD text wraps instead of truncating | Implemented. Needs a boolean `hud.truncated` on every sample. |
| H3 | Same-tick HUD rectangles do not overlap | Implemented. Needs `hud` rectangles. |
| H4 | All HUD samples use one GUI scale | Implemented. Needs `hud.scale`. |
| H5 | HUD values change on the damage event's tick | Implemented. Needs non-empty `damage.values` and HUD samples with `values`. |
| B1 | Before and after takes start from the same blocks | Not implemented. Needs paired start snapshots and a pair runner from step 3. |
| B6 | Before and after takes use the same position and command | Not implemented. Needs paired start positions and commands from step 3. |
| B3 | Before and after takes have different visible outcomes | Not implemented. Needs paired outcomes from step 3. |
| B4 | Before take shows harm | Implemented for one take. Needs `role = "before"` and harm events or a health drop. |
| B5 | After take has no retries, repeated landings or final fall | Implemented for one take. Needs `role = "after"` and retry/landing streams. A retry or repeated landings fail without ticks. A pass needs ticks. Each stage's last tick is checked, treading water is not a final fall, and repeated landings are counted by block coordinates. |
| M4 | No dropped or repeated frames | Implemented. Needs contiguous `frame.capture_index` and unique consecutive `present_id` values. |
| S1 | Film has game audio | Implemented. Needs `audio.peak_db`. The loudest sample below -50 dB fails. NaN, null and non-numeric peaks are invalid input. |
| S2 | Audio has no level jump at a cut | Not implemented. Needs per-cut discontinuity measurements from Baritone step 3. |
| R1 | Every scripted press reaches the server on its planned tick | Implemented from the harness's `rule_check` lines (`StageChecks` in MMC judges it at each stage's end marker). A stage that ended with no R1 line fails it. A stage id that occurs N times needs N verdicts for the rule, and the failure names the first occurrence without one. A marked stage with a start and no end marker fails the rule. A film with no stage markers has one `span` line per caption, and each counts as an ended stage occurrence. |
| R2 | A stage's end marker is not written before its work is done | Implemented from `rule_check` lines, as R1. The film's coverage of each stage (a marked stage, else a `span` line, else a caption span inferred from the ticks) and its tail after the cut is checked by `scripts/flipbook.py`, which fails a stage whose end plus its tail lies beyond the video's last frame, and by `scripts/trim_stages.py`, which measures the end of the video stream and not the container. |
| R4 | A caption changes only as its stage starts | Implemented from `rule_check` lines, as R1. |
| R6 | Every client setting of the film profile stays at its profile value, unless the film opted out of it | Implemented from `rule_check` lines, as R1. A verdict with an empty `stage_id` is drift outside every stage and fails the rule. |

## Audio timing checks

Before the capture-clock handshake, the sound executor advances loopback sound by elapsed real time before starting a source and on each presentation, then discards those samples. Finite sounds can finish before capture without entering the recording. During capture, the client timer, picture and sound advance by one fixed interval per presented frame. At 30 fps each picture owns 1600 stereo sample frames at 48 kHz. Other rates distribute fractional sample counts across frames without accumulating rounding error. The sound executor renders after its queued source updates, and the client waits for that render before capturing the picture. A render stall increases take wall time without adding output frames or advancing the mix.

- **Recorder telemetry (`RecordClientGameTestTask`).** Game-capture takes fail if `gameSoundMaxRenderBatchMs` exceeds one frame's sample count at `gameSoundFramesPerSecond`, if frame-clock evidence is missing or invalid, or if `gameSoundDroppedFrames` is positive. Game capture waits for video writer backpressure and fails if queue space remains unavailable for 10 s. A full GPU readback queue fails the capture. The recorder preserves live capture failures while waiting for audio after STOP. Boundary and event timestamps use the frame timeline, anchored at the capture's epoch start. Zero post-padding retains the final tick's picture and its audio interval. `gameCaptureClock` is `fixed-presented-frame`.
- **Recording audio against inputs (`scripts/check_audio_timing.py`).** Run `python3 scripts/check_audio_timing.py [--stride STAGE=N[:PHASE] ...] VIDEO.mp4 [EVENTS.jsonl] [META.json]` on a raw recording. For every marked stage with at least 4 regularly spaced `key.mouse.left` presses in `EVENTS.jsonl`, the script decodes mono 48 kHz PCM with PTS alignment, detects sharp hit-sound onsets and fails (exit 1) when the detected onset count differs from the expected hit count, when any onset starts more than 5 ms before its press, when any consecutive onset gap differs from the expected input spacing by more than 60 ms, or when the onset gap spread exceeds 80 ms. The checker derives expected spacing from the recorded press timestamps. A stage with at least 4 presses but irregular spacing produces `NOT EVALUATED` and exit 1. If metadata names an unavailable events file, pass the correct `EVENTS.jsonl` explicitly. Every press defaults to stride 1, phase 0. Pass `--stride STAGE=2` for stages where every second press starting at press 0 lands a hit (such as vanilla invulnerability frames), or `--stride STAGE=2:1` when hits start at press 1 (`0 <= PHASE < N`). The script never infers stride or phase from the audio. Exit 0 requires at least one evaluated stage with zero failures and zero `NOT EVALUATED` results. Exit 1 means a stage failed, a stage could not be evaluated, or no eligible stage was evaluated. Exit 2 means invalid arguments or missing or malformed inputs. Run its synthetic ffmpeg suite with `python3 -m unittest discover -s scripts -p 'test_check_audio_timing.py' -v`.

## Tests

```shell
python3 -m unittest discover -s tools/take-checks/tests -v
```

Every implemented check has a synthetic failing trace and a passing trace. The suite also covers missing streams, a config edit that changes a verdict, the recording mod's legacy clock and boundary aliases, marked pauses, the rec4 dead time, the Path M look and the far portal scaffold.
