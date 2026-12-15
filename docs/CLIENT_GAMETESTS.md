# Client GameTests

## Automated client launches

Client GameTests (`runClientGameTest`), production client GameTests (`runProductionClientGameTest`) and recordings start from an `options.txt` written by the plugins before every launch (`prepareClientGameTestRun`, `prepareProductionGameTestRuns`), from one of two profiles that are the same for every mod. Settings the client saves during a run never reach the next one.

| Option | `test` | `showcase` |
| --- | --- | --- |
| `version` | `5023` (26.3) | same |
| `lang` | `en_us` | same |
| `fullscreen` | `false` | `false` (SDL3 cannot go fullscreen on Xvfb, which has no window manager) |
| `overrideWidth`, `overrideHeight` | `854`, `480` | the recorder display, `1920`, `1080` by default (`GTR_RECORDING_XVFB_SCREEN`) |
| `guiScale` | `2` | `3` (the overlay standard: 1920x1080 at scale 3 is a 640x360 GUI) |
| `renderDistance` | `5` | `12` |
| `simulationDistance` | `5` | same |
| `maxFps`, `enableVsync`, `inactivityFpsLimit` | `30`, `false`, `"minimized"` | same, and the capture rate (`30` by default, `60` at `GTR_RECORDING_FPS=60`) for a recording that renders on a card |
| `graphicsPreset` | `"fast"` | `"fancy"` |
| `ao`, `cutoutLeaves`, `entityShadows` | `false` | `true` |
| `improvedTransparency`, `renderClouds` | `false`, `"false"` | same |
| `particles` | `2` (minimal) | `0` (all), so effect particles such as poison and wither swirls show |
| `biomeBlendRadius`, `chunkSectionFadeInTime`, `entityDistanceScaling` | `0`, `0.0`, `0.5` | same |
| `mipmapLevels`, `maxAnisotropyBit`, `menuBackgroundBlurriness`, `prioritizeChunkUpdates`, `weatherRadius` | `0`, `1`, `0`, `0`, `5` | same |
| `attackIndicator` | `1` (crosshair, the game's default) | `2` (hotbar), so the attack cooldown is visible in every camera perspective |
| `soundDevice` | `""` | the recorder's private sink, or `""` for a game take, which plays into its own loopback device |
| `soundCategory_master` | `0.0` | `0.7` |
| `soundCategory_music` | `0.0` | `0.0` |
| other `soundCategory_*` (`record`, `weather`, `block`, `hostile`, `neutral`, `player`, `ambient`, `voice`, `ui`) | `0.0` | `1.0` |
| `narrator`, `narratorHotkey` | `0`, `false` | same |
| `tutorialStep`, `onboardAccessibility` | `none`, `false` | same |
| `joinedFirstServer` | `true` (`clientGameTestRecorder.disableSocialInteractionsToast`) | same |
| `skipMultiplayerWarning`, `realmsNotifications`, `telemetryOptInExtra` | `true`, `false`, `false` | same |
| `musicToast`, `hideSplashTexts`, `showAutosaveIndicator` | `"never"`, `true`, `false` | same |
| `pauseOnLostFocus` | `false` | same |
| `autoJump`, `toggleSprint`, `toggleCrouch` | `false` | same |

- `showcase` is used for a run `recordClientGameTest` launched, which it marks with the recording start signal it passes the client (`CLIENT_GAMETEST_RECORDING_START_SIGNAL`), and for a run that names the recorder's private PulseAudio sink (`GTR_RECORDING_AUDIO_DEVICE`, as an x11grab take does). Other runs use `test`, including runs that only bring their own display (`GTR_RECORDING_MANAGED_XVFB=true`). A game take names no sink, and its sound comes from its own loopback device rather than from one.
- Client GameTests see the `overrideWidth` x `overrideHeight` window whatever the display size, so the GUI scale and layout are the same in every run of a profile. A `showcase` recording is always 1920x1080 at `guiScale` 3, a 640x360 GUI, whatever size its recorder display is. On a card display the capture starts at the window's own origin, so the frame holds the window wherever vanilla centres it, and a display too small for the window, or a window that does not lie wholly on it, fails the recording rather than shrinking that standard. The same test's `test` run uses an 854x480 window at `guiScale` 2 (427x240). A test that depends on screen coordinates or text wrapping can behave differently while recorded.
- On Linux, every automated client launch (production and development client GameTests, every Loom run task with `GameTest` in its name on `:fabric` and `:neoforge`, and the recorder) sets `SDL_VIDEO_DRIVER=x11` and removes `WAYLAND_DISPLAY`. Minecraft 26.3 opens its window through SDL3, which otherwise prefers a Wayland desktop over `DISPLAY` (Xvfb). Interactive runs such as `runClient` are left alone.

With `client-gametest-recorder` and `production-gametests` both applied, the runtime helper joins both client runs, and each launch has a startup deadline: the client must finish loading (the point where its GameTests start) within 300 seconds. Otherwise the task stops the client and every process it started (`xvfb-run` and its `Xvfb` included) and fails with a message naming them. Change the deadline with `clientGameTestRecorder.clientStartupTimeoutSeconds` or the Gradle property `minecraftmodconventions.clientStartupTimeoutSeconds`.

With both plugins applied, a launch that ends before the client finished loading fails as well, whatever its exit code, with a message saying so (the launch's own failure is its cause): a client that cannot open its window (no display, or no working graphics driver under Xvfb) exits without running any GameTest.

## Client GameTest rules

A client GameTest films a player playing, so everything it does must be something a player can do with a keyboard and a mouse. These rules apply to every client GameTest in every mod, recorded or not, and a review checks them.

### Only what a player can do

- **Vanilla reach.** A break, place, use, ignite or attack happens within the reach a survival player has: 4.5 blocks to a block, 3.0 to an entity (`Player.DEFAULT_BLOCK_INTERACTION_RANGE`, `Player.DEFAULT_ENTITY_INTERACTION_RANGE`). A test never raises `BLOCK_INTERACTION_RANGE` or `ENTITY_INTERACTION_RANGE`, neither its base value nor with a modifier, and never calls `gameMode.destroyBlock` or `gameMode.useItemOn` on the server to get around a range.
- **The crosshair.** The player turns to the target first, and then breaks, places, uses, ignites or attacks the block or entity its crosshair is on. Never something beside the player, behind it, or further away than reach. Two stages of one tree are fine. A swing at the air next to the tree is not.
- **Real input.** Break and attack with the attack key, use with the use key, walk with the movement keys. Turning the player's rotation is what a mouse turn does, and the client sends it with its next tick. The keys are real presses, held for as long as a player would hold them.
- **Server-side calls are for what the camera never shows**: building the scene, spawning entities and items, game rules, time and weather, and teleports between stages before the filmed part of that stage starts.

`ClientGameTestPlayerActions` in this library does all of that, and fails a test that breaks the rule instead of recording something a player could not do. The guard behind `mine`, `useOnBlock` and `attackEntity` requires the crosshair hit to be the test's target, the target to be inside vanilla reach, and both interaction-range attributes to be untouched. It names what was wrong when it fails.

| Call | What it does |
| --- | --- |
| `lookAt(context, point)`, `lookAtBlock(context, pos)` | Turns the player to look at a point or the middle of a block |
| `lookStraightUp(context)` | Looks straight up, for a block above the head |
| `walkWithinReach(context, point)` | Walks to the point with the forward key and stops 2 blocks from it |
| `walkTo(context, point, blocks)` | The same, stopping at a chosen distance |
| `walkAwayFrom(context, point, blocks)` | Steps back with the back key, for a stage that lights something explosive |
| `mine(context, pos)` | Guard, then holds the attack key until the block is gone |
| `useOnBlock(context, pos)` | Guard, then presses the use key once |
| `attackEntity(context, entityId)` | Guard, then presses the attack key once, momentarily: a key held across ticks goes on to break the block behind a target that dies or moves |
| `click(context, key)` | Holds the key for `VISIBLE_PRESS_TICKS` (2 ticks, the overlay's 100 ms fade), releases it and waits `RELEASED_GAP_TICKS` (3: one frame plus the fade), so a recording shows the cap light, go dark and stay dark before the next click. Not for attacking or using the crosshair target |
| `clickMouse(context, button)` | The same for a mouse button with no key mapping |
| `requireLookingAtBlock(context, pos)` | Fails unless the crosshair is on the block, in reach, with untouched range attributes |
| `requireLookingAtEntity(context, entityId)` | The same for an entity |
| `requireVanillaInteractionRanges(context)` | Fails when a range attribute has a modifier or exceeds vanilla's |

The helpers act on the client thread themselves, so a test calls them in order between its own steps and keeps its server-side assertions where they are:

```java
ClientGameTestPlayerActions.walkWithinReach(context, Vec3.atCenterOf(ore));
ClientGameTestPlayerActions.lookAtBlock(context, ore);
ClientGameTestPlayerActions.mine(context, ore);
// then assert on the server that the drops reached the inventory
```

To use an unreleased build of this library, publish it into a sibling checkout's local repo and point the mod at that repo:

```shell
# in ../MinecraftModConventions, on the branch being tested
./gradlew publishAllPublicationsToLocalRepository
```

```gradle
// in the mod's root build.gradle
workspaceDependencies {
    siblingMaven('MinecraftModConventions') {
        coordinate.set("io.github.brainage04:minecraftmodconventions:${rootProject.minecraftmodconventions_version}")
        siblingDirectory.set(rootProject.layout.projectDirectory.dir('../MinecraftModConventions'))
    }
}
```

and pin `minecraftmodconventions_version` to the version that repo holds (`gradle.properties`' `mod_version` of that checkout). `publishAllPublicationsToLocalRepository` publishes the runtime library and every Gradle plugin under it, so the plugin repos in `settings.gradle` find the same build.

### A positive case and a negative case

Every positive case has a matching negative case in the same suite, showing the difference: the feature turned off, the wrong condition, or a vanilla server that lacks the mod. Where the difference is visible on screen, the recording shows the negative case right before its positive case (rule 1 of [Shooting a recording](#shooting-a-recording)). A positive case that asserts nothing about the wrong condition does not count.

### Shooting a recording

Every mod's recording is reviewed in the same format, so every recorded client GameTest follows these six rules, and a review checks them.

1. **Negative, then positive, per scenario.** Each scenario shows about 2 seconds with the feature or rule off, then about 2 seconds with it on, and then the next scenario starts. A recording never shows all the positive cases first and the negative cases at the end.
2. **No setup and no filler on screen.** The test world is built before the recording starts: the test loads a saved NBT structure or a saved world. No `/fill`, block placing or other building happens on camera, and the test carries no setup code for it. With the [dedicated-server harness](#dedicated-server-harness), the test places the structure in `beforeJoin`, which runs before the recording starts. When a scenario ends, the player teleports straight into the next one.
3. **No needless camera moves.** The player looks at the scenario's target from the scenario's first frame. A player who already faces the right way from the previous scenario keeps its rotation.
4. **Captions describe what the mod does.** Captions and every other text on screen say what the mod does in the scenario, never what was removed or changed, such as "the 10 tick wind-up is gone". They use plain prose: short sentences, with the thing acting as the subject. `showStep` and `showStepAndHold` fail a caption that contains "no longer", "anymore", "is gone", "are gone", "has changed" or "have changed", or "was", "were", "has been" or "have been" followed by "removed", "changed" or "replaced".
5. **A mod that changes hit timing hits often.** This rule applies only to a mod that changes hit timing. Its recording lands a hit at least every 5 ticks, ideally every 2, with real attack-key presses (see [Real input](#only-what-a-player-can-do)). The mod's own rules make that possible: AcceleratedDamage's damage scenarios turn on its game rules `accelerateddamage:disable_attack_cooldown` and `accelerateddamage:disable_i_frames`. A hit is damage that lands on the target, so the negative case, with the mod's rule off, lands fewer. Every other mod films vanilla attack timing, and this rule does not apply to it.
6. **A performance overlay.** Every recording shows a small panel with the client's frame rate and frame time, the server's ticks per second and milliseconds per tick, and the client's Java heap, so a review can tell a stutter in the game from one in the capture. The recording helper draws it while the recorder captures the client, so no mod adds code for it, and a plain test run does not show it. It sits in the top-right corner, right under the caption panel at its tallest (from y 46 of the 640x360 GUI under a title card). The other corners hold the mods' own HUDs (BrainageHUD films HUDs in all four), chat and the hotbar. A test whose HUD needs that place moves the overlay with `ClientGameTestRecorder.placePerformanceOverlay(context, PerformanceOverlayPlacement.BOTTOM_LEFT)` (or `TOP_LEFT`, `BOTTOM_RIGHT`), or hides it for a stage with `HIDDEN`. `startRecording` puts it back under the captions, and a bottom placement rises above the chat input while the chat screen is open. The frame time runs from the start of the frame's render to the end of its blit to the window. Client ticks, packet handling and the wait for the frame cap fall outside it, so a stall in a client tick shows only in the frame rate. The server line reads like `TPS 20.0, mspt 5.1, max 12.0`: the time of the last finished tick, the longest tick of the last second, and TPS, which says whether the server's own ticks kept up with its tick rate over the last second. Each tick counts as at least one tick slot, and TPS is at most the tick rate the server runs at, so a test that lowers the rate with `/tick rate 4` reads `TPS 4.0` without any lag. All three come from the time the server records for each tick. Time the test holds the game between ticks lowers the frame rate, not the TPS. A client GameTest runs the client and the server in lockstep, so during a long server tick the picture freezes on the frame before it. Once the tick ends, `max` shows its length and TPS stays lower for a second. The server numbers come from the singleplayer server or from the dedicated server the [harness](#dedicated-server-harness) runs. They read `TPS -` on any other server and `TPS - (paused)` while the singleplayer game is paused. The metadata keeps the frame rate's mean and minimum, the frame time's median, 95th percentile and maximum, the mean and peak milliseconds per tick, the lowest ticks per second and the peak heap, as the `perf*` values in `boundaries`. `perfTpsMinPerSecond` and `perfMsptMaxPerSecond` list, for each second from the first world tick, the lowest ticks per second and the highest `max` the overlay showed in it, with `-` for a second without a server reading. Both cover the second before each reading, so a stall shows in the second it ends and in the next. A mod that removes MMC's caption HUD element, as TwitchPlaysMinecraft does, gets no overlay and no `perf*` values, because the overlay is drawn and sampled inside that element.

### The recording standard

Every recording is 1920x1080 with GUI scale 3, a 640x360 GUI (`ClientGameTestOptions` sets it and the [film profile](#film-profile) holds it, so a film that changes it fails R6), with the caption panel in the top-right corner 5 pixels from the edge and nothing cut off: the panel wraps its text at spaces so it never reaches left of the middle of the screen (`ClientGameTestRecordingHud.maxTextWidth`: 307 pixels of text, a 315 pixel panel in a 640x360 GUI) and a diagnostic step's 10 lines are 116 pixels tall, both inside a 640x360 GUI. A block of text wraps onto at most 4 lines (`MAX_BLOCK_LINES`) and ends in an ellipsis past that. On a display that already has the card, the client's window is that same 1920x1080, which vanilla centres on the display (`Window.java:118-119` in the 26.3 sources), and the capture starts at the window's own origin and size, which the recording helper reports from inside the client, so the frame holds the window and not a band of desktop. The recording fails when the display is smaller than 1920x1080, or when the window is not that size or does not lie wholly on the display, naming the sizes involved. Game sound is on at 0.7 master volume with background music off, and the recording fails without it. The same panel position and scale in every mod is the point: a viewer switching between videos sees the same overlay.

A test can also show a table panel in the top-left corner, 5 pixels from the edge, with `ClientGameTestRecorder.showTable` and remove it with `ClientGameTestRecorder.clearTable`. It uses the caption panel's background, padding, line gap and fonts, with a cyan header line, a grey column-heading row, white body rows and an optional status line in green (good) or red (bad). Every column is left-aligned. In a table of two or more columns, any spare width inside the panel spreads evenly across the gaps between columns, so the last column's widest cell ends at the inner right edge. A single column stays at the left edge. When the performance overlay is placed `TOP_LEFT` while a table is showing, the overlay sits right under the table.

### Film profile

Every film holds one set of client settings, from `startRecording` to `stopRecording`, so every scenario of every video looks alike unless a film says why it must differ. `ClientGameTestRecorder.startRecording` applies the profile in its client callback, before the first stage, in a recording and in a film rehearsal (`GameTestRecorderEnvironment.isFilm`). From then on every client tick compares each setting with its profile value (`RuntimeChecks.startClientTick`). A setting that differs is put back at once, and R6 fails the stage it happened in. The server keeps the render distance and the particle status from the client's last information packet (`Options.buildPlayerInformation`), so a put-back of either is broadcast with `Options.broadcastOptions`.

A setting has one of two kinds of value. A fixed value is in `FilmProfile`. A launch value is the one the game loaded from the options file that `ClientGameTestOptions` wrote before launch, so those numbers stay in one place. The table gives a recording's launch values.

| Setting | Value | Why |
| --- | --- | --- |
| `fov` | 70 | The game's default (`Options.java:804-815`), so every film frames the world with the same lens. |
| `fovEffectScale` | 0.0 | `AbstractClientPlayer.getFieldOfViewModifier` widens the view for flying (x1.1), a movement speed above the walking speed and a drawn bow, and returns `Mth.lerp(effectScale, 1.0F, modifier)` (`AbstractClientPlayer.java:92-114`), so 0 keeps the lens at `fov`. A spyglass still narrows it. |
| `bobView` | false | The camera does not sway while the player walks (`GameRenderer.java:759`). |
| `damageTiltStrength` | 1.0 | The game's default: a hit tilts the camera as a player sees it (`GameRenderer.java:355`, default in `Options.java:885-892`). |
| `screenEffectScale` | 0.0 | Nausea and a portal do not spin the picture (`GameRenderer.java:647-650`). The game draws a confusion overlay for nausea at a scale below 1 (`Hud.java:303-306`). |
| `darknessEffectScale` | 0.0 | The darkness effect does not pulse the brightness (`LightmapRenderStateExtractor.java:68-71`). |
| `cameraType` | `FIRST_PERSON` | The game's default. |
| `notificationDisplayTime` | 0.5 | Advancement and recipe toasts leave quickly. It is the lowest value the option takes (`Options.java:401-410`). |
| `hideGui` | false | The hud is shown (`Hud.java:205-211`). |
| `smartCull` | false | The occlusion graph does not cull by the camera's position (`Camera.java:121-123`, `SectionOcclusionGraph.java:170`). |
| `autoSuggestions` | false | A typed command shows no suggestion list over the chat line. |
| `gamma` | 0.5 | The game's default (`Options.java:893-910`), so every film has the same brightness. |
| `guiScale` | 3 (launch) | The recording standard's GUI scale (`ClientGameTestOptions.SHOWCASE_GUI_SCALE`). |
| `renderDistance` | 12 (launch) | Every film shows the same distance. |
| `simulationDistance` | 5 (launch) | Every film simulates the same distance. |
| `particles` | `ALL` (launch) | Every film shows every particle. |
| `chunkSectionFadeInTime` | 0.0 (launch) | Terrain appears at once. |
| `entityDistanceScaling` | 0.5 (launch) | Every film draws entities out to the same distance. |
| `cloudStatus` | `OFF` (launch) | Every film has the same sky. |
| `biomeBlendRadius` | 0 (launch) | Every film blends biome colours the same way. |
| `ambientOcclusion` | true (launch) | Every film lights block corners the same way. |
| `entityShadows` | true (launch) | Every film draws entity shadows the same way. |
| `weatherRadius` | 5 (launch) | Every film draws rain and snow out to the same distance. |
| `attackIndicator` | `HOTBAR` (launch) | The attack cooldown shows on the hotbar, which draws it in every camera perspective (`Hud.java:609-625` in the 26.3 sources). The crosshair indicator draws in first person only (`Hud.java:439-448`), so a third-person film would show no cooldown. |

#### Settings a film may change

A film opts out by name, with a reason, and the event log lists the opt-out (`setting_opt_out`). `ClientGameTestStages.allowSetting(context, "fov", reason)` lets the open stage change the setting, and the profile value comes back when the stage ends. `ClientGameTestStages.allowSettingForTake(context, "cameraType", reason)` lets every stage of the take change it. An unknown name or a blank reason throws `IllegalArgumentException`, and the message lists the names. `allowSetting` with no open stage throws `IllegalStateException`.

| Setting | Scope | Legitimate reason |
| --- | --- | --- |
| `cameraType` | the take | The film is shot in third person. SimpleTPA is filmed from `THIRD_PERSON_BACK` throughout. |
| `cameraType` | a stage | The stage shows the view itself, such as the first-person, back and front views of one scene. |
| `fov` | a stage | The shot is a zoom that the stage needs, such as the narrowest lens for a subject high above the camera. |
| `renderDistance`, `entityDistanceScaling` | a stage | The stage follows an area the film prepared, or measures how far the player sees. |
| `particles` | a stage | The particles are the subject of the stage. |

#### Failing the take

At a stage's end marker R6 names each setting that differed, in the stage's `rule_check` line and in the `AssertionError`, for example `R6 FAIL stage showcase.long-drop: fov was 30, the film profile holds 70 (opt out with ClientGameTestStages.allowSetting(context, "fov", reason))`. A setting that differs while no stage is open fails the take at `stopRecording`, naming `allowSettingForTake`. A setting is reported once per stage, with the first value seen. A caption span that a film's first `markStage` ends is judged at that point, and its drift fails the take naming the span. The take checker reads the verdicts as rule R6.

### Fog

A recording and a film rehearsal (`film = true`) draw no atmospheric fog, in every mod, with nothing for a film to call. `RecordingFogRendererMixin` notes which fog environment `FogRenderer.setupFog` ran (the first that applies, in the order lava, powder snow, blindness, darkness, water, atmospheric) and, when it was the atmospheric one, pushes the environmental, render-distance, sky and cloud fog distances out of reach (`Float.MAX_VALUE`, the value of the game's own empty fog buffer). That removes the fog a dimension and biome set through the `fog_start_distance`, `fog_end_distance`, `sky_fog_end_distance` and `cloud_fog_end_distance` environment attributes, the rain fog, and the fog at the render distance. The fog colour is left alone. Underwater, lava, powder snow, blindness and darkness fog stay, because a film can show them on purpose.

The recording view's four mixins sit in their own config, `minecraftmodconventions.recording-view.mixins.json`, which `RecordingViewMixinPlugin` applies only in a film, a rehearsal, or a run started with `-Dminecraftmodconventions.recordingView=true` (a tool that renders its own pictures). A player's client loads none of them: it keeps its fog and every chunk section and pays nothing per block or frame. A NeoForge mod lists the four mixins in a mixin config of its own with `RecordingViewMixinPlugin` as its `plugin`.

### Vertical clip

`RecordingView.clipBelow(y)` draws no block, fluid or block entity below the height `y` in a recording or a film rehearsal, so a structure on the nether roof is shot without the nether under it, and it builds nothing for a chunk section wholly below `y`. `RecordingView.clearClip()` ends it. The clip also ends when the recording stops and when the client leaves its world. A request takes effect on the next client tick, which rebuilds the chunk sections already drawn (`LevelExtractor.allChanged`), so a frame never sees two clips.

- `RecordingRenderSectionRegionMixin` makes `RenderSectionRegion.getBlockState`, `getFluidState` and `getBlockEntity`, which `SectionCompiler.compile` reads for a section and its neighbours, return air, no fluid and no block entity below the clip. A block at `y` is drawn and the faces on the clip are drawn as faces next to air.
- `RecordingRenderSectionMixin` gives a section wholly below the clip the empty mesh (`CompiledSectionMesh.EMPTY`) in `RenderSection.compileAsync` and `compileSync`, after cancelling its task and releasing its old mesh, so it is never compiled. The empty mesh is see-through, so the occlusion graph walks on through it.
- `RecordingRenderRegionCacheMixin` skips `RenderRegionCache.createRegion` for such a section, so the copy of its 27 sections is skipped too.

An entity is never clipped, and neither is a block entity that draws from anywhere (a beacon, a structure block: `ClientLevel.getGloballyRenderedBlockEntities`). Light is not clipped, so a face that the clip exposes is lit as the real blocks around it are. The server still generates and sends every chunk column: the client does not choose which sections of a column it receives.

### Stage markers, waits and captions

A recorded test prints the markers `scripts/trim_stages.py` reads and waits for the world to be ready through the library:

| Call | What it does |
| --- | --- |
| `ClientGameTestStages.markStage(id)`, `endStage(id)` | Prints `STAGE_START <epoch ms> <id>` and `STAGE_END <epoch ms> <id>`, the one format the trim scripts parse. The id is one non-blank token. |
| `ClientGameTestStages.endStage(context, id)` | Holds the step for what is left of the [pacing rule](#pacing), ends the stage, then leaves the scene as it is for `TRAIL_TICKS` (4 ticks, 200 ms: the flipbook's `STAGE_TAIL_MS`, which R2 requires after every end marker, and more than the 0.12 s the cut keeps). |
| `ClientGameTestStages.endStage(context, id, holdAfterTicks)` | The same hold and end marker, then leaves the scene as it is for `holdAfterTicks`, for the picture a cut keeps after the end. |
| `ClientGameTestWaits.waitForChunkWindow(context, radius, timeoutTicks)` | Polls the client's chunk cache until every chunk in a circle of `radius` chunks around the player is fully loaded. Pass the server's view distance minus two. |
| `ClientGameTestWaits.waitForRenderSettled(context, idleTicks, timeoutTicks)` | Until the renderer has finished every chunk mesh for that many idle ticks. |
| `ClientGameTestWaits.waitForRegionLoaded(context, minChunkX, minChunkZ, maxChunkX, maxChunkZ, timeoutTicks)` | The same for a rectangle a camera looks at. |
| `ClientGameTestWaits.waitForServer(context, server, condition, timeoutTicks, description)` | Until the server satisfies a predicate, for state the client's own copy does not prove, such as the drops after a break. |
| `ClientGameTestWaits.holdFor(context, millis)` | Waits by the clock, as the film runs, not by ticks, which run slower under load. |
| `ClientGameTestRecorder.showStepAndHold(context, id, title, subtitle, holdTicks)` | The caption and its shot length in one call: what is left of the [pacing rule](#pacing) for the text on screen, or `holdTicks` when that is longer. |
| `ClientGameTestRecorder.showStep(context, id, title, subtitle, detail)` | The caption with a third block under the subtitle for numbers that change while the step runs. The panel wraps every block and stays in the right half of the screen. |
| `ClientGameTestRecorder.placePerformanceOverlay(context, placement)` | Moves the [performance overlay](#shooting-a-recording) to another corner, or hides it with `HIDDEN`, until the next call. |
| `ClientGameTestRecorder.showTable(header, columns, rows, status, statusGood)` | Shows a table panel in the top-left corner of the recording HUD, replacing any earlier table. Safe to call from the server thread without a `ClientGameTestContext`. |
| `ClientGameTestRecorder.clearTable()` | Removes the top-left table panel. Safe to call from the server thread without a `ClientGameTestContext`. |
| `InputOverlay.setEnabled(boolean)` | Turns the [input overlay](#input-overlay) on or off for the rest of the run. |

Each wait fails the test naming what was still missing, so a frame is never filmed half-built.

#### Pacing

Each step's text stays on screen for a minimum time, and the recorder holds the step for whatever part of that minimum the film's own timing has not already given (the owner's rule, A-3500: "0.5 s per step within a scenario is a good default, then we can increase this amount in increments of 0.5 s based on how much text there is to read for a given step"). The minimum is half a second, and half a second more for each block of text on screen. `StepPacing.holdTicks(blocks)` is `STEP_BASE_HOLD + blocks * STEP_HOLD_PER_TEXT_BLOCK`, rounded up to a multiple of `STEP_HOLD_QUANTUM`. All three constants are 10 ticks, half a second at the game's 20 ticks a second (`SharedConstants.TICKS_PER_SECOND`), so the minimum is 10 ticks with no text, 20 with one block, 30 with two.

The minimum is counted from when the newest of the counted text appeared, because the viewer needs all of it up together for the whole minimum: a caption that has been up for 5 s and a chat line that arrived a moment ago still get the full minimum for every block from that line on. `StepPacing.remainingHoldTicks(blocks, newestTextAgeTicks)` is the minimum less that age, never below zero. With no text on screen the step holds the base in full.

`endStage(context, id)` and `endStage(context, id, holdAfterTicks)` work this out when the stage ends and hold the remainder as a declared `hold` (R3 lets the picture stand still through it), and only then write the end marker. A step whose text has already been up for its minimum is not held and logs no `hold`. The hold goes before the marker because the cut keeps only `TRAIL` (0.12 s, `scripts/trim_stages.py`) after it: a hold written after the marker is in the full recording, and the cut drops all of it but that trail. R2 needs the last caption on screen `STAGE_TAIL_TICKS` before the marker. A counted caption is either up for the whole minimum already or held until it has been, and the minimum is longer than that tail, so R2 is met. The wait after the marker is not part of the rule. `showStepAndHold` holds right after the caption shows, when the caption is new, for what is left of the minimum or its own `holdTicks` when that is longer.

A step counts only the text it added: its caption and chat lines that arrived at or after the caption's `showStep` GUI tick. Earlier chat can remain visible without contributing to the new step's minimum. A block of text is one line of that text as drawn:

- The caption panel's title, its subtitle and its detail (`showStep` with a fifth argument, for numbers that change while the step runs) are one block each when they are not blank. The panel wraps each block onto as many lines as it needs, so a wrapped block is still one block. Its header, scenario id and log lines are the recorder's own and are not counted. The caption's age is the client ticks since `showStep` (`ClientGameTestRecordingHud.captionAgeTicks`).
- Each chat line the panel draws that arrived at or after the step's caption is one block, so a message that wraps to three lines is three. A message's lines are drawn for 200 client ticks after it arrives (`ChatComponent.java:494` in the 26.3 sources), or for as long as the chat screen is open. The recorder counts qualifying lines among the newest `getLinesPerPage()`, and their age is the client's GUI tick less the message's `addedTime`. Opening chat does not include earlier lines. It does not read the scroll position, which a film never changes.

The minimum is not a reading time. Silent reading of English by adults takes 238 words a minute for non-fiction and 260 for fiction (Brysbaert, "How many words do we read per minute? A review and meta-analysis of reading rate", Journal of Memory and Language 109, 104047, 2019, abstract). The BBC's subtitle guidelines recommend 160 to 180 words a minute, a minimum of about 0.3 s a word, and Netflix's US English timed text guide allows up to 20 characters a second for adult programs. A block of 8 words takes 2 s to read at 238 words a minute, against the 0.5 s the rule gives it. The table puts the minimum beside the reading time of each SimpleTPA step.

SimpleTPA at `60af197`, stage by stage. Caption lines are the title and subtitle, which every step has. Chat lines are the lines the take's chat messages wrap to at the 320-pixel chat width, from the chat events of `recording-3-simpletpa` (take `client-gametest-20261130-121351`), checked against the take's frames for `clickdeny`, `landingoff` and `magma`. The film clears chat between stages. Each stage counts only chat arriving at or after its caption, excluding setup replies before `startStage` shows it. The film shows each caption 4 ticks (`CAPTION_LEAD_TICKS`) before its stage marker, so the caption is as old as its stage plus 4 ticks when the stage ends. Newest text age is the smaller of that and the ticks from the stage's last counted chat line to its end marker, and it includes all the film's own waits. The hold added is the minimum less that age, never below zero. Words count the caption and the counted chat lines.

| Step | Caption lines | Chat lines | Blocks | Minimum | Newest text age | Hold added | Words | Reading time at 238 wpm |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `title` | 2 | 0 | 2 | 30 (1.5 s) | 18 (0.90 s) | 12 (0.60 s) | 8 | 2.0 s |
| `deny` | 2 | 3 | 5 | 60 (3.0 s) | 15 (0.75 s) | 45 (2.25 s) | 26 | 6.6 s |
| `accept` | 2 | 3 | 5 | 60 (3.0 s) | 15 (0.75 s) | 45 (2.25 s) | 26 | 6.6 s |
| `clickdeny` | 2 | 4 | 6 | 70 (3.5 s) | 22 (1.10 s) | 48 (2.40 s) | 40 | 10.1 s |
| `clickaccept` | 2 | 4 | 6 | 70 (3.5 s) | 40 (2.00 s) | 30 (1.50 s) | 40 | 10.1 s |
| `waiting` | 2 | 3 | 5 | 60 (3.0 s) | 15 (0.75 s) | 45 (2.25 s) | 35 | 8.8 s |
| `autoaccept` | 2 | 4 | 6 | 70 (3.5 s) | 12 (0.60 s) | 58 (2.90 s) | 34 | 8.6 s |
| `nolanding` | 2 | 3 | 5 | 60 (3.0 s) | 16 (0.80 s) | 44 (2.20 s) | 35 | 8.8 s |
| `landingoff` | 2 | 2 | 4 | 50 (2.5 s) | 45 (2.25 s) | 5 (0.25 s) | 21 | 5.3 s |
| `flyingtarget` | 2 | 3 | 5 | 60 (3.0 s) | 18 (0.90 s) | 42 (2.10 s) | 29 | 7.3 s |
| `happyghast` | 2 | 2 | 4 | 50 (2.5 s) | 22 (1.10 s) | 28 (1.40 s) | 21 | 5.3 s |
| `longdrop` | 2 | 6 | 8 | 90 (4.5 s) | 28 (1.40 s) | 62 (3.10 s) | 56 | 14.1 s |
| `shortdrop` | 2 | 2 | 4 | 50 (2.5 s) | 16 (0.80 s) | 34 (1.70 s) | 19 | 4.8 s |
| `magma` | 2 | 3 | 5 | 60 (3.0 s) | 18 (0.90 s) | 42 (2.10 s) | 32 | 8.1 s |
| `creative` | 2 | 2 | 4 | 50 (2.5 s) | 16 (0.80 s) | 34 (1.70 s) | 18 | 4.5 s |
| `powdersnow` | 2 | 3 | 5 | 60 (3.0 s) | 16 (0.80 s) | 44 (2.20 s) | 33 | 8.3 s |
| `landingchecksoff` | 2 | 2 | 4 | 50 (2.5 s) | 17 (0.85 s) | 33 (1.65 s) | 19 | 4.8 s |
| `resetfalloff` | 2 | 2 | 4 | 50 (2.5 s) | 20 (1.00 s) | 30 (1.50 s) | 21 | 5.3 s |
| `resetfallon` | 2 | 2 | 4 | 50 (2.5 s) | 16 (0.80 s) | 34 (1.70 s) | 22 | 5.5 s |
| Total | | | | 1100 (55.0 s) | | 715 (35.75 s) | | |

`landingoff` excludes the three-line `/tpasafety off` reply. `landingchecksoff` excludes its one-line gamerule reply. `resetfalloff` excludes a one-line gamerule reply and the three-line `/tpasafety off` reply. `resetfallon` excludes its one-line gamerule reply. These setup commands run before their stage's caption. Every request command runs after its caption.

The long-drop warning is two chat messages that draw as three lines (one, then two). With the friend's automatic acceptance and the request line, `longdrop` shows six chat lines at its end.

### Commands and chat

| Call | What it does |
| --- | --- |
| `ClientGameTestCommands.assertCommandTree(context, commands…)` | Fails unless the connected client's command tree has each of these root commands. |
| `ClientGameTestCommands.runCommand(context, command)` | Sends a command as the client player. |
| `ClientGameTestCommands.typeCommand(context, command, visibleTicks)` | Opens the chat screen, types the command whole, and submits it, so no parse error is filmed over a partial command. |
| `ClientGameTestCommands.clearChat(context)` | Clears the chat panel before a stage. |
| `ClientGameTestCommands.awaitChat(context[, timeoutTicks], texts…)` | Waits until each text appears in some chat message, then fails naming what the panel holds instead. |
| `ClientGameTestCommands.chatLines(context)` | The text of every message the panel holds. |
| `ClientGameTestCommands.clickChatCommand(context, command, settleTicks)` | Clicks a chat line's run-command link, such as `[ACCEPT]`, with the cursor resting over it first. |

### Scene coverage and grid checks

Two runtime helpers let a client GameTest check its own scenarios before recording starts:

| Call | What it does |
| --- | --- |
| `EnchantmentCoverage.exclusiveTo(registries, itemTag)` | Walks the enchantment registry and returns every enchantment key whose resolved `supportedItems` (direct or named) are a nonempty subset of the items in `itemTag` (for example `ItemTags.MACE_ENCHANTABLE` or `ItemTags.TRIDENT_ENCHANTABLE`), ordered by identifier. |
| `EnchantmentCoverage.requireCovered(scenario, registries, itemTag, shown[, exemptions])` | Fails with an `AssertionError` when any enchantment exclusive to `itemTag` is missing from `shown` and `exemptions`. Every exemption must target an enchantment required for `itemTag`, must not also appear in `shown`, and must carry a non-blank reason. |
| `SceneGridCheck.requireRegularGrid(scene, positions[, rows, columns], tolerance)` | Fails with an `AssertionError` unless `positions` lies on an evenly spaced rectangular grid on the XZ plane within `tolerance` blocks. Returns `SceneGridCheck.GridMetrics` with the row and column counts, fitted spacings and worst axis deviations. |

### Input overlay

Every recording draws a keystrokes overlay in the bottom-right corner, in BrainageHUD's keystrokes HUD style: nine caps and a clicks-per-second row, always on screen, each cap lit while its key is down. The capture holds no operating-system cursor, and a click is a key held for a moment, so without the overlay a right click on a block or a click on a chat link is invisible.

- **Caps.** W over S, A and D beside it, a space bar three caps wide, then LMB and RMB with the clicks-per-second row under them, then SHIFT and CTRL (the sneak and sprint keys). Each cap is 21 GUI pixels high, three pixels apart, black at 100/255 with white text, and lights to white at the same opacity with text fading to `InputOverlay.HELD_TEXT_COLOUR` (black) over 100 ms, as `KeystrokesHud` draws it. From halfway through the fade (`InputOverlay.HELD_SHADOW_OFF_PROGRESS`) the text draws no drop shadow, because the shadow of black text is black and doubles every stroke. LMB, RMB, SHIFT and CTRL are one width, so SHIFT and CTRL sit exactly under LMB and RMB: 33 pixels, or the widest of their labels plus one spare pixel when that is wider (a label's ink and drop shadow already fit inside its width), and with the default font, where `SHIFT` is 28 and `CTRL` 24, it is 33. Two buttons and the gap are 69 wide, as wide as the space bar and the clicks row, so every row under W/A/S/D shares both edges. A font that widens a button widens those rows to match. A label's ink (its advance minus the empty column after the last glyph) is centred in the cap horizontally, and a capital's 7 rows of ink vertically, each rounded toward the left and the top. With the default font every label is centred exactly: each caps label has an odd ink width (`SHIFT` 27 columns, `CTRL` 23, `LMB` 17) in an odd 33-pixel cap.
- **Height.** The panel is 141 pixels high and starts 192 pixels down the 640x360 film GUI (360 - 5 - 22 - 141), so it covers the lower part of a vanilla scoreboard sidebar, and films must not show one.
- **Clicks per second.** The row under LMB and RMB reads `3 | 5 CPS` (LMB, RMB), `KeystrokesHud`'s `BOTH` format. A press stays in the count for 1000 ms (`ClickRateTracker`), the count is the whole number of presses in that second, and it reads `0 | 0 CPS` with none. BrainageHUD counts only presses with no screen open. The overlay counts every press the game receives, as it lights the cap for every press.
- **Lit while down.** A cap is lit while the game holds its key and fades out over 100 ms (`InputOverlay.TRANSITION_NANOS`) after the release, as BrainageHUD's does, so two clicks 0.25 s apart show the cap going dark between them. Fabric's `pressKey` holds and releases a key in one phase, before any frame renders, so the overlay keeps each press and release until a frame has drawn it (`InputOverlayState.frame`): a press lights the cap to full for a frame and every release darkens it. A queued press waits until the cap is fully dark, so press, release, press in one phase still shows a dark cap between the presses. This changes only what is drawn, not the input the game gets. Each physical key's events are consumed once per frame and shared by every cap bound to that key. The cap reads the client's own key mapping, so a rebound key lights the cap that shows it, and a toggle key such as sneak stays lit while it is toggled on.
- **Cursor.** An arrow at the game's own mouse position once the mouse has moved on a screen that has it free, drawn above the screen and its tooltips. A screen that opens with the mouse where it found it (the window centre when the game frees the mouse) shows no arrow until the mouse moves, even when the mouse moves before the screen's first frame, so typing a command in the chat draws none over the crosshair, and `clickChatCommand` or a click in an inventory shows it. The arrow goes when the screen closes, another opens, or the game sets the open screen again and its mouse resync moves the mouse, as a click on a chat command does in a film, where the operating system's pointer is not where the film put the cursor. A resync that leaves the mouse where it was changes nothing. With no screen open the mouse is grabbed and the crosshair is the pointer, so no cursor is drawn. A title screen and a world-creation screen draw it too, from the first mouse move.
- **Placement.** The panel sits above the hotbar and keeps clear of the chat column, whose width it reads from the client's own chat width and chat scale: `ChatComponent.getWidth` is `floor(pct * 280 + 40)` (`ChatComponent.java:416-419`), the chat scales its pose by `chatScale` and fills 12 pixels wider than `ceil(getWidth / chatScale)` (`ChatComponent.java:147`, `:160-167`), so the column is 332 GUI pixels at the default settings and at most 333, since `chatScale` cannot pass 1 (`OptionInstance.java:583-585`). A GUI narrower than the chat column plus the panel cannot hold both, and there the panel stays on screen and covers part of the chat.

Input is read where the game receives it, not where a test sends it: `KeyboardHandler.keyPress` (`KeyboardHandler.java:436` in the 26.3 sources) and `MouseHandler.onButton` (`MouseHandler.java:63`). Fabric's client GameTest input calls exactly those two methods, so a test's presses and a player's presses look the same, and a mod adds no code for the overlay.

In a recording a key or button must be released before a test presses it again, as for a player. Fabric's `TestInput.holdKey` ignores a press of a key it already holds, and `pressKey` then releases the key the earlier hold meant to keep. `ClientGameTestPlayerActions.checkHold` fails the test with an `AssertionError` that names the key whenever a hold, press or timed hold of Fabric's test input meets a key that is already down, so a film that does it fails while it records. Outside a recording Fabric's documented no-op stays (`ClientGameTestPlayerActions.strictHolds` is off).

The overlay draws only in a recording, so a plain client GameTest run and its screenshot comparisons see the same picture they did before. Turn it off for one run with `-PinputOverlay=false`, which `recordClientGameTest` passes on to the run that records, or for a project in its build file:

```gradle
clientGameTestRecorder {
    inputOverlay = false
}
```

A test can also turn it off for part of a run with `InputOverlay.setEnabled(false)`, and back on with `true`.

### Film-only code in the `recording` source set

Scene staging, cameras, captions and film-only mixins go in `src/recording/java` and `src/recording/resources`, so the `gametest` source set holds only real tests and a test count is a count of tests. The plugin compiles that source set against everything a GameTest compiles against, the mod's own main and client classes included, except the GameTests themselves. A GameTest calls the film, and the film's classes and resources are on the GameTest run's classpath and in the production GameTest JAR. A film-only mixin config goes beside the other resources in `src/recording/resources`. The source set carries no mixin annotation processor, so a mixin that needs a refmap adds that processor in the mod's build file.

### Dedicated-server harness

```java
ClientGameTestServers.withDedicatedServer(context, "Example GameTest", server -> {
    server.runOnServer(ExampleClientGameTest::prepare);
    // Exercise and assert the connected client.
});

ClientGameTestServers.withDedicatedServer(context, "Example GameTest",
        server -> server.runOnServer(ExampleClientGameTest::buildStage), // before the client joins
        server -> {
            // The client is in the world, already on the stage.
        });
```

The harness starts the server, connects the client, and always disconnects, finishes the recording and stops the server, even when the callback fails. The optional `beforeJoin` callback (also with a `Properties` argument) runs after the server has started and before the client connects. A recording is trimmed to start 0.5 s (`GTR_RECORDING_PRE_PADDING_SECONDS`) before the first world tick, so setup done there (blocks, entities, game rules, teams) never shows. To place the client player, set the world spawn there: `minecraftServer.setRespawnData(LevelData.RespawnData.of(Level.OVERWORLD, pos, yaw, pitch))` plus `GameRules.RESPAWN_RADIUS` set to `0` puts a new player on that block, facing that way. A player that joins in `beforeJoin` (a Carpet fake player) takes a slot, so raise `max-players` in the properties for it. Java helpers live in `io.github.brainage04.minecraftmodconventions`.

### Vanilla-server checks

A client mod that registers items must still let its players join servers without it: a creative player who takes one of its items there sends an item id the server cannot decode, and the server drops them (`Failed to decode packet 'serverbound/minecraft:set_creative_mode_slot'`). `:fabric:runVanillaServerClientGameTest` runs the production client GameTests against a real vanilla server, and `VanillaServerClientGameTests` gives them the checks. To opt in, add a client GameTest and its entrypoint (`fabric/src/gametest`):

```java
public final class ExampleVanillaServerClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        VanillaServerClientGameTests.checkCreativeItems(context, VanillaServerClientGameTests.CreativeItems.of(
                "Example Mod",
                ServerSupport::serverHasExampleMod,      // the mod's own "this server has the mod" signal
                ServerSupport::isExampleModItem,         // which stacks are the mod's items
                () -> new ItemStack(ModItems.EXAMPLE))); // one of them, to take in creative
    }
}
```

```json
"fabric-client-gametest": ["com.example.ExampleClientGameTest", "com.example.ExampleVanillaServerClientGameTest"]
```

and run `./gradlew :fabric:runVanillaServerClientGameTest` (through `nomad-heavy`, like any client run).

- **The server.** The task downloads Mojang's dedicated server jar for `minecraft_version` once into `<Gradle user home>/caches/minecraftmodconventions/vanilla-server/<version>/`, checked against Mojang's published SHA-1 (later runs use it offline), and starts it with the client's Java and `-Xmx1G` in a fresh `build/run/vanillaServer` (`fabric/build/...` in a multi-loader mod): offline mode, no whitelist, a flat creative world (`force-gamemode`), `127.0.0.1` on a free port. The client gets `127.0.0.1:<port>` in `MINECRAFTMODCONVENTIONS_VANILLA_SERVER`. The server is stopped when the client exits, also when it fails. Its console is `build/run/vanillaServer/console.log`, and the task logs its join, leave and disconnect lines.
- **The run fails** when the client GameTests fail, and when no client joined the server, since then nothing was checked (a missing entrypoint, say). All of the mod's client GameTests run, as in `runProductionClientGameTest`. The vanilla checks do nothing outside this task, so the ordinary client run and `runAllGameTests` are unchanged.
- **`checkCreativeItems`** joins the server and asserts: the mod's signal says the server lacks the mod. The player is in creative. No creative tab and no search result offers one of its items. A hotbar saved with one loads it empty. Taking one into the hotbar in creative leaves the client connected and the slot empty. `CreativeItems.withExtraChecks(client -> ...)` adds the mod's own checks, which run on the client thread while it is still connected. Last, it sends the held-back `set_creative_mode_slot` packet with the mod's item directly and expects the server to drop the client with that decode error, so a pass also shows the check would catch the kick.
- **Other checks against a vanilla server:** `VanillaServerClientGameTests.withVanillaServer(context, test -> ...)` joins, runs `test`, checks the client is still connected, and leaves. `assertConnected(context, message)` checks it at any point.
- The server startup counts against the client's [startup deadline](#automated-client-launches) (300 s), as it happens inside the same task.
