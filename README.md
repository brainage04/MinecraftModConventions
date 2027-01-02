# MinecraftModConventions

Shared Gradle plugins, GitHub workflows and client GameTest helpers for my Minecraft mods. 3.17.x and later target Minecraft 26.4.1; 3.1.x to 3.16.x target Minecraft 26.3, and 3.0.x is the Minecraft 26.2 line.

## Release notes

**3.17.0 moves the conventions to Minecraft 26.4.1.** Mods build on Fabric Loader 0.20.1, Fabric API 0.170.1+26.4.1 and NeoForge 26.4.1.11-beta, and players need Fabric Loader 0.20.0 or NeoForge 26.4.1.0-beta at least. Fabric API for 26.4 requires Fabric Loader 0.20.0. The multiloader plugin uses Architectury Loom 1.17.495, whose library-version parser accepts Minecraft's `-mojang`-suffixed LWJGL versions, and the single-loader Fabric plugin uses Loom 1.20.2. Mod Menu is 22.0.0. The client GameTest helpers use the 26.4 APIs: `GuiPipeline` replaces `RenderPipelines` in `GuiGraphicsExtractor` calls, `TextureProvider`/`TextureResources` replace `DynamicTexture`, `Math.clamp` replaces `Mth.clamp`, `AbstractWidget#isVisible` replaces the protected `visible` field, `SuggestionContext` replaces `SharedSuggestionProvider`, `Commands#parseBox`/`suggestionBox` replace `Commands#getDispatcher`, and `Screen#extractRenderStateWithTooltipAndSubtitles` takes only the graphics extractor. `scripts/mod-fleet.json` carries the new baseline.

Quilt Loader 0.30.2 and 0.31.0-beta.9 still load Minecraft 26.4 and 26.4.1 but report Fabric Loader 0.19.5, while Fabric API 0.169.0+26.4 through 0.170.1+26.4.1 require 0.20.0; Quilted Fabric API and QSL were retired from 26.1, so Quilt is not a supported target for 26.4. LexForge 26.4 builds with ForgeGradle 7, but Cloth Config has no Forge build for 26.4 and the fleet has no Forge module support yet.

**3.16.0 keeps the tooltips of a menu readable.** A film draws a menu's tooltip in front of its own panels, as the game draws it in front of everything. In a config editor the caption and the performance overlay now stand directly above the keyboard, and the overlay leaves out the versions there, so the search field, its first results and their tooltips have the space above to themselves. R7 fails a film whose tooltip still meets a panel in an editor. A film has to change nothing for it.

**3.15.0 puts the stopwatch beside the performance overlay.** It stands in the top row, one margin right of the overlay's corner, where it covers no title, boss bar, search field or list. The recorder logs its place as a `stopwatch` line, and `trim_stages.py` and R11 read it there, so a take of an older version can't be cut with this one. A film that sets another GUI scale does so before its first scene.

**3.14.0 keeps a menu's title and its settings in view.** While a config editor is open, the film's keyboard, caption and performance overlay stand in the middle, between the names of the settings and their buttons. The stopwatch of every film is lower, below the title of a menu and the names of two boss bars. A film has to change nothing for it.

**3.13.0 shows every finished command for the same time.** `ClientGameTestCommands.typeCommand(context, command)` leaves it on screen for 8 ticks. Films chose 4 to 18 ticks, so take the third argument out. The chat of a film stands above the armor icons and extra rows of hearts, which cover the end of a long line in the game. The player is always called `Player0` and so has the same skin in every film. A mod that passes its own `--username` in `clientProgramArgs` takes it out.

**The film's keyboard makes room in a menu.** Before the cursor reaches something under it, the keyboard slides aside, and it is back in its corner when the menu closes. Nothing in a film has to change for it. R27 fails a click that the keyboard covers all the same.

**Every GameTest run fails on a chat line that isn't fit for players.** That is a line that is yellow, starts with spaces, shows a raw id or a setting's key, or has other colors than BrainageLib's `AnswerRows`. Name an exception with its reason in `gradle/message-exceptions.txt`.

**A mod's texts are in American English.** A caption with a British spelling stops the film, and `conventions_check.py` fails a mod whose `README.md`, `en_us.json` or shown Java strings have one. `scripts/us_spelling.py REPO --fix` writes the American words, and `mod_sweep.py` runs it for each mod. The words are in `src/main/resources/us-spelling.txt`.

**3.12.4 types text the way a person does.** `ClientGameTestCommands.typeCommand` and the new `ClientGameTestTyping.type` type one character a tick, and film rule R26 fails a film in which text appears at once. `checkFilmSettings` fails on `typeChars` and on a text field's `setValue` in recording code, so replace them with `ClientGameTestTyping.type(context, text)`. A typed command makes its scene longer by one tick a character.

A film about flying to new chunks calls `ClientGameTestStages.allowArrivingChunks(context, reason)`, and R13 then fails only a missing chunk.

`ClientGameTestAdvancements.show` rests on each advancement for half a second and two ticks a word, down from five.

**3.12.3 ends a take that hangs.** A film that ended while its server still generated chunks never finished, because the server waited for ever for its last chunks. It now stops as it does outside a recording. `recordClientGameTest` also gives up when the game draws nothing for five minutes, and frees the graphics card. This covers the default capture, which takes the game's own pictures. A screen grab (`GTR_RECORDING_CAPTURE=x11grab`) keeps recording a frozen window.

**It also fails a film whose player moves without need.** Film rule R24 names every scene in which the player walks or turns, and R25 every scene that starts at another place or view than the scene before it. A scene that needs the move says why in its code with `ClientGameTestStages.allowWalk`, `allowTurn` or `allowNewStart`. R18 used to call a scene dead while it waited for a blast or a fire, so films walked to pass it. Whatever `ClientGameTestWaits.waitForServer` waits for now counts as something that happens. `BlastStand` lays the two blocks of obsidian on which a player sets off TNT or a creeper without a step.

**A mod with advancements ends its film on them.** `ClientGameTestAdvancements.show(context, modId)` opens the advancements screen and rests the cursor on each of the mod's advancements for as long as its description takes to read. R17 fails a film that leaves one out.

The panels of a film have the same space on every side of their text. A click that closes a menu no longer turns the view by the cursor's last movement, and a drag ends where the cursor stops, also at a low frame rate.

To move a film to 3.12.3, take out each walk and turn that R24 names, or give its reason.

A release no longer stops films and galleries that wait in a queue. Run [`scripts/film_version.py`](#move-every-mod-to-a-new-version) when you send one.

**3.12.2 lets mods move on GitHub.** 3.12.1 names a template whose workflows pin 3.12.0, so `check conventions` fails for a mod that pins 3.12.1. `scripts/release_guard.py` now stops a release whose template pins another version. A film, a gallery and a client GameTest see [15 June](#date), so chests are no presents at Christmas. The gallery task finds a module that is not called `fabric`, `NaturalGallery.arrive` prepares a view in one call, and `gallery_mixins` names mixins for a gallery.

**3.12.1 shows subtitles in every film.** The [film profile](#film-profile) switches the game's subtitles on, and a film draws them above its keyboard. A film that shows no sound names on purpose opts out with `allowSettingForTake(context, "showSubtitles", reason)`. 3.12.0 was never published, so 3.12.1 follows 3.11.0.

**3.12.1 records films up to four times as fast and gives every scene a second of room.** On a graphics card a recording runs as fast as the game can draw it, and the video encoder of the card compresses it once ([Speed](#client-gametest-recording)). The server does not autosave while it films, and the encoder gets as long as the film lasts to finish. Each scene holds one second before its first input and after its last. The debug panel at the top left shows the mod, the loader and the Minecraft version in three rows, and the video file carries the same text. The stopwatch sits at the top center and the caption at the top right. A whole keyboard and the mouse buttons show every key the game receives. Film rules R20 and R21 fail a change that the picture does not explain and an item that a scene lays down and picks up again. Film rule R19 allows the first frame of a movement, which still shows the old position. A recording runs on an NVIDIA card or fails with the reason: the recorder no longer has a virtual display or a CPU encoder, and film rule R23 fails a take without a card. Client GameTests can run at up to 100 ticks per second, and the GameTest servers no longer wait for the disk. The workflow check fails a call to a shared workflow with an input or secret that it does not have.

CI runs each GameTest suite once. `reusable-config.yml` reads a mod's settings for all jobs, and a commit that changes only documents runs no GameTests when the commit before it passed ([Workflows](#workflows)). `reusable-mod-build.yml`, `reusable-client-gametests.yml` and `reusable-production-gametests.yml` require its `settings` output, so a mod with its own `build.yml` adds the config job.

To move a mod to 3.12.1, set `realPace` in the `clientGameTestRecorder` block if the mod or its film reads the real clock. `recordClientGameTest` names the calls. Record on a machine with an NVIDIA card, and remove a blank `GTR_RECORDING_DISPLAY`, `GTR_RECORDING_VIDEO_ENCODER` and `GTR_RECORDING_XVFB_DISPLAY`.

**3.11.0 moves every mod in one sweep and checks more of a film.** [`scripts/mod_sweep.py`](#move-every-mod-to-a-new-version) brings every mod to a version. The release workflow stops while a mod is behind, and a film or gallery needs the newest version. `SETTING_NAME` fails a build when a config key or game rule has no English name. The film checks cover setting names, command replies, advancement messages and scenes that wait before or after the action. Gallery pictures hide the edge of the loaded chunks, and a player who shoots has to look along the arrow.

To move a mod to 3.11.0, give every `@SerializedName` of the config a `config.<modid>.<key>` name in `en_us.json`.

**3.10.0 shares the gallery session and writes each loader's GameTest wiring.** A mod marks a server GameTest once with [`@ServerGameTest`](#multi-loader-mods), and the build generates the Fabric delegates, the NeoForge registration and the `test_instance` files. `neoForgeClientGameTest = true` adds a [NeoForge client GameTest](#neoforge-client-gametest) run. `NaturalGallery` holds the gallery session that each mod carried a copy of. [`UiChecks`](#ui-checks) opens a mod's screens and HUD elements at every GUI scale and warns about uneven rows, gaps, buttons and text. Film rule R16 fails a scene in which the server falls behind its tick rate. Every workflow waits up to 4 minutes for a file that Maven Central refuses with 429, and a mod's dependencies on Fabric, NeoForge and Architectury are no longer looked up on Central.

A mod with its own `prepareClientGameTestRun` task in `neoforge/build.gradle` can delete that block and set the option instead. The old GameTest wiring keeps working.

**3.9.0 checks films for cursor and caption faults, and publishes dependencies to both stores.** The film checks fail a cursor that jumps, stops halfway or changes speed abruptly. `scripts/trim_stages.py` draws a stopwatch at the top left of a film, and the performance overlay no longer shows the frame rate. `checkCodeConventions` fails when text for players names a key of the mod's own config. Modrinth and CurseForge both get the dependencies of each loader's own file, and `.modrinth/project.json` sets the Modrinth categories on every release: an absent key leaves them as they are, an empty list removes them. A CurseForge release fails if a dependency has no project slug. The release job retries build tool downloads that Maven refuses.

To move a mod to 3.9.0, copy the template's `.gitattributes`, which marks `gradlew` as generated.

**3.8.7 moves the template and the shared workflows to the latest versions.** Mods build on Fabric Loader 0.20.1, Fabric API 0.170.0+26.3 and NeoForge 26.3.0.119, and players need Fabric Loader 0.19.5 or NeoForge 26.3.0.99 at least. `scripts/conventions-template-ref` names the template commit that pins the workflows at 3.8.7. The new `scripts/mod_consistency.py` compares every mod with the latest versions (see [Mod consistency](#mod-consistency)).

To move a mod to 3.8.7, put its store slug in `project_slug` in `gradle.properties` and remove `curseforge_project_slug` and the `slug` in `.modrinth/project.json`. Modrinth and CurseForge both use `project_slug`, and a `slug` in `.modrinth/project.json` now fails the build. The CurseForge workflow no longer has a `project_slug` input.

**3.8.6 makes 60 frames a second on a graphics card the default recording rate.** A game capture on a card records at 60 fps by default, and the recorder's virtual display stays at 30 fps and rejects a higher explicit rate. `ShowcaseStandard.SHOWCASE_FPS` and `scripts/verify_recording.py` expect 60. On Linux, an unconfigured game capture starts `offscreen` on the card, with no window on any screen. `checkFilmSettings` fails the build on unexplained writes to locked film settings, and the gallery preset, `scripts/gallery_check.py` and `scripts/showcase_pregen.py` cover gallery captures. `NPCAddons` leaves the managed mod fleet.

**3.8.5 unifies the showcase and delta films and trims the production source.** Showcase recordings share one standard (HUD scale, performance overlay, GPU diagnostics and an opt-in unique-FPS gate through `GTR_RECORDING_MIN_UNIQUE_FPS`), and `scripts/delta_film.py` reviews delta films with content-addressed approvals, a shared approval lock and OSError guards around lock setup and rollback. Production comments and duplicated quality source checks (the Fleet Bloat cleanup) are cut.

**3.8.4 preserves repository-specific workflows and licenses.** `DebugHudBackport` keeps its Minecraft 1.16.1 Java 8 build and release workflows and its Mojang assets exclusion clause.

**3.8.3 repoints the conventions check at the template's `main` build trigger.** `scripts/conventions-template-ref` names the `ModernMinecraftModTemplate` commit that pins the shared workflows at 3.8.3 and keeps `branches: [main]` in its `build.yml`, so the check no longer fails mods whose build runs on `main`. The `HudRendererLib` exception for `.github/workflows/release.yml` now says it publishes to Maven Central in its own job besides the shared release.

**3.8.2 fixes the recorder's child build and the allocation test.** `recordClientGameTest` starts its child Gradle build with everything the outer build was started with: every `-P` property (so `-Pminecraft_version` or `-PstrictQuality=false` reach the run that records), system properties, `--offline`, `--refresh-dependencies`, init scripts, the Gradle user home and `--include-build`. Before, only `inputOverlay` and `film` were passed, so `-Pminecraftmodconventions_version=3.8.1` left the recording client on the helper that `gradle.properties` named. The recording's metadata lists the arguments with the value of a property or system property whose name holds password, secret, token, key or credential hidden. The audio handoff allocation test runs 40 rounds and passes when at most two allocated and the last five did not, so one transient allocation no longer fails it and an allocation every few thousand frames still does.

**3.8.2: the film's hotbar indicator, caption wrap and R7.** Every film holds the attack indicator on the hotbar, wraps the caption panel inside the right half of the screen and adds a detail block. R7 fails a stage when the caption panel, the table panel and the performance overlay share a pixel, in a showcase recording only, and a take recorded before R7 existed is not evaluated for it (see [Runtime checks](#runtime-checks)).

**3.8.2: absolute README links on Modrinth.** The Modrinth project body that `mod-publishing` sends replaces every relative link destination in the mod's README with an absolute GitHub link resolved against the repo root, so images and pages open from the Modrinth page.

**3.8.2: no atmospheric fog in a film.** A recording or a film rehearsal draws no overworld, nether, end or biome fog and no render-distance fog, so the far scene stays sharp (see [Fog](#fog)). A mod needs no change and gets it with this release. A NeoForge mod lists the four recording-view mixins in its own mixin config with `RecordingViewMixinPlugin`. `RecordingView.clipBelow` is the [vertical clip](#vertical-clip).

**3.8.2: the conventions check fails history docs.** A mod whose root or `docs/` holds a Markdown file named with migration, moved, renamed, history, tombstone or replaces as a whole word, or a `docs/` copy of `MODRINTH.md`, `RELEASE.md`, `GRADLE_RUN_TASKS.md` or `CURSEFORGE.md`, or a `docs/` page of at most 3 lines that only says it moved, and a mod that keeps a page of its own under one of those names is listed per file in `scripts/conventions-exceptions.json`, fails its build, so delete those files in the same change that moves the mod to 3.8.2 (the check does not run on MMC's own `docs/`).

**3.8.1 fixes the 3.8.0 release workflow and the build checks.** Every call from `reusable-multiloader-release.yml` to a child workflow passes `prepare_baritone` as a boolean. Publishing to Modrinth and CurseForge is off unless `gradle.properties` sets `ci_publish_modrinth=true` or `ci_publish_curseforge=true`. The CurseForge slug, `mod_name` and `archives_base_name` are read only by a release run, so a PR or push build needs none of them. The conventions check compares a mod with the template commit recorded in `scripts/conventions-template-ref`, not the template's newest commit. An invalid `ci_runner` fails with a message that shows the value. A recording on NeoForge without `RecordingSoundEngineExecutorMixin` fails with a message that names the missing mixins when the recording is enabled as the sound engine starts (a later start still fails, with "The recording sound executor is unavailable"), and a game that records no audio no longer touches that executor. `GameCapture.gameTimeMillis` starts the capture only on the render thread, and the recording audio's render failure is written only on the sound executor's thread, so neither races with the GameTest thread. See [migrating a mod's workflows](#migrating-a-mods-workflows-to-38).

**3.8.0: the [runtime checks](#runtime-checks).** Every film is checked while it runs and after it is cut: R1 (every scripted press reaches the server on its planned tick), R2 (no stage ends before its end marker), R3 (no frozen run of identical frames), R4 (captions change only at stage boundaries), R6 (the client settings stay at the [film profile](#film-profile)) and R7 (the caption and the table never overlap). A film that marks no stage is checked by caption. The checks need no change to a film, which can declare intent with `markStage`, `pressCadence` and `hold`, and a film that must change a profile setting says so with `allowSetting` or `allowSettingForTake`. The recorder also keeps each step's text on screen for at least 0.5 s plus 0.5 s for each line of it, counted from when the newest of it appeared ([pacing](#pacing)). A broken rule fails the take naming the rule. `StageOptions` is new, so a film that imports it needs the release that ships these checks.

**3.7.1 fixes five problems of 3.7.0.** The NeoForge GameTest ticker that `multiloader-mod-conventions` generates passes the style checks. The recording runtime a NeoForge mod copies from the sources jar is the set that [`neoforge-recording-runtime.txt`](#recording-on-neoforge) lists, and it compiles without Fabric and passes the style checks. `fixStyle` replaces a star import with the imports the file uses, and one run is final: in a multi-loader mod the loader projects edit the shared GameTest sources of `common`, so every project's formatting now runs after every project's edits. The production client GameTest run starts the client on a private X server through `xvfb-run -a` (the default of `clientUseXvfb`), not on the `DISPLAY` the build inherited, and stops with a message that names `xvfb-run` when it is not installed.

**3.7.0 adds the [style checks and `fixStyle`](#style-checks-and-fixstyle) and the [code conventions check](#code-conventions-check).** Checkstyle now checks final parameters and locals, `this.`, braces, JSpecify and other nullability imports, enum, interface, constant, member and static field names, magic numbers and `assert`. `checkCodeConventions` checks the names of members and callbacks that mixins add, extension interface methods and `Identifier` strings, and warns about collections of boxed numbers. Every rule except the boxed-collection hint fails the build for every finding, so a mod updates to this release once its sources are clean. `./gradlew fixStyle` adds `final`, `this.` and braces with OpenRewrite and then formats with Spotless.

**3.7.0: the [runtime checks](#runtime-checks).** Every film is checked while it runs and after it is cut: R1 (every scripted press reaches the server on its planned tick), R2 (no stage ends before its end marker), R3 (no frozen run of identical frames), R4 (captions change only at stage boundaries) and R5 (each cut starts and ends on the frames and captions its stage requires). A film that marks no stage is checked by caption. The checks need no change to a film, which can declare intent with `markStage`, `pressCadence` and `hold`. A broken rule fails the take naming the rule. `StageOptions` is new, so a film that imports it needs the release that ships these checks.

**Do not use 3.7.0 on NeoForge.** Its generated GameTest ticker fails the Checkstyle run of the `gametest` source set, and the recording runtime a NeoForge mod copies from the sources jar does not compile. Use 3.7.1.

**3.6.0 adds the [client-only import check](#client-only-import-check).** `checkSideImports` runs under `check` and `build` and fails on an import of, or a qualified reference to, `net.minecraft.client`, `com.mojang.blaze3d`, Fabric API client, NeoForge client or the mod's own `client` packages in the `main` sources of `common`, `fabric`, `neoforge` or a single-project mod, unless the file sits in a `client` package or is a mixin that the mixin configs list only under `"client"`. A mod that keeps client classes or a client call in shared code fails until it moves them into a `client` package or a client entrypoint. `-PstrictQuality=false` skips the check, and `mod_side=client` mods skip it by default.

**3.5.0 adds the [recording rules](#shooting-a-recording).** `showStep` and `showStepAndHold` fail a caption that says what was removed or changed, so a mod whose captions do that fails its client GameTests until it rewords them. Recordings show every particle (`particles:0`), and `GTR_RECORDING_FPS=60` records the video at 60 frames a second on a card display, where the client's frame cap follows the capture rate. A client that cannot draw 60 presents fewer, and the measured 60 fps take presented 43.6 frames a second and repeated 997 of its 2816 video frames. A recording now captures the game's own picture and sound (`GTR_RECORDING_CAPTURE=game`, see [Client GameTest recording](#client-gametest-recording)): the client copies each finished frame out of its render target and plays its sound into an OpenAL loopback device, so every video frame is one whole picture, none can tear, and the machine plays no sound. `GTR_RECORDING_CAPTURE=x11grab` grabs the screen as before, and on a card display such a take replaces the frames x11grab tears with the frame before each. It also replaces a frame where the screen changed below a line one capture before it changed above it, such as a chat bar opening whose suggestion list appears above it a capture later, which repeats the previous picture for one frame. On one 25-minute take it replaced 134 of 46,156 frames, tears and such frames together. A tear on a frame where the caption or another overlay also changes can go unrepaired and unreported. New checks can fail a recording: an x11grab card take that still has a torn frame after that repair fails unless `GTR_RECORDING_TEAR_CHECK=warn`, a `GTR_RECORDING_FPS` above 30 that gets the virtual display fails before the client starts, an encoder that cannot encode a test frame fails before the client starts, and a game take fails on a graphics backend other than OpenGL, on an OpenAL without `ALC_SOFT_loopback`, or when its capture stops mid-take. `GTR_RECORDING_CAPTURE=x11grab` is the fallback for the last three. Every recording whose mod keeps MinecraftModConventions' caption panel shows a [performance overlay](#shooting-a-recording) under it, which a test can move or hide with `ClientGameTestRecorder.placePerformanceOverlay`, and keeps its numbers as `perf*` values in the metadata. `GTR_RECORDING_VIDEO_ENCODER=h264_nvenc` encodes the capture on an NVIDIA card, and `GTR_RECORDING_TRACE=true` writes the time of every present beside the boundaries. Self-hosted runners now use SDL's EGL path too, which Minecraft 26.3 clients need there, so a self-hosted runner needs EGL installed (`libegl1` and `libegl-mesa0`).

**3.4.0 makes the strict quality policy the default.** `check` and `build` now fail on unformatted code (Spotless with google-java-format AOSP), on Checkstyle findings, on deprecation, unchecked and rawtypes warnings, and on the [deprecated GameTest API check](#deprecated-gametest-api-check). A consumer that cannot take all of that in one go passes `-PstrictQuality=false`, which turns the whole policy off and leaves the three lints as warnings, or `-PstrictUnchecked=false`, which keeps formatting, Checkstyle and deprecation as errors and turns the unchecked and rawtypes lints off, so nothing is reported for them. The reusable workflows set neither property; the route that reaches every job is the project's `gradle.properties` (`strictQuality=false` or `strictUnchecked=false`), which the plugin reads on every Gradle invocation, including the release-preparation and client GameTest jobs. The `gradle_task` input, which carries Gradle tasks and arguments, exists in `reusable-mod-build.yml`, `reusable-production-gametests.yml` and `reusable-neoforge-gametests.yml` only, so it does not cover the release-preparation or client GameTest jobs by itself (the Modrinth and CurseForge workflows take a `gradle_task` that names their publish task). A project whose `gametest` source set exists also gets the film-only [recording source set](#film-only-code-in-the-recording-source-set) (`src/recording/java` and `src/recording/resources`), which is empty until used, compiles against everything a GameTest compiles against including the mod's own main and client classes, and is packaged into the production GameTest JAR.

## Migrating a mod's workflows to 3.8

3.8.0 removed the per-mod inputs of `reusable-mod-build.yml`, `reusable-client-gametests.yml`, `reusable-production-gametests.yml` and `reusable-multiloader-release.yml`. A caller that still passes one fails workflow validation. Each setting is now a key in the mod's `gradle.properties`, and every mod's `build.yml` and `release.yml` are the template's files.

| Removed input | `gradle.properties` key |
| --- | --- |
| `runner` | `ci_runner`, a JSON string or array such as `["self-hosted","minecraft"]` (default `"ubuntu-24.04"`) |
| `gradle_task` of the build | `ci_build_task` (default `build`) |
| `prepare_siblings` | `ci_prepare_siblings`, for example `BrainageLib@v2.0.0` |
| `prepare_baritone` | `ci_prepare_baritone=true` |
| `client_gametest_profile` | `ci_client_gametest_profile` |
| `publish_modrinth` | `ci_publish_modrinth` (default `false`) |
| `publish_curseforge` | `ci_publish_curseforge` (default `false`) |
| `additional_artifact_pattern` | derived: `<archives_base_name>-neoforge-*.jar` when the repo has a `neoforge` directory |
| `release_name` | derived: `<mod_name> <tag>` |
| `check_scripts`, `run_template_smoke` | derived: on only in `brainage04/ModernMinecraftModTemplate` |

The build also runs `scripts/conventions_check.py`: no `todo` or `notes` file at the repo root or in `docs/`, and the workflows, Gradle wrapper, `LICENSE`, `.editorconfig`, `.gitattributes` and `.java-version` match the template commit named in `scripts/conventions-template-ref`. A job that calls one of the reusable workflows may pass only the inputs and secrets that the workflow defines at the pinned version, and must pass all required ones. All calls in a repo pin the same version. The check also fails a mod whose root or `docs/` holds a Markdown file named with migration, moved, renamed, history, tombstone or replaces as a whole word, or a `docs/` copy of an MMC page (`MODRINTH.md`, `RELEASE.md`, `GRADLE_RUN_TASKS.md`, `CURSEFORGE.md`), or a `docs/` page with at most 3 lines of text outside headings and link targets that says it moved (has moved, moved to, now lives at, was renamed, replaced by, see instead). `CHANGELOG.md` is exempt. A mod that cannot match a file or needs to keep such a doc is listed with its reason in `scripts/conventions-exceptions.json`. A private repo lists its own in its `.github/conventions-exceptions.json` instead, for example `{"docs/RELEASE.md": "its own release steps"}`, and a public repo that holds that file fails the check. A mod that needs a dynamic client GameTest profile (a profile chosen by `workflow_dispatch` input or tag) keeps its own `build.yml` and is listed there.

Films on 3.8: a film that changes a [film profile](#film-profile) setting (`fov`, `cameraType`, `renderDistance`, `particles`, `hideGui`, `guiScale`) fails R6 unless it calls `allowSetting` for the stage or `allowSettingForTake` for the take. `endStage` with a hold and `showStepAndHold` now add the [minimum caption time](#shooting-a-recording) in every client GameTest that calls them, filmed or not (neither method checks for a film run), so a test that relied on a short hold or none gets longer. SimpleTPA's film is the one the 3.8.0 notes name. No other mod's film was checked for either change.

## Plugins

| Plugin (`io.github.brainage04.…`) | Apply to | Purpose |
| --- | --- | --- |
| `multiloader-mod-conventions` | root of a `common`/`fabric` mod, optionally with `neoforge` | **The standard entry point.** Configures the included modules with Architectury Loom and applies every plugin below except `fabric-mod-conventions` and `maven-central-publishing`. Adds the [vanilla dimension identity](#vanilla-dimension-identity-check), [tag identity](#vanilla-tag-identity-check) and [world height](#hardcoded-world-height-check) checks, the [deprecated GameTest API](#deprecated-gametest-api-check) check and the [client-only import](#client-only-import-check) check, to every module. |
| `fabric-mod-conventions` | single-loader Fabric project | Fabric Loom, project identity, standard dependencies and repositories, Java settings, side-aware source layout, access widener, sources JAR, `fabric.mod.json` expansion, license in the JAR, and the [vanilla dimension identity](#vanilla-dimension-identity-check), [tag identity](#vanilla-tag-identity-check) and [world height](#hardcoded-world-height-check) checks, plus the [deprecated GameTest API](#deprecated-gametest-api-check) and [client-only import](#client-only-import-check) checks. |
| `client-gametest-recorder` | Fabric project | `recordClientGameTest`: records client GameTests to MP4 on a graphics card, from the game's own picture and sound or from a screen grab and an audio sink. Adds the runtime helpers to the `gametest` source set. |
| `production-gametests` | Fabric project | Creates the `gametest` source set, the film-only [`recording`](#film-only-code-in-the-recording-source-set) source set, and runs GameTests against the packaged mod through Loom's production client and server. |
| `integration-gametests` | Fabric or NeoForge Loom project with a `gametest` source set | Named GameTest suites that run with extra mods (Maven artifacts or pinned Git commits) loaded, in their own source set and runs. |
| `workspace-dependencies` | any project | Prefers sibling checkouts' `build/local-repo` over Maven Central, and can share one dev-client `options.txt`. |
| `java-quality-conventions` | root project | Spotless (google-java-format, AOSP), Checkstyle with the [style checks](#style-checks-and-fixstyle) and javac lint as errors, under the [strict switches](#java-quality-switches); strict is the default, `-PstrictQuality=false` opts a project out, `-PstrictUnchecked=false` leaves unchecked and rawtypes as warnings. `fixStyle` adds `final` and `this.` to the sources. |
| `mod-publishing` | Fabric/NeoForge project | Opt-in GitHub, Modrinth and CurseForge release tasks around the Mod Publish Plugin. |
| `maven-central-publishing` | libraries only | POM metadata, signing and Central Portal upload. |

Plugins are resolved from `../MinecraftModConventions/build/local-repo` when present, otherwise from Maven Central. Consumers map each plugin ID to its module in `settings.gradle`; copy `pluginManagement` from ModernMinecraftModTemplate.

## Multi-loader mods

```gradle
plugins {
    id "io.github.brainage04.multiloader-mod-conventions" version "${minecraftmodconventions_version}"
}
```

Requires subprojects `common` and `fabric`; `neoforge` is optional. Required Gradle properties are `mod_id`, `mod_name`, `mod_version`, `maven_group`, `archives_base_name`, `java_version`, `minecraft_version`, `loader_version`, `fabric_api_version` and `minecraftmodconventions_version`. `neoforge_version` is required only when `:neoforge` exists. `mod_side` (`both`, `client` or `server`; default `both`) splits Fabric client sources for `both`, turns off Fabric production server GameTests for `client`, and sets the CurseForge environment.

For a Fabric-only shared-source project use `include 'common', 'fabric'` in settings. Root
`build`, `collectReleaseArtifacts` and `runAllGameTests` discover only the included loaders.
Fabric development/production integration suites and optional production-client tests remain
available; removing `:neoforge` does not remove those suites. A Fabric-only release omits
`additional_artifact_pattern` from `reusable-multiloader-release.yml`, which skips both
NeoForge publication jobs while retaining Fabric and GitHub publication.

- Shared GameTests go in `common/src/gametest/java` and `common/src/gametest/resources`; both loaders compile and package them.
- A server GameTest is a `public static void` method that takes only a `GameTestHelper`, marked with `@ServerGameTest`. The annotation is generated in `<maven_group>.gametest`, and takes `maxTicks` (20), `environment`, `structure` (`minecraftmodconventions:empty`), `padding` (1) and `skyAccess` as literal values. `generateSharedGameTests` writes what each loader needs from it: the delegates in `FabricServerGameTests`, which the GameTest mod's `fabric.mod.json` names once as `"fabric-gametest": ["<maven_group>.gametest.FabricServerGameTests"]`, and on NeoForge the registration and the `test_instance` files. A marked method in one loader's `src/gametest/java` runs only there. Without a marked method it writes nothing. A mark that cannot run, one in a nested class, or two tests with one name fails the build.
- Both loaders' `gametest` source sets also get the structure `minecraftmodconventions:empty`, 8x8x8 blocks of air (`minecraft:empty` is 1x1x1). Use it in test instances with `"structure": "minecraftmodconventions:empty"`; it is never packaged into the release JARs.
- The access widener is `<mod_id>.accesswidener` in `common` (or `fabric`); the NeoForge access transformer is `neoforge/src/main/resources/META-INF/accesstransformer.cfg`.
- Tasks that run one loader live in that loader's project under the same name on both; the root only has tasks spanning both loaders. Loom's development `clientGameTest` run is not created (there is no `:fabric:runClientGameTest`); client GameTests run in Loom's production client.

  | Task | Runs |
  | --- | --- |
  | `:fabric:runClient`, `:neoforge:runClient` | development client |
  | `:fabric:runServer`, `:neoforge:runServer` | development dedicated server |
  | `:fabric:runGameTest`, `:neoforge:runGameTest` | development server GameTests |
  | `:fabric:runProductionServerGameTest` | Fabric server GameTests against the packaged mod |
  | `:neoforge:runProductionServerGameTest` | NeoForge server GameTests against the packaged mod, on a NeoForge server installed with the official installer |
  | `:fabric:runProductionClientGameTest` | Fabric client GameTests against the packaged mod, in Xvfb |
  | `:fabric:recordClientGameTest` | the production client GameTests, recorded to MP4 |
  | `:fabric:runVanillaServerClientGameTest` | the production client GameTests against a plain vanilla server ([vanilla-server checks](#vanilla-server-checks)); not part of `runAllGameTests` |
  | `runAllGameTests` | every GameTest run, one at a time: `:fabric:runGameTest` and `:neoforge:runGameTest`, then each [integration GameTest suite](#integration-gametests)'s development runs, then the Fabric production server and client runs and `:neoforge:runProductionServerGameTest`, then each suite's production runs |
  | `collectReleaseArtifacts` | copies both loader JARs to `build/libs` |

  With `fabricClientGameTests = false`, `:fabric:runProductionClientGameTest` and `:fabric:recordClientGameTest` do nothing; with `neoForgeGameTests = false`, neither do `:neoforge:runGameTest` and `:neoforge:runProductionServerGameTest` (no server is installed). `runAllGameTests` leaves out `:fabric:runGameTest` and `:fabric:runProductionServerGameTest` for `mod_side=client` and with `fabricServerGameTests = false`. `common` has no loader: Loom still lists `:common:runClient`, `:common:runServer` and `:common:runClientRenderDoc`, but they do nothing useful; run the loader tasks instead.

  [docs/GRADLE_RUN_TASKS.md](docs/GRADLE_RUN_TASKS.md) lists every `run*` and `record*` task in one place.

  Every GameTest run loads a small Java agent (`writeTestServerAgent`), which also collects the messages for the [message check](#message-check). Minecraft's GameTest server waits for the disk on every write when it saves its world, and the agent turns that off. The world is still saved, and the next run starts with a new one.
- `:neoforge:runProductionServerGameTest` is the NeoForge counterpart of Loom's Fabric production server run (Loom's production run tasks only launch Fabric). `:neoforge:installProductionServer` runs the official installer for `neoforge_version` (resolved and cached by Gradle as `net.neoforged:neoforge:<version>:installer`) with `--install-server` into `neoforge/build/minecraftmodconventions/neoforge-server/<version>`, once per version. The run then starts that installation's own launcher arguments with FML's `GameTestServer` entrypoint, which runs every GameTest and exits with the number of failed required tests; any failure or crash fails the task.
  - The mod is the release JAR (`:neoforge:jar`, what `collectReleaseArtifacts` ships) plus `:neoforge:productionGameTestJar` (classifier `production-gametest`: the `gametest` source set, including `common/src/gametest` and `minecraftmodconventions:empty`), loaded as one mod through FML's `fml.modFolders`, so `@EventBusSubscriber(modid = <mod_id>)` classes in the GameTest source set register as they do in development. Both sit in `mod-under-test/`, not `mods/`.
  - Other mods the server needs (BrainageLib, Cloth Config, ...) are not taken from the development classpath: declare them in `:neoforge`'s `productionRuntimeMods`, as on Fabric. They go into `mods/`.
  - NeoForge only ticks GameTests outside production, so the plugin adds a generated `ProductionGameTestTicker` to the `gametest` source set that ticks them on a production GameTest server (it does nothing in development). `RegisterGameTestsEvent` is not posted in production; register test functions with `RegisterEvent` and `test_instance` data, as the template does.
  - Run directory `neoforge/build/run/productionServerGameTest` (log in `logs/latest.log`), JUnit-like report `neoforge/build/test-results/runProductionServerGameTest/TEST-gametest.xml`. The task's `jvmArgs` and `programArgs` (for example `--tests <mod_id>:some_test*`) add to the launch.

  ```gradle
  // neoforge/build.gradle
  dependencies {
      productionRuntimeMods "io.github.brainage04:brainagelib-neoforge:${rootProject.brainagelib_version}"
  }
  ```
- For `mod_side` `client` or `both`, [DevAuth](https://github.com/DJtheRedstoner/DevAuth) (`DevAuth-fabric`/`DevAuth-neoforge`, version `1.2.2` or the `devauth_version` property) is on the development runtime of both loaders (Loom's `localRuntime`). It is not in the JARs, publications or production runs, and stays inactive until you enable it (`-Ddevauth.enabled=true` or its config file). Turn it off with `devAuth = false`.
- `neoforge.mods.toml` can use `${minecraft_version_range}`, which the plugin computes from `minecraft_version` to match Fabric's `"minecraft": "~${minecraft_version}"`: from that version up to, not including, the next minor version (`26.2` → `[26.2,26.3)`, `26.2.1` → `[26.2.1,26.3)`, `26.3-pre1` → `[26.3-pre1,26.4)`). Any other shape, such as a weekly snapshot (`26w14a`), fails the build. Minecraft is bounded, and so is BrainageLib (brainage04's own library), whose range stops below its next major version because a major release may remove API (`">=3.0.0 <4.0.0"` in `fabric.mod.json`, `[3.0.0,4.0.0)` in `neoforge.mods.toml`, as in BrainageLib's [API guide](https://github.com/brainage04/BrainageLib/blob/main/docs/API.md#dependency)). On both loaders, the loader and every other library are open-ended (`>=x` in `fabric.mod.json`, `[x,)` in `neoforge.mods.toml`).

Turn off parts that don't apply:

```gradle
multiLoaderModConventions {
    fabricClientGameTests = true
    fabricServerGameTests = true
    neoForgeGameTests = true
    neoForgeClientGameTest = false  // true adds :neoforge:runClientGameTest
    publishing = true
    devAuth = true                  // default: true unless mod_side=server
}
```

### Unit tests and mutation tests

`junit_version` in `gradle.properties` adds JUnit Jupiter of that version, with parametrized tests, to the tests of `common` and `fabric`. A module that needs another version sets it in its own `gradle.properties`. A mod with [jqwik](https://jqwik.net) 1.10.2 stays on 5.14.4, because that jqwik is built on JUnit Platform 1.14. Without the property, `fabric` keeps the JUnit that `fabric-loader-junit` brings, which has no parametrized tests, and `common` has no JUnit.

`:fabric:pitest` runs [PIT](https://pitest.org) mutation tests on code in `common` and `fabric`. Apply the plugin without a version and name what to mutate:

```gradle
// fabric/build.gradle
plugins {
    id 'info.solidsoft.pitest'
}

pitest {
    targetClasses = ['io.github.brainage04.examplemod.ExampleSearch']
    targetTests = ['io.github.brainage04.examplemod.ExampleSearchTest']
}
```

The report is in `fabric/build/reports/pitest`. The task is not part of `check`.

### Icon in the NeoForge mod list

Set `iconFile` in `neoforge.mods.toml` to the mod's square icon, and leave `logoFile` out. NeoForge 26.3 calls `logoFile` deprecated and draws it as the wide banner above the mod's description. A mod that packages a banner names it in `bannerFile`.

### NeoForge client GameTest

NeoForge has no client GameTest framework. With `neoForgeClientGameTest = true`, `:neoforge:runClientGameTest` starts a real NeoForge client under Xvfb with the `gametest` source set, and `runAllGameTests` includes it. The mod's own subscriber in `neoforge/src/gametest/java` drives the client:

- It does nothing unless the system property `minecraftmodconventions.neoForgeClientGameTest` is `true`
- It opens the world `<mod_id>-client-gametest`, which each run starts without
- It logs `NEOFORGE_CLIENT_GAMETEST_PASS` after the last assertion and stops the client. A run without that line fails

### Integration GameTests

GameTests that need other mods loaded (a minigame the mod plugs into, a modpack it must work beside) go in a named integration GameTest suite instead of the ordinary GameTests, so those mods, their mixins and their game rules never reach the ordinary runs:

```gradle
multiLoaderModConventions {
    integrationGameTests {
        compat {
            filter = 'examplemod:compat_*'
            fabricMods.add('maven.modrinth:other-mod:1.2.0+fabric')
            neoForgeMods.add('maven.modrinth:other-mod:1.2.0+neoforge')
            gitMod('https://github.com/brainage04/OtherMod.git', '0123456789abcdef0123456789abcdef01234567')
        }
    }
}
```

- **Sources:** the source set named after the suite, on both loaders: `common/src/<name>/java` and `common/src/<name>/resources`, plus `fabric/src/<name>` and `neoforge/src/<name>` for loader-specific files. It compiles against the `gametest` source set (and so the mod and its shared GameTest helpers) and the suite's extra mods. Its `test_instance` data goes in `common/src/<name>/resources/data/<mod_id>/test_instance/`.
- **Its own mod:** the suite's output is packaged by `:<loader>:<name>GameTestJar` and loaded as a separate mod, so it carries its own `fabric.mod.json` and `META-INF/neoforge.mods.toml` (a mod id such as `<mod_id>_<name>_gametest`) declaring the extra mods it depends on. Its test functions are registered the way the ordinary GameTests register theirs (`RegisterEvent` on NeoForge, an entrypoint on Fabric); its classes are on the classpath of its own runs only.
- **`filter`** (required) selects the suite's GameTests: Fabric API's `fabric-api.gametest.filter` on Fabric and `--tests` on NeoForge. The suite runs with the ordinary GameTests on the classpath too; the filter keeps them out of its runs.
- **Extra mods from Maven:** `fabricMods` and `neoForgeMods` take Maven coordinates, resolved without transitive dependencies (list every mod the suite needs). Declare their repository in the loader module, as for any other dependency; for Modrinth's Maven:

  ```gradle
  // fabric/build.gradle and neoforge/build.gradle
  repositories {
      exclusiveContent {
          forRepository { maven { url = 'https://api.modrinth.com/maven' } }
          filter { includeGroup 'maven.modrinth' }
      }
  }
  ```
- **Extra mods from Git:** `gitMod(repository, commit)` builds a multi-loader mod that is not published: the root task `buildGitMod<Repository><short commit>` builds the release JARs with the repo's own `./gradlew collectReleaseArtifacts` at the full 40-character `commit`, on the JVM running the build and without its `ORG_GRADLE_PROJECT_` variables (credentials for its dependencies belong in the Gradle user home's `gradle.properties`), and gives each loader its JAR from `build/libs` (`<archives_base_name>-<version>.jar` on Fabric, `<archives_base_name>-neoforge-<version>.jar` on NeoForge). Every project on the machine shares the result: the read-only JARs stay in `<Gradle user home>/caches/minecraftmodconventions/git-mods/<commit>` and the clone is deleted. A second build of the same commit waits for the first. `<commit>.lock` beside the folder carries the time of the last use. A cleanup takes that lock before it deletes the folder. A build script that needs the JAR elsewhere calls `BuildGitModTask.register(project, new GitMod(repository, commit))` and reads the task's `releaseJarsDirectory`. The task runs plain `git`, which inherits the environment: the repo must be readable without credentials (a public repo or a local path) or through git's own environment configuration, which is how the reusable workflows clone a private repo (see [Workflows](#workflows)).
- **Tasks:** `:<loader>:run<Name>GameTest` (development, run directory `<loader>/build/run/<name>GameTest`) and `:<loader>:runProduction<Name>GameTest` (production server, run directory `<loader>/build/run/production<Name>GameTest`, report under `build/test-results/` on NeoForge). The production runs load the release JAR, the GameTest JAR, the suite's JAR and the extra mods; Fabric's also loads `productionRuntimeMods`, NeoForge's puts the suite and extra mods into `mods/` beside `productionRuntimeMods`. Every run starts with a fresh world. `runAllGameTests` runs them all; the Fabric runs follow `fabricServerGameTests` and the NeoForge runs `neoForgeGameTests`.
- **Ordinary builds:** `build` checks the suite's sources with Checkstyle without compiling them, so it never fetches or builds the extra mods; only the suite's own tasks do. The ordinary `gametest` source set, its runs and the release JARs never contain the suite or its extra mods.
- **CI:** `reusable-production-gametests.yml` runs `runAllGameTests`, which fetches and builds the extra mods itself; consumers add no job or input.

Outside the multi-loader conventions, apply `io.github.brainage04.integration-gametests` to a Fabric project with `production-gametests` (or an Architectury Loom project with a `gametest` source set and a `gameTest` server run) and declare the suites there with `mods` in place of `fabricMods`/`neoForgeMods` and sources in `src/<name>`. With `production-gametests`, each suite also gets `runProduction<Name>GameTest`, which `runAllProductionGameTests` includes. Suites run server GameTests in an unobfuscated (no-remap) Minecraft, without remapping the extra mods.

### Repositories

Every module gets only Maven Central, `https://maven.fabricmc.net/` (`net.fabricmc` groups), `https://maven.neoforged.net/releases/` (`net.neoforged` groups) and `https://maven.architectury.dev/` (`dev.architectury` groups); owned libraries (the conventions runtime, HudRendererLib, BrainageLib) come from Maven Central or a sibling `build/local-repo` (see [Workspace dependencies](#workspace-dependencies)). There is no `mavenLocal()` and no GitHub-release repository. A mod that needs another repository declares it in the module that declares the dependency, restricted to that dependency's group:

```gradle
repositories {
    exclusiveContent {
        forRepository { maven { url = "https://maven.shedaniel.me/" } }
        filter { includeGroup "me.shedaniel.cloth" }
    }
}
```

## Single-loader Fabric mods

Apply `fabric-mod-conventions` plus the leaf plugins you need. It requires the multi-loader properties minus `neoforge_version`, and uses this layout:

| `mod_side` | Main source layout | Client GameTests | Server GameTests |
| --- | --- | --- | --- |
| `both` | `src/main` plus `src/client` | yes | yes |
| `client` | `src/main` | yes | no |
| `server` | `src/main` | no | yes |

```gradle
fabricModConventions {
    repositoriesEnabled = true
    javaEnabled = true
    sourcesJarEnabled = true
    resourceExpansionEnabled = true
    licenseJarEnabled = true
    additionalFabricModJsonProperties.add("dependency_version")
}
```

Every option defaults to `true`. `fabric.mod.json` expansion fails on a missing or blank property.

## Vanilla dimension identity check

`fabric-mod-conventions` and `multiloader-mod-conventions` (in `common`, `fabric` and `neoforge`) register `checkVanillaIdentity` under `check`. It warns about the Java sources of the `main` and `client` source sets that compare with a vanilla dimension, writes each `file:line` to `build/reports/vanilla-identity.txt`, and names them in the build output:

- `Level.OVERWORLD`, `Level.NETHER` or `Level.END` (also through `ServerLevel`/`ClientLevel` or a static import) or a `BuiltinDimensionTypes` key, compared with `==`, `!=`, `equals(…)` or `is(…)`;
- such a key on the same line as `dimension()`, `dimensionType()` or `dimensionTypeRegistration()`, as in `matches(Level.NETHER, level.dimension())`.

Other uses of the keys, such as `server.getLevel(Level.END)`, and comparisons with a mod's own dimensions pass. GameTest and other source sets are not checked. The patterns are in `gradle-plugin/java-quality-conventions/src/main/resources/…/vanilla-identity-patterns.txt`.

A comparison is right when the feature is about that dimension by name. It is wrong when it stands in for a property
the game reads from data. A datapack dimension, or another mod's dimension, that behaves like this one needs the same
treatment in that case.

- **A property:** sleeping, water evaporating, fog, terrain. Read the data the game itself reads: environment attributes (`level.environmentAttributes().getValue(EnvironmentAttributes.BED_RULE, pos)`, `RESPAWN_ANCHOR_WORKS`, `WATER_EVAPORATES`, …), `level.dimensionType()` properties, tags and game rules. A bed asks the rule its own block gives (`AbstractBedBlock#getBedRule(level, pos)`), so a straw bed reads `STRAW_BED_RULE`. On the client, confirm the attribute is synced (`EnvironmentAttribute.isSyncable()`) or decide it server-side: `BED_RULE` and `STRAW_BED_RULE` are not synced (`EnvironmentAttributes.java:124-129`) and read their defaults on the client.
- **A place:** a Nether kill score, a dungeon theme per vanilla dimension, a command that lists the players in the Nether. The identity check is right.

Two examples from the fleet:

```java
// Place: ProceduralDungeon writes one theme per vanilla dimension, and the datagen for the Nether theme
// places its structures with the Nether's tags.
if (theme.dimension.equals(Level.NETHER)) { ... }

// Property, and wrong: baritone refuses a water-bucket fall in the Nether. Vanilla asks
// level.environmentAttributes().getValue(EnvironmentAttributes.WATER_EVAPORATES, pos)
// (BucketItem.java:122 in 26.3, :123 in 26.2, :124 in 1.21.11).
if (dimension() == Level.NETHER) return;
```

A mod that really targets one vanilla dimension, or a client mod with no synced rule to read, silences the line or the line above it:

```java
// vanilla-identity: the mod floods only the vanilla End
if (level.dimension() != Level.END) return;
```

The marker is optional. A marker without a reason does not silence anything and still warns. The warning prints only when the task runs: a second build with unchanged sources finds the task up to date, prints no warning and keeps the report from the last run.

## Vanilla tag identity check

`checkVanillaTagIdentities` runs over the same source sets as the dimension check and warns about a comparison or membership test of one vanilla block, item or biome that a vanilla tag also lists. It writes the hits and the tag to use to `build/reports/vanilla-tag-identities.txt`:

```java
if (block == Blocks.RED_BED) { ... }          // block tag #minecraft:beds
if (stack.is(Items.DIAMOND_SWORD)) { ... }    // item tag #minecraft:swords
Set.of(Blocks.RED_BED, Blocks.BLACK_BED)      // block tag #minecraft:beds
```

The identities come from the named Minecraft jars Loom builds for the project (`LoomGradleExtensionAPI#getNamedMinecraftJars` in the conventions plugins): the check reads their `data/minecraft/tags`, so the map always matches the version the mod compiles against instead of a list copied from one release. A tag only makes a hit when its name ends the identity id, ignoring a plural `s` and a leading `is_`: `beds` ends `red_bed`, `oak_logs` ends `oak_log`, `is_forest` ends `forest`. A list such as `beacon_base_blocks` or `bookshelf_books` mentions the identity for one use without naming it, and the check leaves the comparison alone. Tags that only classify a block for a tool, an enchantment, a spawn rule or a structure placement (`mineable/*`, `needs_*_tool`, `enchantable/*`, `has_structure/*`, …) are left out too, because replacing `block == Blocks.ICE` with the pickaxe tag would be wrong. Placing or giving a specific block is a place, not a comparison, and a list built from items (`List.of(new ItemStack(Items.ARROW))`) gives or displays them, so neither is reported. Type checks such as `instanceof BedBlock` are not covered: the tag data names block ids, and one class backs many ids.

The report names the tag id (`block tag #minecraft:beds`) rather than a Java constant, because 26.x moved many tags into `BlockItemTags` and a constant minted from the path would not compile there.

A comparison is right when the feature is about that particular block or item by name, and wrong when it stands in for
a property of the tag (`#minecraft:beds`, `#minecraft:swords`, `#minecraft:is_forest`, …) that a datapack can extend.
`// vanilla-tag: <reason>` silences the line or the line above it, and a marker without a reason still warns.

## Hardcoded world height check

`checkWorldHeight` warns about the literal build limits of the vanilla overworld: `-64`, `319` and `320` next to a `y` or a height name, and `0` or `256` next to a name that says what it holds. It writes the hits to `build/reports/world-height.txt`. It only reports a limit that is compared with, assigned to or passed as a height: `if (y < -64)`, `int maxY = 320;`, `new BlockPos(x, 320, z)`, `Math.min(320, y)`, and not `new BlockPos(x, 0, z)` or `int width = 256`.

A world's build limits come from its dimension type, so a datapack dimension can be 256 blocks tall or start at 0. `level.getMinY()`, `level.getMaxY()` and `level.getHeight()` answer for the level the code runs in, and `level.dimensionType().minY()` and `height()` when no level is at hand. `// world-height: <reason>` silences the line or the line above it, and a marker without a reason still warns.

## Deprecated GameTest API check

`fabric-mod-conventions` and `multiloader-mod-conventions` (in `common`, `fabric` and `neoforge`) register `checkDeprecatedGameTestApis` under `check` over every Java source set. It **fails** the build on `GameTestHelper#makeMockServerPlayerInLevel()`, which is `@Deprecated(forRemoval = true)` in 26.3 (`net/minecraft/gametest/framework/GameTestHelper.java:395` in the 26.3 sources) and deleted in a later release. A comment or a string literal about the method is not a call and does not fail the build. The check is part of the strict policy, so `-PstrictQuality=false` skips it along with Spotless, Checkstyle and the lints; `-PstrictUnchecked=false` does not.

A `@SuppressWarnings("removal")` or `@SuppressWarnings("deprecation")`, on a method, a class or a local declaration, hides a deprecated call from javac, so `-Werror` alone cannot fail on it; the check also reports every such annotation in the scanned sources. A suppression that is understood and still needed keeps a reason on the annotation's line or the line above it, `// deprecated-api: <reason>`; a marker without a reason still fails.

`GameTestHelper#makeMockServerPlayer(GameType)` (`GameTestHelper.java:372`) builds the same server player without joining it to the level, so it is not in the player list: chat, permissions and player-list lookups do not see it. A test that needs a joined player joins one through a supported API; BrainageLib's `testSupport` source set has `GameTestPlayer`, which joins a real player and keeps the clientbound packets.

## Client-only import check

`fabric-mod-conventions` and `multiloader-mod-conventions` (in `common`, `fabric` and `neoforge`) register `checkSideImports` under `check` over the `main` source set. It **fails** the build on an import of, or a fully qualified reference to, client-only code in a class that a dedicated server loads:

- `net.minecraft.client.*` and `com.mojang.blaze3d.*`, which the 26.3 server sources do not contain (`net/minecraft/client` and `com/mojang/blaze3d` exist only in the client tree),
- `net.fabricmc.fabric.api.client.*`, Fabric API's client modules, and `net.neoforged.neoforge.client.*`, NeoForge's client API,
- the mod's own classes under a `client` package: a package below `maven_group` with a `client` segment, such as `io.github.brainage04.magic_carpet.client`.

A name split by whitespace, a line break or a block comment counts as one name. A file is client code, and is never reported, when its `package` has a `client` segment (`...client`, `...mixin.client.gui`), or when it is a mixin that the mixin configs register only for a client: a class in a config's `"client"` array and in no `"mixins"` or `"server"` array of any config (Sponge Mixin applies `"mixins"` on both sides and `"client"` on a client only, `MixinConfig.java:858-866` in 0.8.7). Every `*mixin*.json` in any project's `src/main/resources` or `src/client/resources` counts, so a mixin in `common` that `fabric`'s and `neoforge`'s configs both list under `"client"` is client code, and one that either config lists under `"mixins"` is not. `src/client` of a split Fabric project, GameTest and recording sources are not scanned.

A NeoForge `@Mod(dist = Dist.CLIENT)` class lives in `neoforge/src/main`, which is not split, so it belongs in a `client` package (`<base>.neoforge.client`) to count as client code.

The message names each `file:line` and says to move the class into client code (a `client` package, or the `"client"` array of its mixin config) and a call into a client entrypoint (a `ClientModInitializer` on Fabric, a `@Mod(dist = Dist.CLIENT)` class on NeoForge), so shared and server initialization never reaches it. A comment or a string literal that names client code is not a reference.

The check belongs to the strict policy: `-PstrictQuality=false` skips it, `-PstrictUnchecked=false` does not. Every mod that applies either plugin gets it by default, whatever its `mod_side`, except `mod_side=client` mods, where the whole mod is client code and the task is skipped. `mod_side=server` mods get it too, so a client mixin in `common` fails there until it moves to a `client` package or a client config.

## Film setting check

`fabric-mod-conventions` and `multiloader-mod-conventions` (in `common`, `fabric` and `neoforge`) register `checkFilmSettings` under `check`. It **fails** the build on a write to a locked film setting in the `recording`, `gallery` and `gametest` source sets: every file under `src/recording` or `src/gallery`, and any file that names `ClientGameTestContext` or `FabricClientGameTest`, so server GameTests are not scanned. A write after the run has started changes the picture between two scenarios of one video, and a write before the first scenario repeats a value the shared film options (the `SHOWCASE` profile) already hold.

The locked settings are the film profile ids (`fov`, `fovEffectScale`, `bobView`, `damageTiltStrength`, `screenEffectScale`, `darknessEffectScale`, `notificationDisplayTime`, `autoSuggestions`, `showSubtitles`, `gamma`, `guiScale`, `renderDistance`, `simulationDistance`, `particles`, `chunkSectionFadeInTime`, `entityDistanceScaling`, `cloudStatus`, `biomeBlendRadius`, `ambientOcclusion`, `entityShadows`, `weatherRadius`, `attackIndicator`, `cameraType`, `hideGui`, `smartCull`) and the settings the profile does not hold: `mipmapLevels`, the chat options, time of day, weather, fog, shaders and resource packs. `film-setting-patterns.txt` lists the exact calls. A statement split over lines is joined first, so `client.options` / `.entityDistanceScaling()` / `.set(...)` is one hit, reported on the line of `.set(`. A helper that wraps a call hides its call sites, so the helper names used in the mods' recording code (`setTimeOfDay`, `setWorldTime`, `setDayTime`, `moveToTimeMarker`, `prepareDayClear`, `setHudHidden`) are patterns of their own. A helper with another name is reported once, at the command or option call inside it.

A hit is declared with `// film-setting: <reason>` on its line, the line above it or the line above the first line of a split statement, or with `ClientGameTestStages.allowSetting(context, "<id>", "<reason>")` or `allowSettingForTake` anywhere in the same file, where `<id>` and `<reason>` are string literals and the reason is not blank. Only the runtime form is checked at run time (R6), and only for film profile ids. The comment is the declaration for galleries, time, weather, fog, shaders and resource packs. A marker without a reason still fails. Delete a write instead when the shared film options already set the value.

The check also reports visible-action shortcuts inside a scene opened in the same block by `ClientGameTestStages.markStage`, `ClientGameTestRecorder.showStep` or `showStepAndHold`. These include constructing a screen with `setScreen`, pressing its button directly, sending a command instead of typing it, substituting a hit result and using a block directly. Put setup before the scene or after `endStage` or `endScenario`. A `film-setting` comment does not turn a shortcut into a player action. The source check does not follow calls into helpers; rehearse with `-Pfilm=true` for R20.

The check belongs to the strict policy: `-PstrictQuality=false` skips it.

## Style checks and fixStyle

`java-quality-conventions` adds these Checkstyle modules to the strict policy. Each fails the build for every finding, as do `MethodName` and the older modules (`AvoidStarImport`, `UnusedImports` and the others).

| Module | What it checks | Findings in the fleet | Mods |
| --- | --- | --- | --- |
| `FinalParameters` | `final` on constructor and method parameters with a body. Interface methods (default and static ones too), abstract methods and record components are exempt. | 9152 | 26 |
| `FinalLocalVariable` | `final` on a local that is never reassigned. An enhanced-for variable is exempt, because `fixStyle` cannot add it. | 8775 | 26 |
| `RequireThis` | `this.` on instance fields and instance method calls, in every class. Static members never take `this.`. | 6243 | 25 |
| `NeedBraces` | braces on `if`, `else`, `for`, `while` and `do`. | 1491 | 17 |
| `IllegalImport` | no nullability annotation from `org.jspecify`, `org.checkerframework`, `androidx.annotation`, `edu.umd.cs.findbugs.annotations`, `org.eclipse.jdt.annotation`, and no `javax.annotation` or `jakarta.annotation` `Nullable`, `Nonnull` or `CheckForNull`. `org.jetbrains.annotations` is the one to use. | 31 | 7 |
| `TypeName` for enums | an enum with constants is named `Enum...`. An empty enum of static utilities keeps its utility name. | 71 | 19 |
| `TypeName` for interfaces | an interface is named `I...`, `...Extension` or `...Mixin`. | 71 | 18 |
| `ConstantName` | a `public static final` field is `UPPER_SNAKE_CASE`, or `modid$UPPER_SNAKE_CASE` in a mixin. A private, protected or package-private one is exempt, so a private static service object such as `logger` stays lower camel case. | 9 | 3 |
| `MemberName` | an instance field is lower camel case, or `modid$name` for a mixin member. | 1 | 1 |
| `StaticVariableName` | a non-final static field is lower camel case, or `modid$name` for a mixin member. | 17 | 4 |
| `MethodName` | a method is lower camel case, `modid$name` or `target$purpose`. `__init__$tail` is allowed. | 0 | 0 |
| `MagicNumber` | a number other than -1, 0, 1 and 2 in the `main` and `client` sources is named by a constant. A field constant, an annotation argument and the numbers of `hashCode` are exempt. | 1443 | 21 |
| `IllegalToken` | no `assert` in the `main` and `client` sources, because the JVM skips it unless it runs with `-ea`; check the input and throw. | 0 | 0 |

The counts are findings in the `src` trees of the 26 checkouts that apply a conventions plugin, at their `HEAD` on 1 Dec 2026, all source sets. Three things are not checked: an enum constant's case, `final` on a field, and the difference between a utility interface and any other interface, so the interface check flags every interface that is not named `I...`, `...Extension` or `...Mixin`.

`./gradlew fixStyle` runs six OpenRewrite recipes from `org.openrewrite.recipe:rewrite-static-analysis` and `rewrite-java` on every source set, then `fixStyleResidual`, then `spotlessApply`: `ExplicitThis` adds `this.` to instance field and method references, `FinalizeLocalVariables` and `FinalizeMethodArguments` add `final` to a local and a parameter that are never reassigned, `FinalizePrivateFields` adds `final` to a private field that is never reassigned, and `NeedBraces` adds the braces. `RemoveUnusedImports` replaces a star import with the imports of the names the file uses, and drops unused imports. `fixStyleResidual` then runs Checkstyle on the rewritten sources and inserts the `final` and `this.` it still reports, such as the `final` of a local that is assigned after its declaration and the `this.` of a field that is the receiver of a field access (`peer.total`). Reassigned parameters, identifiers that need renaming and illegal nullability imports require manual correction. A local that the code reassigns needs no `final`. The task compiles the sources first, so the project has to build. The OpenRewrite plugin comes with `java-quality-conventions`, and the recipe module downloads when the task first runs. `rewrite-static-analysis` is under the Moderne Source Available License, the OpenRewrite core under Apache 2.0.

## Code conventions check

`fabric-mod-conventions` and `multiloader-mod-conventions` register `checkCodeConventions` under `check` over the `main` and `client` sources. It reads `mod_id` and writes the hits to `build/reports/code-conventions.txt`. The rules, and the fleet's findings in the `main` and `client` sources of the same 26 checkouts:

| Rule | What it reports | Findings | Mods | Fails |
| --- | --- | --- | --- | --- |
| `MIXIN_MEMBER` | a field or method that a `@Mixin` class adds without `@Unique` or without the `modid$` prefix. `@Shadow`, `@Accessor`, `@Invoker`, `@Overwrite`, `@Override` members, constructors and injection callbacks are exempt. The prefix is the `mod_id` with every character a Java name cannot hold, such as a hyphen, turned into `_`. | 44 | 6 | the build |
| `INJECTOR_NAME` | an injection callback (`@Inject`, `@Redirect`, `@ModifyArg`, `@ModifyArgs`, `@ModifyVariable`, `@ModifyConstant`, `@ModifyExpressionValue`, `@ModifyReceiver`, `@ModifyReturnValue`, `@WrapOperation`, `@WrapWithCondition`, `@WrapMethod`) that is not named `target$purpose`, such as `update$head`, `handleLogin$tail` or `__init__$tail`. `modid$purpose` is reported too. | 83 | 15 | the build |
| `EXTENSION_MEMBER` | a method of a top-level `...Extension` interface without the `modid$` prefix. | 0 | 0 | the build |
| `STRING_ID` | a string with an uppercase letter, a hyphen or a space where an internal id is built: the path of `Identifier` (or `ResourceLocation`) `fromNamespaceAndPath`, `withDefaultNamespace`, `parse`, `tryParse`, `tryBuild`, `withPath`, `withPrefix` and `withSuffix`, the first argument of `id(...)`, `setId(...)` and `withId(...)`, and a constant or field named `*_ID`, `*Id` or `id`. `MOD_ID` and `modId` may keep a hyphen. | 0 | 0 | the build |
| `CONFIG_KEY_TEXT` | text shown to players that names a key of the mod's own config file: the text of a chat message or a help line, or a value in `assets/*/lang/*.json`. | 2 | 1 | the build |
| `BOXED_COLLECTION` | `List`, `Set`, `Map`, `Deque` and the other `java.util` collection types with an `Integer`, `Long`, `Double`, `Float`, `Short` or `Byte` type argument: a Fastutil candidate (`Int2ObjectMap`, `Object2IntMap`, `IntList`, `LongSet`). | 34 | 11 | never |

`SETTING_NAME` checks `assets/<modid>/lang/en_us.json` across modules. Give each config field with a `@SerializedName` a `config.<modid>.<key>` name and each `GameRuleSet` rule a `gamerule.<modid>.<rule>` name. For example, `config.simpletpa.auto_accept` could read `Auto Accept`.

`CONFIG_KEY_TEXT` reads the keys from classes and records whose names end in `Config` or `Settings`. It uses `@SerializedName` when present and the field name otherwise. Use the name in chat, command replies, help and language files. A help line can show a key in `/<command> config` before the first ` - `, but not in the description. Log calls, exceptions and annotations may name keys. A key like `enabled` that is also an English word counts only in quotes. The scanner follows constants and helper calls but cannot resolve an object lookup such as `setting.key()`.

Every rule but `BOXED_COLLECTION` fails the build. `BOXED_COLLECTION` only ever warns, because the check cannot tell a hot loop from start-up code. `// convention: <reason>` on a line, or on the line above it, silences it, and a marker without a reason still reports. The check does not cover the identifiers of a mod's own settings or category frameworks, only the calls and names above. It matches simple names and does not resolve types, so a class of the mod that is called `Identifier` or `List` is read as the library class.

## Java quality switches

Strict quality is on by default: `spotlessCheck`, Checkstyle, the [deprecated GameTest API check](#deprecated-gametest-api-check), the [client-only import check](#client-only-import-check), and `-Werror` on the three javac lints this library enables, so a deprecated API call, an unchecked cast and a raw type each fail the build.

| Property | Default | What it controls |
| --- | --- | --- |
| `strictQuality` | `true` | The whole policy: `spotlessCheck`, Checkstyle, `checkDeprecatedGameTestApis`, `checkSideImports` and `-Xlint:deprecation`, `-Xlint:unchecked` and `-Xlint:rawtypes` as errors. `false` turns all of it off and leaves the three lints as warnings. |
| `strictUnchecked` | `true` while strict quality is on | The unchecked and rawtypes lints as errors. `false` keeps formatting, Checkstyle and the deprecation group, and does not enable the unchecked and rawtypes lints at all, so nothing is reported for them. |

```shell
./gradlew build                              # strict, the default
./gradlew build -PstrictQuality=false        # nothing enforced, three lints as warnings
./gradlew build -PstrictUnchecked=false      # no unchecked/rawtypes errors
./gradlew fixStyle                           # add final, this. and braces, then format
```

javac's `-Werror` promotes every enabled warning and has no per-category severity, so the switches decide which lints are enabled. With `strictQuality` on and `strictUnchecked` off, the unchecked and rawtypes lints are not enabled, so that build does not show them; the all-off build shows all three as warnings.

The defaults are the constants `DEFAULT_STRICT_QUALITY` and `DEFAULT_STRICT_UNCHECKED` in `JavaQualityConventionsPlugin.java`, and `uncheckedDefault(strictQuality)` ties the unchecked group to the master switch, so `-PstrictQuality=false` cannot leave it on. A project that cannot take unchecked or rawtypes errors, such as one whose Minecraft generics have no mechanical fix, passes `-PstrictUnchecked=false`.

## Workspace dependencies

```gradle
workspaceDependencies {
    siblingMaven("HudRendererLib") {
        coordinate.set("io.github.brainage04:hudrendererlib:${hudrendererlib_version}")
    }
}
```

The sibling repository (`../<name>/build/local-repo` by default; override with `siblingDirectory` or `localRepository`) serves only that module and is checked before Maven Central. Publish a sibling with `./gradlew publishAllPublicationsToLocalRepository`.

To give every dev client the same keybinds and video settings, set this in `~/.gradle/gradle.properties`:

```properties
minecraftmodconventions.devClientOptions=/path/to/options.txt
```

The file is copied into the client run directory before every `runClient` launch, overwriting changes made in-game. Automated client launches never use it.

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
| `maxFps`, `enableVsync`, `inactivityFpsLimit` | `30`, `false`, `"minimized"` | the capture rate (`60` by default), `false`, `"minimized"` |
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

- `showcase` is used for a run `recordClientGameTest` launched, which it marks with the recording start signal it passes the client (`CLIENT_GAMETEST_RECORDING_START_SIGNAL`), and for a run that names the recorder's private PulseAudio sink (`GTR_RECORDING_AUDIO_DEVICE`, as an x11grab take does); `test` otherwise, including runs that only bring their own display (`GTR_RECORDING_MANAGED_XVFB=true`). A game take names no sink, and its sound comes from its own loopback device rather than from one.
- Client GameTests see the `overrideWidth` x `overrideHeight` window whatever the display size, so the GUI scale and layout are the same in every run of a profile. A `showcase` recording is always 1920x1080 at `guiScale` 3, a 640x360 GUI, whatever size its recorder display is. On a card display the capture starts at the window's own origin, so the frame holds the window wherever vanilla centers it, and a display too small for the window, or a window that does not lie wholly on it, fails the recording rather than shrinking that standard. The same test's `test` run uses an 854x480 window at `guiScale` 2 (427x240). A test that depends on screen coordinates or text wrapping can behave differently while recorded.
- On Linux, every automated client launch (production and development client GameTests, every Loom run task with `GameTest` in its name on `:fabric` and `:neoforge`, and the recorder) sets `SDL_VIDEO_DRIVER=x11` and removes `WAYLAND_DISPLAY`. Minecraft 26.3 opens its window through SDL3, which otherwise prefers a Wayland desktop over `DISPLAY` (Xvfb). Interactive runs such as `runClient` are left alone.
- With `client-gametest-recorder` and `production-gametests` both applied (`multiloader-mod-conventions` applies them), the runtime helper joins the client. With the runtime helper, in a client GameTest that is no film, and whose server runs in the client's own process, a tick starts only once the packets sent before it have arrived, on both sides. So a wait of a fixed number of ticks means the same on a busy machine. This holds from the moment the player is in the world, and not against a vanilla server in another process. When the connection delivers nothing for 10 seconds, the test fails with its name.
  - **Not tested any more:** such a test no longer meets late packets by chance, so it does not show what a slow connection does to the mod. A test for that, such as one that compares the client with the server while both play on, runs its steps in `ClientGameTestPackets.allowLatePackets`.
  - **Still up to the test:** a packet that code drops or fills with wrong values does not end the wait with a failure, because a mod may cancel a packet on purpose. A test finds it by comparing the two sides.
  - The test's own dedicated server gets 60 seconds to start.

With `client-gametest-recorder` and `production-gametests` both applied, the runtime helper joins both client runs, and each launch has a startup deadline: the client must finish loading (the point where its GameTests start) within 300 seconds. Otherwise the task stops the client and every process it started (`xvfb-run` and its `Xvfb` included) and fails with a message naming them. Change the deadline with `clientGameTestRecorder.clientStartupTimeoutSeconds` or the Gradle property `minecraftmodconventions.clientStartupTimeoutSeconds`.

With both plugins applied, a launch that ends before the client finished loading fails as well, whatever its exit code, with a message saying so (the launch's own failure is its cause): a client that cannot open its window (no display, or no working graphics driver under Xvfb) exits without running any GameTest.

## Client GameTest rules

A client GameTest films a player playing, so everything it does must be something a player can do with a keyboard and a mouse. These rules apply to every client GameTest in every mod, recorded or not, and a review checks them.

### Only what a player can do

- **Vanilla reach.** A break, place, use, ignite or attack happens within the reach a survival player has: 4.5 blocks to a block, 3.0 to an entity (`Player.DEFAULT_BLOCK_INTERACTION_RANGE`, `Player.DEFAULT_ENTITY_INTERACTION_RANGE`). A test never raises `BLOCK_INTERACTION_RANGE` or `ENTITY_INTERACTION_RANGE`, neither its base value nor with a modifier, and never calls `gameMode.destroyBlock` or `gameMode.useItemOn` on the server to get around a range.
- **The crosshair.** The player turns to the target first, and then breaks, places, uses, ignites or attacks the block or entity its crosshair is on. Never something beside the player, behind it, or further away than reach. Two stages of one tree are fine; a swing at the air next to the tree is not.
- **Real input.** Break and attack with the attack key, use with the use key, walk with the movement keys. Turning the player's rotation is what a mouse turn does, and the client sends it with its next tick; the keys are real presses, held for as long as a player would hold them.
- **Server-side calls are for what the camera never shows**: building the scene, spawning entities and items, game rules, time and weather, and teleports between stages before the filmed part of that stage starts.

`ClientGameTestPlayerActions` in this library does all of that, and fails a test that breaks the rule instead of recording something a player could not do. The guard behind `mine`, `useOnBlock` and `attackEntity` requires the crosshair hit to be the test's target, the target to be inside vanilla reach, and both interaction-range attributes to be untouched; it names what was wrong when it fails.

**R20 also watches what the client actually sends during a filmed stage or caption span.** Use, pick and mining must target the block under the crosshair at that moment, even when the mod acts without a GameTest helper. Use must hit the same face. A missed ray is not a block hit. Cancelling mining may refer to the old block. To open Key Binds, press Escape and click Options, Controls and Key Binds with `ClientGameTestMouse.click`. A direct `setScreen` or a button callback is not a click. Type player commands with `ClientGameTestCommands.typeCommand`; the chat must have drawn the submitted line. A real click on a command link is also visible. An unrelated key, a suppressed reply or `allowInstantText` cannot excuse a direct command.

Set up the world outside the stage. For a visual test fixture with no player route, `allowHiddenChange` can name `screen <fully qualified class name>` or `console /<exact command>` and explain why. Neither allowance covers a wrong block, a jump to Key Binds or a hidden player command. These checks fail the scene at its end; they do not cancel packets or run in ordinary, non-film client tests.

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

To use an unreleased build of this library, publish it into a sibling checkout's local repository and point the mod at that repository:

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

and pin `minecraftmodconventions_version` to the version that repository holds (`gradle.properties`' `mod_version` of that checkout). `publishAllPublicationsToLocalRepository` publishes the runtime library and every Gradle plugin under it, so the plugin repositories in `settings.gradle` find the same build.

### A positive case and a negative case

Every positive case has a matching negative case in the same suite, showing the difference: the feature turned off, the wrong condition, or a vanilla server that lacks the mod. Where the difference is visible on screen, the recording shows the negative case right before its positive case (rule 1 of [Shooting a recording](#shooting-a-recording)). A positive case that asserts nothing about the wrong condition does not count.

### Shooting a recording

Every mod's recording is reviewed in the same format, so every recorded client GameTest follows these seven rules, and a review checks them.

1. **Negative, then positive, per scenario.** Each scenario shows about 2 seconds with the feature or rule off, then about 2 seconds with it on, and then the next scenario starts. A recording never shows all the positive cases first and the negative cases at the end.
2. **No setup and no filler on screen.** The test world is built before the recording starts: the test loads a saved NBT structure or a saved world, as BrainageMinigames does with its pre-built test world. No `/fill`, block placing or other building happens on camera, and the test carries no setup code for it. With the [dedicated-server harness](#dedicated-server-harness), the test places the structure in `beforeJoin`, which runs before the recording starts. When a scenario ends, the player teleports straight into the next one.
3. **No needless camera moves.** The player looks at the scenario's target from the scenario's first frame. It does not turn after its last input (R22), and it neither walks nor turns in between unless the scenario needs it (R24). Each scenario starts where and how the one before it started, so two that belong together look it (R25).
4. **Captions describe what the mod does.** Captions and every other text on screen say what the mod does in the scenario, never what was removed or changed, such as "the 10 tick wind-up is gone". They use plain prose: short sentences, with the thing acting as the subject. `showStep` and `showStepAndHold` fail a caption that contains "no longer", "anymore", "is gone", "are gone", "has changed" or "have changed", or "was", "were", "has been" or "have been" followed by "removed", "changed" or "replaced".
5. **A mod that changes hit timing hits often.** This rule applies only to a mod that changes hit timing. Its recording lands a hit at least every 5 ticks, ideally every 2, with real attack-key presses (see [Real input](#only-what-a-player-can-do)). The mod's own rules make that possible: AcceleratedDamage's damage scenarios turn on its game rules `accelerateddamage:disable_attack_cooldown` and `accelerateddamage:disable_i_frames`. A hit is damage that lands on the target, so the negative case, with the mod's rule off, lands fewer. Every other mod films vanilla attack timing, and this rule does not apply to it.
6. **A performance overlay.** Every recording shows a small panel with the server's ticks per second and milliseconds per tick, the client's Java heap and, in a game capture, the FPS, so a review can tell a stutter in the game from one in the capture. FPS counts the frames that the game drew in the last second of the film, as F3 does for the last second of real time. A repeated or dropped frame lowers it, and a still view doesn't. The recording helper draws it while the recorder captures the client, so no mod adds code for it, and a plain test run does not show it. The last three rows name the mod with its version, the versions of Fabric Loader and Fabric API, and the Minecraft version, all read from the running game. Each line has its name on the left and its value on the right. It sits in the top-right corner, right under the caption panel at its tallest (from y 46 of the 640x360 GUI under a title card). The other corners hold the mods' own HUDs, chat and the hotbar. `scripts/trim_stages.py` draws the stopwatch over the top-left corner afterwards, from 5, 5 to 53, 21 of the same GUI, so a film places its own HUD below that. A test whose HUD needs that place moves the overlay with `ClientGameTestRecorder.placePerformanceOverlay(context, PerformanceOverlayPlacement.BOTTOM_LEFT)` (or `TOP_LEFT`, `BOTTOM_RIGHT`), or hides it for a stage with `HIDDEN`. `startRecording` puts it back under the captions, `BOTTOM_LEFT` rises above the chat input while the chat screen is open, and `BOTTOM_RIGHT` stays above the keystrokes. The panel leaves out the render rate and the frame time of the recording machine, which say how fast it rendered and not how the film plays. The metadata keeps both. The frame time runs from the start of the frame's render to the end of its blit to the window. Client ticks, packet handling and the wait for the frame cap fall outside it, so a stall in a client tick shows only in the frame rate. `MSPT` is the time of the last finished tick, and `Minimum MSPT` and `Maximum MSPT` are the shortest and the longest tick of the last second. `TPS` says whether the server's own ticks kept up with its tick rate over the last second. Each tick counts as at least one tick slot, and TPS is at most the tick rate the server runs at, so a test that lowers the rate with `/tick rate 4` reads `TPS 4.0` without any lag. All of them come from the time the server records for each tick. Time the test holds the game between ticks lowers the frame rate, not the TPS. A client GameTest runs the client and the server in lockstep, so during a long server tick the picture freezes on the frame before it. Once the tick ends, `Maximum MSPT` shows its length and TPS stays lower for a second. The server numbers come from the singleplayer server or from the dedicated server the [harness](#dedicated-server-harness) runs. They read `TPS -` on any other server and `TPS - (paused)` while the singleplayer game is paused. The metadata keeps the frame rate's mean and minimum, the frame time's median, 95th percentile and maximum, the mean and peak milliseconds per tick, the lowest ticks per second and the peak heap, as the `perf*` values in `boundaries`. `perfTpsMinPerSecond` and `perfMsptMaxPerSecond` list, for each second from the first world tick, the lowest ticks per second and the highest `Maximum MSPT` the overlay showed in it, with `-` for a second without a server reading. Both cover the second before each reading, so a stall shows in the second it ends and in the next. A mod that removes MMC's caption HUD element gets no overlay and no `perf*` values, because the overlay is drawn and sampled inside that element.
7. **Every action is visible.** Whatever changes in a scene, the viewer sees the player do it: a key on the keyboard, a typed command, or a click on a screen. A script never changes a setting, a gamerule or anything else behind the picture's back while a scene runs, and sets up between scenes instead. R20 fails a hidden change. A film has one client, so a second player's own command counts as visible when the picture shows the chat line `<name> /command` before the command runs. Where the film cannot show the cause, `ClientGameTestStages.allowHiddenChange(context, name, reason)` allows that one change.

### The recording standard

Every recording is 1920x1080 with GUI scale 3, a 640x360 GUI (`ClientGameTestOptions` sets it and the [film profile](#film-profile) holds it, so a film that changes it fails R6), with the caption panel in the top right corner 5 pixels from the edge, and above the keyboard while a config editor is open. The panel moves below the status effect icons in every frame that draws them (`EffectIcons`). A recording draws the panels and the keyboard over everything but a tooltip (`FilmTooltip`) and the cursor, so an open menu does not darken them. It wraps its text at spaces and can be as wide as leaves room for the stopwatch and a performance overlay of the same width: 286 pixels in a 640x360 GUI (`FilmClock.mostPanelWidth`). The performance overlay at the top left has the same limit. The stopwatch stands 5 pixels right of the overlay's corner. `scripts/film_clock.json` holds the stopwatch's size for both the recorder and the script that draws it. A block of text wraps onto at most 4 lines (`MAX_BLOCK_LINES`) and ends in an ellipsis past that. On a display that already has the card, the client's window is that same 1920x1080, which vanilla centers on the display (`Window.java:118-119` in the 26.3 sources), and the capture starts at the window's own origin and size, which the recording helper reports from inside the client, so the frame holds the window and not a band of desktop. The recording fails when the display is smaller than 1920x1080, or when the window is not that size or does not lie wholly on the display, naming the sizes involved. Game sound is on at 0.7 master volume with background music off, and the recording fails without it. The same panel position and scale in every mod is the point: a viewer switching between videos sees the same overlay.

A test can also show a table panel at the left edge, under the performance overlay, with `ClientGameTestRecorder.showTable` and remove it with `ClientGameTestRecorder.clearTable`. It uses the caption panel's background, padding, line gap and fonts, with a cyan header line, a gray column-heading row, white body rows and an optional status line in green (good) or red (bad). Every column is left-aligned. In a table of two or more columns, any spare width inside the panel spreads evenly across the gaps between columns, so the last column's widest cell ends at the inner right edge. A single column stays at the left edge. With the overlay hidden or in another corner, the table starts at the top, or below the stopwatch if it is too wide to fit beside it.

### Faster client GameTests

`-Dminecraftmodconventions.clientGameTestTicksPerSecond=100` in `productionGameTests.clientJvmArgs` runs the client and its server at up to 100 ticks per second. Each tick stays one step of the test, and `ClientGameTestWaits.holdFor` waits the same number of ticks. A recording, a film rehearsal and the vanilla server run ignore it. Leave it out for a mod whose tests measure a rate or real time.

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
| `biomeBlendRadius` | 0 (launch) | Every film blends biome colors the same way. |
| `ambientOcclusion` | true (launch) | Every film lights block corners the same way. |
| `entityShadows` | true (launch) | Every film draws entity shadows the same way. |
| `weatherRadius` | 5 (launch) | Every film draws rain and snow out to the same distance. |
| `showSubtitles` | true (launch) | Every film names the sounds that it plays. The rows start above the keyboard and the mouse (`FilmSubtitles`), and R7 fails a take in which they reach the caption, a table, the keyboard or the mouse. |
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

A recording and a film rehearsal (`film = true`) draw no atmospheric fog, in every mod, with nothing for a film to call. `RecordingFogRendererMixin` notes which fog environment `FogRenderer.setupFog` ran (the first that applies, in the order lava, powder snow, blindness, darkness, water, atmospheric) and, when it was the atmospheric one, pushes the environmental, render-distance, sky and cloud fog distances out of reach (`Float.MAX_VALUE`, the value of the game's own empty fog buffer). That removes the fog a dimension and biome set through the `fog_start_distance`, `fog_end_distance`, `sky_fog_end_distance` and `cloud_fog_end_distance` environment attributes, the rain fog, and the fog at the render distance. The fog color is left alone. Underwater, lava, powder snow, blindness and darkness fog stay, because a film can show them on purpose.

The recording view's four mixins sit in their own config, `minecraftmodconventions.recording-view.mixins.json`, which `RecordingViewMixinPlugin` applies only in a film, a rehearsal, or a run started with `-Dminecraftmodconventions.recordingView=true` (a tool that renders its own pictures). A player's client loads none of them: it keeps its fog and every chunk section and pays nothing per block or frame. A NeoForge mod lists the four mixins in a mixin config of its own with `RecordingViewMixinPlugin` as its `plugin`. GitHub's build runs the fixture `test-fixtures/recording-view` only as a plain client (`./gradlew recordingViewFixture`). Before a release, record it on a host with an NVIDIA card: `./gradlew recordingFixture`.

### Date

In a client GameTest, a film or a gallery the game sees 15 June, so chests are no presents from 24 to 26 December. `FixedCalendar` answers for `SpecialDates.dayNow` and for the item models that ask for the date (`LocalTime`). A recording or gallery stops at its start when the game sees Christmas or Halloween all the same, as a recording on NeoForge does, where the date is not fixed.

### Vertical clip

`RecordingView.clipBelow(y)` draws no block, fluid or block entity below the height `y` in a recording or a film rehearsal, so a structure on the nether roof is shot without the nether under it, and it builds nothing for a chunk section wholly below `y`. `RecordingView.clearClip()` ends it. The clip also ends when the recording stops and when the client leaves its world. A request takes effect on the next client tick, which rebuilds the chunk sections already drawn (`LevelExtractor.allChanged`), so a frame never sees two clips.

- `RecordingRenderSectionRegionMixin` makes `RenderSectionRegion.getBlockState`, `getFluidState` and `getBlockEntity`, which `SectionCompiler.compile` reads for a section and its neighbors, return air, no fluid and no block entity below the clip. A block at `y` is drawn and the faces on the clip are drawn as faces next to air.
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
| `ClientGameTestWaits.waitForChunkWindow(context, radius, timeoutTicks)` | Polls the client's chunk cache until every chunk in a circle of `radius` chunks around the player is fully loaded; pass the server's view distance minus two. |
| `ClientGameTestWaits.waitForRenderSettled(context, idleTicks, timeoutTicks)` | Until the renderer has finished every chunk mesh for that many idle ticks. |
| `ClientGameTestWaits.waitForRegionLoaded(context, minChunkX, minChunkZ, maxChunkX, maxChunkZ, timeoutTicks)` | The same for a rectangle a camera looks at. |
| `ClientGameTestWaits.waitForServer(context, server, condition, timeoutTicks, description)` | Until the server satisfies a predicate, for state the client's own copy does not prove, such as the drops after a break. |
| `ClientGameTestWaits.holdFor(context, millis)` | Waits by the clock, as the film runs, not by ticks, which run slower under load. |
| `ClientGameTestRecorder.showStepAndHold(context, id, title, subtitle, holdTicks)` | The caption and its shot length in one call: what is left of the [pacing rule](#pacing) for the text on screen, or `holdTicks` when that is longer. |
| `ClientGameTestRecorder.showStep(context, id, title, subtitle, detail)` | The caption with a third block under the subtitle for numbers that change while the step runs. The panel wraps every block and stays right of the stopwatch. |
| `ClientGameTestRecorder.placePerformanceOverlay(context, placement)` | Moves the [performance overlay](#shooting-a-recording) to another corner, or hides it with `HIDDEN`, until the next call. |
| `ClientGameTestRecorder.keepCaptionBelow(context, top)` | Keeps the caption at least `top` GUI pixels from the top, for a scene that shows the F3 text there. 0 puts it back. |
| `ClientGameTestRecorder.performanceOverlayBottom(context)` | The bottom edge of the performance overlay in GUI pixels, or 0 while there is none, for a mod whose own HUD goes below it. |
| `ClientGameTestRecorder.showTable(header, columns, rows, status, statusGood)` | Shows a table panel at the left of the recording HUD, under the performance overlay, replacing any earlier table. Safe to call from the server thread without a `ClientGameTestContext`. |
| `ClientGameTestRecorder.clearTable()` | Removes the table panel. Safe to call from the server thread without a `ClientGameTestContext`. |
| `InputOverlay.setOnLeft(boolean)` | Puts the keyboard in the bottom left corner until the film ends, for a mod whose own HUD is at the right. At GUI scale 3 it covers the offhand slot there, so R7 fails a scene that shows an item in it. |
| `InputOverlay.setEnabled(boolean)` | Turns the keyboard of the [input overlay](#input-overlay) on or off for the rest of the run. The cursor stays. |

Each wait fails the test naming what was still missing, so a frame is never filmed half-built.

#### Pacing

A scene runs for one second before its first input and for one second after its last. An input is a press, a release, a typed character, a chat line, a turn or a cursor move. A scene may start and end in full motion, with a key held since before the cut. The first `showStep` of a stage holds until its first second has passed, and `endStage(context, …)` and `endScenario` hold the second at the end, so a film adds no waits of its own there. A film without a step in its stage calls `holdStartOfScenario`. More than one and a half seconds without action fails as dead time. Captions and chat lines add no reading time. R18 checks presses, releases, typed characters, movement, camera turns, cursor motion and chat in the cut. A static shot of a changing world may need another visible action.

Keep numbers out of plain captions. `checkFilmSettings` reports numbers in literal caption arguments to `showStep` and `showStepAndHold` before filming. The recorder checks the complete caption at runtime, including text from variables and resources.

For a count, `FilmMeasurements.showValue(context, id, title, label, expected, readActual)` reads the count on the client, checks it and prints it beside the label. It also reads a setting of the running mod, for example "Ore limit: 4". An overload takes a detail line without numbers for below the value. For a numbered name such as `Minecraft 26.3`, pass the exact name and a reason to `FilmMeasurements.showNamedStep(context, id, title, subtitle, detail, exactName, reason)`. The exception covers only that name.

Use `FilmMeasurements.click(context, id, title, button, rate, count)` for a timed series. The interval must be a whole number of game ticks. The recorder writes the count and rate in the caption and checks the presses and the CPS counter.

For a running counter, call `FilmMeasurements.showCounter(context, id, title, label, expected, largest, readActual)` at each count in a live-caption stage. The caption panel has room for `largest` from the first frame.

Use `FilmMeasurements.measure(context, id, title, quantity, expected, action)` in a live-caption stage. `SPEED` measures horizontal displacement per second, `DAMAGE` measures health lost by the target under the crosshair and `TIME` counts game seconds. The recorder compares the result at the precision it shows.

### Mouse and camera

For a tour without a player at work, `ClientGameTestRecorder.setScenicView(context, true)` hides the game HUD, hand and key display. Pass `false` to restore the previous HUD setting. The recorder still draws captions and the performance panel. Its FPS line counts changes in the center of the captured picture over the last second of film, not frames per second on the recording machine.

| Call | What it does |
| --- | --- |
| `ClientGameTestMouse.glideTo(context, to)` | Glides the cursor to a point of the open screen, in GUI pixels, at rest at both ends. The mouse itself moves on every frame, so the carried item and the lit slot move with the arrow, and it gains speed no faster than a camera turn. |
| `ClientGameTestMouse.click(context, at, button)` | Glides there and clicks. |
| `ClientGameTestMouse.drag(context, points, button)` | Holds the button down and moves through the points. The cursor starts on the first one. |
| `ClientGameTestCrafting.fillGrid(context, cells, firstStackSlot)` | Fills an open crafting table from stacks in the inventory, with the fewest button presses and the shortest way for the cursor. It right-click drags an item straight from slot to slot, diagonally too, wherever the recipe allows it, and logs each press as a `craft` event. |
| `ClientGameTestCrafting.takeResult(context)` | Takes the crafted item onto the cursor. |
| `ClientGameTestCrafting.clickSlot(context, slot, button)` | Glides the cursor to a menu slot and clicks it. |
| `ClientGameTestPlayerActions.lookAt`, `lookAtBlock`, `lookLevel`, `lookStraightUp` | Turn the view at once while a scene is set up. While a stage is filmed they ease in and out, and a wider turn takes longer: 13 ticks for 70 degrees. |
| `ClientGameTestPlayerActions.turnTowards(context, point, ticks)` | Turns the view to a point with an ease in and out, smooth at the recording's frame rate. |
| `ClientGameTestPlayerActions.turnPitch(context, pitch, ticks)` | Turns only the pitch the same way. `startPitchTurn` does not wait for the turn to end. |

### Commands and chat

| Call | What it does |
| --- | --- |
| `ClientGameTestCommands.assertCommandTree(context, commands…)` | Fails unless the connected client's command tree has each of these root commands. |
| `ClientGameTestCommands.runCommand(context, command)` | Sends a command as the client player for setup outside a filmed scene. |
| `ClientGameTestCommands.typeCommand(context, command)` | Presses the command key, types the command one character a tick, leaves it on screen for 8 ticks and submits it. The game's red text for half a command stays hidden. |
| `ClientGameTestTyping.type(context, text)` | Types into the open screen the same way: chat, a search field, a sign or an anvil name. |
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

Every recording draws a whole keyboard in the bottom right corner with the mouse buttons above it, always on screen, each key lit while it is down. The capture holds no operating-system cursor, and a click is a key held for a moment, so without the overlay a right click on a block or a click on a chat link is invisible.

- **Keys.** The layout is the table in `FilmKeyboard`: a full keyboard with Fn, A1 to A3 and Mode, and a second panel above it with LMB, MMB and RMB, the side buttons 4 to 9 by the numbers the game's controls show, and the wheel and the clicks per second. Names are in the game's font at two video pixels per font pixel, and a key without a fitting name has a symbol (`KeyArt`). The body and the keys are opaque, so each key shows its edge on any background. A key lights to white over 100 ms, and its text turns from white to black where that keeps a contrast of at least 4.5 to 1.
- **Size.** The keyboard is 657 by 178 video pixels at every GUI scale, 219 by 60 GUI pixels in a film. It covers the lower part of a vanilla scoreboard sidebar, so films must not show one.
- **Clicks per second.** The key beside the wheel reads `3 | 5 CPS` (LMB, RMB). A press stays in the count for 1000 ms (`ClickRateTracker`), the count is the whole number of presses in that second, and it reads `0 | 0 CPS` with none. BrainageHUD counts only presses with no screen open. The overlay counts every press the game receives, as it lights the key for every press.
- **Lit while down.** A key bound to moving, jumping, sneaking, sprinting, attacking or using is lit while the game holds it and fades out over 100 ms (`InputOverlay.TRANSITION_NANOS`) after the release, so two clicks 0.25 s apart show it going dark between them. Every other key stays lit for at least 0.7 s (`READABLE_MILLIS`), so that a viewer can find it. Each typed character lights its keys until the next one comes. Fabric's `pressKey` holds and releases a key in one phase, before any frame renders, so the overlay keeps each press and release until a frame has drawn it (`InputOverlayState.frame`): a press lights the cap to full for a frame and every release darkens it. A queued press waits until the cap is fully dark, so press, release, press in one phase still shows a dark key between the presses. This changes only what is drawn, not the input the game gets. Each physical key's events are consumed once per frame and shared by every cap bound to that key. The cap reads the client's own key mapping, so a rebound key lights the cap that shows it, and a toggle key such as sneak stays lit while it is toggled on.
- **Cursor.** A black arrow with a white outline, drawn at the video's resolution and moving on every frame, at the game's own mouse position on a screen that has it free, drawn above the screen and its tooltips. A menu shows it from the moment it opens, in the middle of the window when it opens from the game. The chat shows none until the mouse moves or a glide starts, so typing a command draws no arrow over the crosshair, and `clickChatCommand` shows it at rest before it moves. The arrow goes when the screen closes, and in the chat also when the game sets the open screen again and its mouse resync moves the mouse, as a click on a chat command does in a film, where the operating system's pointer is not where the film put the cursor. A resync that leaves the mouse where it was changes nothing. With no screen open the mouse is grabbed and the crosshair is the pointer, so no cursor is drawn. A title screen and a world-creation screen draw it too.
- **Placement.** The keyboard ends 5 GUI pixels from the right edge and from the bottom edge, clear of the hotbar. It covers the usual place of the attack indicator, so a film draws the indicator left of the hotbar, where a left-handed player sees it, and left of the offhand slot when that shows an item (`HotbarSides`). An open chat's input bar runs under the keyboard, and a line typed that far fails R7. At the default chat settings the chat column is 332 GUI pixels wide and ends left of it.
- **In a config editor.** The keyboard stands 10 pixels left of the middle above the buttons at the bottom from the first frame to the last, with the caption directly above it and the performance overlay above that, without the versions. All three share the left edge, which keeps them clear of a tooltip at the screen's middle, where the cursor is when a menu opens. An editor is a screen whose one list, not a list of the game, spans the whole width and has nothing to click in its middle (`KeyboardPlace.editorPlace`), as those of Cloth Config do.
- **In another menu.** When a glide of the cursor ends under the keyboard, the keyboard slides aside in 3 ticks, the length of the shortest glide, and stays there until that screen closes. For a point in a list, neither corner may hide the row, which has its name at one side and its button at the other. It takes the middle, above the buttons at the bottom, or the other corner, and hides none of the screen's widgets, the chat or the hotbar's sides where one of the two has the room. Where neither has, what is clicked comes first, and R7 fails the film for a chat or panel that the keyboard then covers. The event log names the place in a `keyboard` line.

Input is read where the game receives it, not where a test sends it: `KeyboardHandler.keyPress` (`KeyboardHandler.java:436` in the 26.3 sources) and `MouseHandler.onButton` (`MouseHandler.java:63`). Fabric's client GameTest input calls exactly those two methods, so a test's presses and a player's presses look the same, and a mod adds no code for the overlay.

In a recording a key or button must be released before a test presses it again, as for a player. Fabric's `TestInput.holdKey` ignores a press of a key it already holds, and `pressKey` then releases the key the earlier hold meant to keep. `ClientGameTestPlayerActions.checkHold` fails the test with an `AssertionError` that names the key whenever a hold, press or timed hold of Fabric's test input meets a key that is already down, so a film that does it fails while it records. Outside a recording Fabric's documented no-op stays (`ClientGameTestPlayerActions.strictHolds` is off).

The overlay draws only in a recording, so a plain client GameTest run and its screenshot comparisons see the same picture they did before. Turn it off for one run with `-PinputOverlay=false`, which `recordClientGameTest` passes on to the run that records, or for a project in its build file:

```gradle
clientGameTestRecorder {
    inputOverlay = false
}
```

A test can also turn it off for part of a run with `InputOverlay.setEnabled(false)`, and back on with `true`. The cursor is drawn either way.

### Film-only code in the `recording` source set

Scene staging, cameras, captions and film-only mixins go in `src/recording/java` and `src/recording/resources`, so the `gametest` source set holds only real tests and a test count is a count of tests. The plugin compiles that source set against everything a GameTest compiles against, the mod's own main and client classes included, except the GameTests themselves; a GameTest calls the film, and the film's classes and resources are on the GameTest run's classpath and in the production GameTest JAR. A film-only mixin config goes beside the other resources in `src/recording/resources`. The source set carries no mixin annotation processor, so a mixin that needs a refmap adds that processor in the mod's build file.

## Gallery capture standards

Every mod's screenshot gallery follows these rules so Modrinth, CurseForge and README pictures look like real survival gameplay. Gallery staging classes live in `src/recording/java` alongside film code.

- **Natural worlds and distinct environments.** Capture every scenario in a naturally generated normal world, never a superflat world. Give each separate scenario a distinct biome or clearly different surroundings. Keep the same locked camera and scene across matched before-and-after pairs.
- **Clean frames.** Hide HUD debug overlays, including top-right FPS, coordinate and performance panels, unless the mod itself is a HUD mod. Call `ClientGameTestRecorder.placePerformanceOverlay(context, PerformanceOverlayPlacement.HIDDEN)` to hide the recorder's performance overlay, and `ClientGameTestCommands.clearChat(context)` to clear chat before capture. Disable the spectator locator bar through `server.getGameRules().set(GameRules.LOCATOR_BAR, false, server)` (`GameRules.java:49` in the 26.3 sources, default `true`).
- **Realistic player gear.** Equip at least full iron armor, up to full diamond, or a mix of iron and diamond. Never use gold, chainmail or leather armor. Give players a shield in about half of scenarios, and omit shields in archery or melee scenarios that specify no shields. Arrange every hotbar using the [standard nine-slot hotbar](#standard-nine-slot-hotbar).
- **Varied playthrough state.** Vary armor tiers, item counts, XP levels, XP progress bar fill, health, hunger and occasional golden-apple absorption across scenarios. Each shot should look like a separate playthrough.
- **Real player accounts and skins.** Stage players with real Mojang accounts and signed skins, never default Steve or Alex skins. Set `ClientInformation.modelCustomisation` to the bitwise OR of every `PlayerModelPart.getMask()` (`PlayerModelPart.java:7-15` in the 26.3 sources) so every outer skin layer renders. `ClientInformation.createDefault()` (`ClientInformation.java:47-49`) sets that mask to `0` and hides all outer layers.
- **Visual review before approval.** Inspect every rendered PNG for layout, overlaps, lighting, camera framing, Z-fighting and block seams before presenting a gallery for approval. Open review sets in Dolphin rather than Tern image panes.

### Gallery preset

A gallery that adopts the preset shows the same view. `GalleryPreset` holds the values and `ClientGameTestOptions.galleryOptions(recorderScreen, gpuRendering, captureFrameRate)` returns the matching `options.txt` entries for a Gradle gallery task. A mod calls them in place of its own constants. Nothing applies them to a mod that does not.

| Setting | Value | Why |
| --- | --- | --- |
| Visible distance | 32 chunks | 32 vanilla chunks (`renderDistance`, `view-distance`), the most the game allows. |
| Fog | on, full at 32 chunks | Complementary's border fog hides the line where the loaded chunks end. It is full 16 chunks before the LOD renderer's distance, so that is 48. A film has no fog (see [Fog](#fog)). |
| Simulation distance | 8 chunks | Five of the six galleries that existed when the preset was written used 8. |
| GUI scale, FOV | 3, 70 | `ShowcaseStandard`. |
| Chat width | 1.0 | Full width, the game's default. |
| Biome blend, mipmaps, entity distance scaling, clouds | 2, 4, 1.0, on | The gallery options every mod repeated. |
| Graphics backend | OpenGL first | Voxy requires OpenGL and Distant Horizons draws with it on 26.3, so `preferredGraphicsBackend` is `opengl`. The game tries Vulkan when OpenGL fails to start (`Minecraft.java:474-503`). Check the backend in the log. |
| Time of day | sunrise 23200, daytime 6000, sunset 12800 | `GalleryPreset.TimeOfDay`. Sunrise and sunset sit in the peak of the sunrise and sunset glow of the overworld timeline. |

The game refuses more than 32 chunks: `renderDistance` in `options.txt` outside 2 to 32 leaves the default of 12, `OptionInstance.set` resets it to the default, and the server clamps `view-distance` to 32. `GalleryPreset.apply(options)` and `applyServerProperties(properties)` therefore ask for 32. `apply` does not set mipmap levels, because changing the option does not rebuild the texture atlas of a running client. Pass the mipmap level at startup through `ClientGameTestOptions.galleryOptions`. `GalleryFrustum.chunks(...)` lists the chunks of the 64-chunk disc whose footprint touches the camera's view wedge (measured from the exact camera position and widened by a margin), plus a near disc behind it, so only those need generating.

`scripts/gallery_check.py REPO` fails when a mod's gallery code or gallery Gradle task sets one of these to another value, leaves a value it cannot resolve, or sets the server's `view-distance` without `simulation-distance`. `scripts/gallery-exceptions.json` lists a setting with the values it may have and a reason. `--table` prints every setting it finds. Approved exceptions today: BrainageHUD GUI scale 2 and MagicCarpet FOV 60. `GalleryPreset.apply` needs a running client and no unit test calls it.

### Gallery worlds

`scripts/gallery-worlds.json` lists one curated seed (A-5464) per archetype with the gallery mods that use it. IceSkates uses `frozen-icy-cliff-falls`. MagicCarpet, SimpleTPA and BrainageHUD use `clearing-frozen-peak-ring`. VeinMiner uses `cliff-open-lush-arc`. AcceleratedDamage uses `valley-range-around-ocean`. Each entry has the pregeneration center and radius (64 chunks) and the sunrise, day and sunset camera poses.

`scripts/showcase_pregen.py MODS_DIR SERVER_JAR OUT_DIR WORLD_ID...` generates a listed world on a headless Fabric 26.3 server with Chunky. `MODS_DIR` holds Fabric API, Chunky, and optionally C2ME and Lithium. The world lands in `OUT_DIR/seed<seed>-26.3-r64/world`. A `pregen-done` file marks it finished and makes the next run skip it.

IceSkates, BrainageHUD, MagicCarpet and SimpleTPA use the catalog seed for the dedicated server and import the pregenerated region into Voxy. This covers the square around the catalog center, not every biome the server can find outside it.

### Taking a mod's gallery

`NaturalGallery` runs the session every gallery shares: the dedicated server on the catalog seed, the viewer and the roster players, the LOD terrain, settling, HUD clearing and the captures. `GalleryView` holds a place and a camera angle, and `GalleryKit` holds what a player wears and carries. `arrive` puts the viewer at a view, clears and levels the ground in front of it and builds a scene there. A mod's gallery class holds only its places, kits and scenes. The gallery fails, and names each fault, when someone in a picture shoots or hits without looking within 5 degrees of the projectile's launch or of the target.

1. Put the class in the `recording` source set and have `runTest` call `NaturalGallery.run`.
2. Set `gallery_entrypoint` in `gradle.properties` to its full class name. The production GameTest plugin then registers `:fabric:captureGallery` and writes the gallery's `fabric.mod.json`.
3. If a scene needs a mixin of the `recording` source set, such as one that points the mod at a stand-in server, name its config in `gallery_mixins`.

To take the pictures, check out MinecraftModConventions beside the mod and set:

- `GALLERY_ASSETS`: a directory with `mods/` (Iris, Sodium and Voxy) and `shaderpacks/`.
- `GALLERY_SHADER`: the shader pack's filename.
- `GALLERY_WORLDS`: the pregeneration output directory. The server starts from a copy of that world, so every run has the same trees and caves.
- `GALLERY_ROSTER`: the absolute path of the roster JSON with the owner's and friends' names, UUIDs and signed skins.

Then run this from the mod checkout on a headless gamescope display:

```sh
./gradlew -I ../MinecraftModConventions/scripts/gallery.init.gradle :fabric:captureGallery
```

Every mod uses this task. The older `captureNaturalGallery`, `-PgalleryRosterFile`, shot numbers and `all` are gone.

`-PgalleryShots` takes comma-separated shot names without `.png`, and a before picture brings its after picture along. Without it the task takes every store picture, and their number must match the one beside the mod in `scripts/gallery-worlds.json`. The task checks the seed, active pack, render distances, chat width, import log and fresh screenshots before reporting success.

### Standard nine-slot hotbar

Arrange every player's hotbar left to right from slot 1 to slot 9. Keep arrows in the inventory rather than on the hotbar.

| Slot | Item | Alternative |
| --- | --- | --- |
| `1` | Sword | |
| `2` | Axe | Fishing rod (move the axe to the inventory) |
| `3` | Shovel | Bow (move the shovel to the inventory) |
| `4` | Pickaxe | Ender pearls |
| `5` | Regular food (bread, steak or golden carrots) | |
| `6` | Healing food (golden apples) | |
| `7` | Lava bucket | |
| `8` | Blocks | |
| `9` | Water bucket | |

## Client GameTest recording

```shell
GTR_RECORDING_PROFILE=smoke ./gradlew --no-daemon :fabric:recordClientGameTest
```

Needs Linux, an NVIDIA card and `ffmpeg`/`ffprobe` with `h264_nvenc`. A recording on an X display also needs `xdpyinfo`, and a screen grab `pactl`: a game take renders the game's own sound and needs no PulseAudio server. Set `PULSE_SERVER` for a fully isolated screen grab. The desktop's default sink is never changed.

```gradle
clientGameTestRecorder {
    disableUnsecureChatToast = true
    disableSocialInteractionsToast = true
    disableRecipeToasts = true
    disableAdvancementToasts = true
    disableAdvancementChatMessages = true
    clientStartupTimeoutSeconds = 300
    inputOverlay = true
    film = false
    // realPace = true
}
```

`film` declares the project a film: its client GameTest is judged by the [runtime rules](#runtime-checks) in a plain run as well as in a recording. It is off by default, so a client GameTest that only uses `ClientGameTestServers` and the caption helpers is not judged, and `-Pfilm=true` turns it on for one run (a rehearsal) without editing the build. A recording is always a film.

- The five `disable…` options default to `true`; the toasts and chat messages they name stay hidden in every client GameTest run.
- `realPace` has no default. A film records faster than real time, so a mod that reads the real clock would show wrong values, such as too many clicks per second. `realPace = true` records it at normal speed. `realPace = false` keeps it fast, for a mod whose film shows nothing that depends on the clock, such as a date in a file name. Without a value, `recordClientGameTest` looks through the compiled main, client and `recording` classes and the client GameTests, with the test classes that they use, for calls such as `System.currentTimeMillis`, `System.nanoTime`, `Instant.now` and `Util.getNanos`, and fails before the game starts, naming each class and call. `Util.getMillis` follows the film's clock and is not reported. The check does not look into the mod's libraries, and it does not find waits such as `Thread.sleep`.
- `inputOverlay` defaults to `true` and draws the [input overlay](#input-overlay) in every recording; `-PinputOverlay=false` turns it off for one run.
- The recording HUD panel sits in the top right corner and the [performance overlay](#shooting-a-recording) in the top left one. `GTR_RECORDING_PROFILE=showcase` shows a title card there instead of the diagnostic overlay.
- `GTR_RECORDING_PRE_PADDING_SECONDS` / `GTR_RECORDING_POST_PADDING_SECONDS`: `0`–`60`, default `0.5`.
- Each recording writes metadata with tick and frame boundaries, effective padding and any capture gaps. A run fails if game audio does not reach the recording or cannot be decoded.
- A recording of 3 s or longer fails when every decoded frame is identical, which is what a client whose pictures never reach the display produces: the check compares the four boundary images and eight frames evenly spaced across the recorded window, so a stretch of film that stands still does not fail it on its own, while a capture that never changes does.
- `scripts/trim_stages.py LOG VIDEO.mp4 OUT.mp4 META.json [--flipbook DIR]` cuts a recording down to its filmed stages and draws a stopwatch below the top center, 40 of 360 rows down, where neither the title of a menu nor the name of a boss bar is. The stopwatch shows the cut film's own time as `MM:SS.cc`, so it matches the video player. The test prints `STAGE_START <epoch ms> <id>` and `STAGE_END <epoch ms> <id>` around what should be on screen. The script keeps each stage from the first frame the caption record shows its caption in (R5) to 0.12 s after its end, joins stages that touch, and drops the join, the dimension change and the off-camera rehearsal between them. `LOG` is the run's log and `META.json` the recording's metadata, whose `boundaries.selectedStartEpochSeconds` is where the video starts and whose `events` names the event log (the script falls back to `<metadata name>.events.jsonl` beside the metadata). `frameCaptions` names the caption record the recorder writes beside the video (the script falls back to `<metadata name>.captions.bin`): the 8 bytes `MMCFCAP1`, a little-endian uint32 count, then one uint32 caption id for each frame of the video, 0 where the caption panel was not drawn. An NVIDIA card decodes the recording once, compresses the film (`h264_nvenc`) and then decodes the film once for the checks of its pictures. `--flipbook DIR` also writes what [`flipbook.py --no-sheets`](#flipbook) writes, from the decode of the recording. Run the script inside the job that recorded the film: outside it, a job queue starts the next job beside it. Beside `OUT.mp4` it writes `OUT.stages.json`, the first and end (exclusive) frame of each clip in the trimmed video. It prints a line such as `R2 FAIL` for each rule that fails (R2, R5, R11, R12, R14 and R16) and exits with status 3.
- **Speed.** On Fabric a game capture runs as fast as the client can draw it. `FilmPace` takes the place of the 60 fps limit: the next picture follows at once when the server has finished its tick, no packet is on its way between client and server, the server has no queued task, and every chunk in view has loaded and is drawn. While something is missing it waits, at most as long as a picture lasts in the film. The server ends its wait for the next tick when the client is about to tick. `Util.getMillis` reads the film's clock, so menus and enchantment glints move at the film's speed. A mod that reads the real clock instead sets [`realPace`](#client-gametest-recording). The metadata's `filmPaceRealMs` and `filmPaceWaitedMs` name the time the pictures took and the part spent waiting, with one line for each reason.
- **Autosave.** The server does not autosave while a recording runs, because a save stalls it for several ticks. An autosave that came due runs on the first tick after the recording. A server in another process, such as the vanilla server, still autosaves.
- **Finishing.** After the last picture the video encoder gets as long as the film lasts to finish, and at least 30 seconds. After that the recorder stops it and fails the take with a message that names both times.
- A game capture is compressed once. Its first 600 pictures are keyframes, so the MP4 takes the raw capture's own pictures from any of them on. A film that starts later, between two keyframes, is compressed again.
- The raw capture's muxer queues up to 4096 encoded packets (over a minute of capture), so a write that waits on a busy disk does not stop the capture and leave a frame gap.
- A recording captures the game's own picture and sound (`GTR_RECORDING_CAPTURE=game`, the default). Each presented picture owns one output frame. The client timer advances by the capture interval, and the sound executor renders the matching 48 kHz stereo samples after its queued source updates. The client waits for audio rendering before copying the picture through the asynchronous GPU readback. A slow frame increases take wall time. It does not insert repeated video frames or catch-up audio. Sound-buffer loading also waits before the source start is queued. The recorder writes boundary and event timestamps on this shared frame timeline, anchored at the capture's epoch start. Audio starts have frame granularity, 33.3 ms at 30 fps. Capture waits for video writer backpressure, and a writer that accepts no frame for 10 s fails the take. A full GPU readback queue or dropped audio also fails the take. The [audio timing checks](docs/TAKE-CHECKS.md#audio-timing-checks) validate the frame interval. The sound writer uses a 600-chunk pooled queue to separate rendering from FIFO writes. Game capture requires OpenGL and an OpenAL Soft loopback device (`ALC_SOFT_loopback`). `GTR_RECORDING_CAPTURE=x11grab` selects screen capture and PulseAudio instead.
- A recording runs on a graphics card, offscreen by default or on an X display that the card draws. `recordingDisplay` (`-PrecordingDisplay=:1`) takes precedence over `GTR_RECORDING_DISPLAY`, which takes precedence over `/etc/gametest-recording-display`. A blank value names no card and fails the recording before the client starts. The value `offscreen` starts no X server: the client renders with SDL's `offscreen` video driver through EGL on the graphics card, so a game capture records it with no window on any screen. It needs Linux and `GTR_RECORDING_CAPTURE=game`, and fails before the client starts otherwise. Unconfigured, a recording starts `offscreen`. `GTR_RECORDING_DISPLAY_FILE` names another display configuration file.
- The client's frame cap is the capture rate, so the client draws about one picture per captured frame, and the metadata records the graphics device, the presented frame rate and the host. A recording fails when the client's GL renderer is a software rasterizer, is missing, or lacks the host's renderer name: the error names the renderer. A display serves one recording at a time: the recorder holds an exclusive lock on it (`/tmp/.gtr-recording-display-<n>.lock`, held until its capture stops), and a second recording that asks for the same display waits for it and logs the lock. A display that does not answer fails the recording with the reason. VirtualGL's `vglrun` is not a way to do this: its faker advertises OpenGL 3.3, and Minecraft 26.3's OpenGL backend then draws nothing (`GL_INVALID_FRAMEBUFFER_OPERATION` throughout, a black capture).
- **Caption record.** A game capture writes the caption id of each captured picture beside the video as `<name>-<timestamp>.captions.bin`, named in metadata as `frameCaptions`. The HUD supplies the id, and the video writer writes it alongside the corresponding frame (`GameCapture`, `CaptionRecord`). The recorder aligns the record to the kept output frames (`FrameCaptions`). The file contains `MMCFCAP1`, a little-endian 32-bit frame count, and one little-endian 32-bit id per frame. An id of 0 means no caption panel. The event log's `caption` lines name the ids. A missing or short record fails a game capture. A screen grab has no caption record.
- The video file's `comment` tag and the metadata's `film` hold the mod, its version and commit, the loader, the Minecraft version and the recorder's version. `scripts/trim_stages.py` keeps the tag in the cut film, and `ffprobe -show_entries format_tags=comment FILM.mp4` prints it. A recording therefore needs `mod_id` in `gradle.properties` and a Git checkout, and fails at the start without one. A commit that ends in `-dirty` had uncommitted changes.
- The metadata records the client's graphics device (`glRenderer`), its SDL video driver, the presented frame rate of the recorded world (`presentedFps`) and the host, and `gpu.active` says whether the card rendered the run.
- `GTR_RECORDING_FPS` is the capture rate, 60 frames a second by default. A lower rate fails before the client starts. A game capture advances by `1 / fps` seconds per presented picture, regardless of rendering wall time. The metadata's `fps` names the capture rate, and `clientFrameCap` names the client's cap.
- The card's encoder, `h264_nvenc`, compresses the capture. Before the client starts, the recorder encodes one frame with it and fails with ffmpeg's reason when it cannot, such as on a host without an NVIDIA card. The metadata names it as `videoEncoder`.
- `GTR_RECORDING_TRACE=true` writes presentation timestamps to `<take>-boundaries-presents.csv` and sound-start timestamps and identifiers to `<take>-boundaries-sounds.csv`. Game captures use their frame timeline for these timestamps.
- With `GTR_RECORDING_CAPTURE=x11grab` on a card display, x11grab can tear a frame. It copies the screen from the top down, the NVIDIA driver does not make that copy wait for the client's present (the display's Xorg log says "Implicit sync not fully supported"), and a present that lands during the copy leaves the older image above a horizontal line and the newer one below it. On a card display the recorder finds those frames in the raw capture and replaces each with the frame before it. A torn frame holds only parts of its two neighbors, so replacing a real tear loses no image. `tornFramesReplaced` in the metadata of a card take lists them by frame number of the saved video, and the recording fails when its saved video still has a torn frame. `GTR_RECORDING_TEAR_CHECK=warn` keeps such a take with a warning and lists the frames as `tornFramesLeft`. `scripts/check_tears.py VIDEO.mp4` runs the same test on any finished video, such as a take after its captions are cut, and exits 1 when it finds one. The test marks, for each frame, the pixels that equal the frame before while differing from the frame after, those that do the opposite, and those that differ from both. A frame is torn when its upper rows show the frame before, its lower rows show the frame after, and almost none of its pixels are its own, so a fresh image between its neighbors does not count when it has content of its own. For the same reason a tear on a frame where the caption panel or another overlay also changes can go unrepaired: the overlay's change gives the frame pixels of its own, and when they are more than 2 % of its marked pixels the test takes the frame for a fresh image, so neither the repair, the recording's final check nor `scripts/check_tears.py` reports it. A real sky tear was missed this way on a frame where the caption changed. The check also replaces a fresh image that has none: one where the screen changed below a line in that capture and above the line only in the next, such as a chat bar opening whose suggestion list appears above it one capture later. Its rows below the line match the next frame and its rows above the line the previous one, as a torn frame's do, and the pixels cannot tell the two apart, so the recording loses that image and repeats the previous picture for one frame. A change below a line with nothing changing above it, such as a chat bar opening on its own, is not replaced. On one 25-minute take at 30 frames a second, the check replaced 134 of 46,156 frames, tears and such frames together. Nobody has sorted those 134 into the two kinds.
- `scripts/check_audio_timing.py [--stride STAGE=N[:PHASE] ...] VIDEO.mp4 [EVENTS.jsonl] [META.json]` checks hit-sound timing and causality in a raw recording against the event log's attack presses (`key.mouse.left`). When the sidecar paths are omitted, the script reads `<stem>.events.jsonl` (or the metadata's `events` path) and `<stem>.json` beside `VIDEO.mp4`. For every marked stage with at least 4 regularly spaced attack presses, it decodes mono 48 kHz PCM with PTS alignment, detects sharp hit-sound onsets and fails (exit 1) when the onset count differs from the stage's expected hit count, when any sound starts more than 5 ms before its press, when any consecutive onset gap differs from the expected input spacing by more than 60 ms, or when the spread between the longest and shortest onset gap exceeds 80 ms. By default every press is expected to make one hit sound (stride 1, phase 0). Pass `--stride STAGE=2` for a stage where every second press starting at press 0 lands a hit (such as vanilla invulnerability frames), or `--stride STAGE=2:1` when hits start at press 1 (`0 <= PHASE < N`). The script never infers stride or phase from the detected audio. Exit 0 requires at least one evaluated stage with no failures and no `NOT EVALUATED` stages. Exit 1 means a stage failed, a requested or eligible stage could not be evaluated, or no eligible stage was found. Exit 2 means invalid arguments or missing or malformed inputs.
- The client starts with `SDL_VIDEO_DRIVER=x11`, or `SDL_VIDEO_DRIVER=offscreen` with `DISPLAY` unset for an `offscreen` recording display: SDL3 otherwise finds a Wayland compositor through `XDG_RUNTIME_DIR` and opens its window there, where the capture cannot see it and where it may appear on someone's screen. A run whose log names another driver fails.
- When the job runs in a cgroup of its own with a memory limit (a job runner's slot, such as a systemd scope), the recording sets that cgroup's `memory.low` to the limit for the run, so the kernel reclaims sibling jobs first instead of evicting ffmpeg's and the game's files, whose reads from a busy disk stall the capture. A cgroup without a limit is left alone.

### Recording on NeoForge

The recording runtime that Minecraft calls into (`ClientGameTestRecordingSession`, the game capture, the event log and `RecordingMinecraftMixin`) is loader-neutral, and a NeoForge mod compiles its sources into its own GameTest source set. `neoforge-recording-runtime.txt` in the sources jar lists them, one path per line. The list ends at `RecordingHooks`, the one place the runtime asks the client side for the caption on screen, the server tick the client's tick paired with and the end of a world. Fabric installs its HUD and film checks there. NeoForge keeps the defaults, so a NeoForge recording has the picture, the sound and the event log, and no on-screen caption, no input overlay and none of the film checks R1 to R5. The mod lists `RecordingMinecraftMixin` (which the recording needs to see each frame), `RecordingMinecraftServerMixin` (which stops the autosave while a recording runs), `RecordingSoundLibraryMixin` (which routes the game's sound to the recording), `RecordingSoundEngineMixin`, `RecordingSoundEngineExecutorMixin` (which serializes capture work on the sound thread) and `RecordingSoundChannelMixin` (which advances sources before playback changes) from the package `io.github.brainage04.minecraftmodconventions.mixin` in its own mixin config. The recording view's four mixins (`RecordingFogRendererMixin`, `RecordingRenderSectionRegionMixin`, `RecordingRenderSectionMixin` and `RecordingRenderRegionCacheMixin`) go in a second config whose `plugin` is `RecordingViewMixinPlugin`, as [Fog](#fog) describes.

```groovy
configurations {
    recordingRuntimeSources {
        canBeResolved = true
        canBeConsumed = false
        transitive = false
    }
}
dependencies {
    recordingRuntimeSources "io.github.brainage04:minecraftmodconventions:${minecraftmodconventions_version}:sources"
}
tasks.register('extractRecordingRuntime', Sync) {
    from(configurations.recordingRuntimeSources.elements.map { files -> files.collect { zipTree(it.asFile) } })
    includeEmptyDirs = false
    into layout.buildDirectory.dir('generated/recordingRuntime/java')
    doFirst {
        def sourcesJar = configurations.recordingRuntimeSources.singleFile
        include zipTree(sourcesJar).matching { include 'neoforge-recording-runtime.txt' }.singleFile.readLines()
    }
}
sourceSets.gametest.java.srcDir(tasks.named('extractRecordingRuntime'))
```

A mod that copied only `ClientGameTestRecordingSession` and `RecordingMinecraftMixin`, as 3.0 to 3.6 allowed, replaces that list with the snippet above. `NeoForgeRecordingRuntimeTest` compiles the listed sources with no other class of this library.

### Event log

A recording also writes `<name>-<timestamp>.events.jsonl` beside its `.mp4`: what the player did, as text, so a review reads every tick instead of sampling the video. `recordClientGameTest` passes the path to the client as `CLIENT_GAMETEST_RECORDING_EVENTS` and names the file in the metadata as `events`. The client writes it from `startRecording` to `stopRecording`; a plain client GameTest run, which has no recording, writes nothing.

Every line is one JSON object with `tick`, `client_tick`, `time_millis` (epoch milliseconds, the clock of the `STAGE_START` lines) and `event`. The first line is the `manifest`: `streams` (`ticks`, `stage_start`, `stage_end`, `chat`, `rule_check`, `hold`, `span`, `caption`, `setting_opt_out`), `take_id` (the recording's name), `schema` (`mmc-events-1`) and `clock`. The other lines are:

| `event` | When | Fields beyond the three every line has |
| --- | --- | --- |
| `tick` | the end of every client tick, with or without a world tick | `server_tick` (the server tick the client tick started on, left out when no server runs), `yaw`, `pitch` (the camera entity's, `null` without one), `moved` (the blocks the camera entity moved since the last tick, `null` without one), `x`, `y`, `z` (where it is, `null` without one), `down` (the keys and buttons held after this tick's input), `press`, `press_while_down`, `release`, `caption` |
| `stage_start`, `stage_end` | `markStage` and `endStage`, with the time their `STAGE_START` and `STAGE_END` lines print | `stage_id`, and `live_caption` (`true`, on a start only, when the stage was marked with `withLiveCaption()`) |
| `caption` | `showStep` puts a caption on screen | `caption_id` (1 for the first caption of the recording, one more for each later call, also when the text repeats), `text` (the caption, title, subtitle and detail joined by ` \| `), `stage_id` (only when the caption opens a marked stage: a stage is open and the caption came in its first `StageChecks.CAPTION_SETTLE_TICKS` client ticks) |
| `chat` | a line the chat accepts | `text` |
| `typed` | a character that the open screen receives | `text` |
| `keyboard` | the film's keyboard goes aside in a menu, or back | `text`: `corner`, `middle` or `other corner` |
| `stopwatch` | the first frame, and again after a change of the GUI scale | `left` and `top` of the cut film's stopwatch, in video pixels |
| `input_end` | the log closes with input pending | `down`, `press`, `press_while_down`, `release` |
| `rule_check` | a stage's end marker, once for each of R1, R2, R4, R6 to R10, R13, R15, R20 to R22 and R26, and at the end of the take, for R6 drift while no stage was open | `rule`, `stage_id` (empty for that drift), `ok`, `text` (the failure message, when `ok` is false) |
| `setting_opt_out` | `allowSetting`, `allowHiddenChange`, their `ForTake` forms, `allowItemDetour`, `allowClosingTurn`, `allowInstantText`, `allowArrivingChunks`, `allowWalk`, `allowTurn` or `allowNewStart` | `scope` (`stage` or `take`), `stage_id` (a `stage` scope only), `setting`, `reason` |
| `span` | a caption span of a film with no stage markers ends (the next caption, or the end of the recording) | `stage_id`, `start_millis` (when its caption came; `time_millis` is when it ended) |
| `span_start` | a caption span of a film with no stage markers starts (a new caption on screen) | `stage_id`, `start_millis` (the same as `time_millis`, and as `start_millis` of the `span` line that closes it) |
| `hold_start`, `hold_end` | `ClientGameTestStages.hold` | `ticks` |
| `advancement_shown` | the cursor of `ClientGameTestAdvancements.show` rests on an advancement | `text` (its id) |
| `outcome` | something that `ClientGameTestWaits.waitForServer` waited for has happened | `text` (its description) |
| `cursor` | every frame that draws the arrow | `x`, `y` (the arrow's tip in video pixels, before it is rounded to a whole pixel) |
| `craft` | `ClientGameTestCrafting.fillGrid` presses the right button | `cells` (the grid slots, 1 to 9, the press fills), `drag` (`true` when one drag fills them all) |
| `server` | every frame for which the performance overlay is read | `tps` (the overlay's ticks per second), `tick_rate` (the rate `/tick rate` set, 20 by default), `tps` is `null` while the server is paused, and both are for a server outside the game's own process |
| `view` | every frame with a world on screen | `yaw`, `pitch` of the main camera and `travel` (it moved far enough to shift the picture) |

- **Keys.** `down`, `press` and `release` hold key names such as `key.keyboard.w` and `key.mouse.left`, in the order they arrived. They come from the same call as the [input overlay](#input-overlay)'s press queue (`InputOverlay.onKey`), so a test's presses and a player's look the same. `press` lists every press since the previous tick, and `press_while_down` the ones that found the key already down: `"press":["key.mouse.left"],"press_while_down":["key.mouse.left"]` is a press of a button that was never released. A key repeat is not a press, and a release of a key that is not down is not an event. `press`, `press_while_down`, `release` and `caption` are left out when empty.
- **Caption.** The current step's title, subtitle and detail joined by ` | `, as `showStep` set them.
- **Numbering.** `tick` is the number of world ticks so far, the `worldTickCount` of the recording's metadata, and `client_tick` counts the `tick` lines from 1. Vanilla ticks the level only with a world and no pause (`Minecraft.java:1814-1826`), so a client tick without a world tick is a line of its own: `tick` stays the same, `client_tick` goes up, and the input in it keeps its place. The lines before the first world tick have `tick` 0. A `chat`, stage or `input_end` line falls between two client ticks, carries the `tick` so far and the `client_tick` of the next `tick` line. The presses in a `tick` line are the ones that arrived since the line before it.
- **End of the log.** Input that arrives after the last client tick (a release just before the disconnect) is written when the log closes, as one `input_end` line with the world-tick count so far and the `client_tick` of the next `tick` line. It is not a client tick, so `worldTickCount` and the count of `tick` lines are unchanged. Nothing is written when no input is pending. If the last write fails, the file is still closed.
- **Crash.** The log keeps its lines in an 8 KiB buffer and writes them to the file in batches of whole lines (`RecordingEventLogTest.everyWriteToTheStreamIsWholeLinesAndSmallEnoughForTheJdksStackBuffer`). A batch is written when the next line would not fit the buffer, at the manifest, at each stage line and at the closing record, and by the first line made at least 1000 ms after the last write (`RecordingEventLog.FLUSH_INTERVAL_MILLIS`). What a client crash leaves is every batch already written. The lines still in the buffer are lost: at 20 ticks a second, about the last second, but a client thread that stalls between two lines writes nothing until its next line, so the loss then lasts as long as the stall. A write that the crash interrupts can end the file in a part of a line, and the take checker rejects a malformed line. The file is not synced to the disk, so a crash of the machine can lose more.
- **Cost.** The log encodes UTF-8 itself into a reused 8 KiB buffer and hands whole lines to a `FileOutputStream`. `FileOutputStream` copies a write of up to 8192 bytes on the stack and mallocs a buffer for a longer one (`io_util.c:58,166-167`, jdk-25.0.1-ga), and the buffer is 8192 bytes, so a batch allocates nothing unless a single line is over a third of that size. Then the buffer grows once and its writes allocate natively. `RecordingEventLogTest.aSteadyStateTickAllocatesNothingThroughTheFileStreamAcrossManyFlushes` measures the Java heap through a real file across many writes, and the write-size test above checks that no write is over 8192 bytes. The native allocation itself was not measured, and neither were the camera read and caption lookup in `RecordingEvents.tick`.
- **Take checker.** The names are those of the take checker on branch `feat/take-checks`, which reads `event` for `type` and `time_millis` for `seconds`. At `850abca` the checker also requires a `--ticks` CSV of positions and health that MMC does not write, so it has to accept a run without one before it reads this file.

### Runtime checks

A film declares intent and MMC checks it while it runs, in a recording and in a rehearsal of a project that declares itself a film (`clientGameTestRecorder { film = true }` or `-Pfilm=true`). A broken rule fails the test with an `AssertionError` that starts with the rule, for example `R1 FAIL stage showcase.sword-on: key.mouse.left press #3 (client tick 412) was planned for server tick 288 and reached the server on tick 289`.

| Rule | What it checks | Where | Thresholds |
| --- | --- | --- | --- |
| R1 | Every press of an attack, use, pick, drop, swap-offhand, movement, jump, sneak, sprint or hotbar key that the game sends to the server, whoever makes it (a click helper, `TestInput`), reaches the server on the tick planned for it, and every press of a key declared with `ClientGameTestStages.pressCadence` is the declared number of server ticks after the one before. A use click that sent several requests needs a received packet for each. Every client tick between the first and last such press of an attack, use or declared key starts one server tick after the one before. When a singleplayer menu pauses the server, the client can keep navigating on that same server tick. | in the harness, at the end marker (`StageChecks`) | the wait for the server's tick start fails after `RuntimeChecks.GUARD_TIMEOUT_NANOS` (5 s); an arrival within `StageChecks.ARRIVAL_WINDOW_TICKS` (3) of its plan is named as late or early |
| R2 | The end marker is not written before the stage's work is done: no checked press is still on its way, the last caption change has been on screen `StageChecks.STAGE_TAIL_TICKS` (4) ticks, the stage ran its declared `StageOptions.atLeast(ticks)`, and it started and ended once with no other stage open. After the recording, the film holds every stage, the last included, through its end marker and `STAGE_TAIL_MS` (200 ms), and the cut that `scripts/trim_stages.py` makes is as long as its stage windows. | in the harness, and in `scripts/flipbook.py` and `scripts/trim_stages.py` | `STAGE_TAIL_TICKS`, `STAGE_TAIL_MS`, `CUT_TOLERANCE_S` (0.1 s) |
| R3 | No run of identical frames inside a stage is longer than `MAX_FROZEN_FRAMES` unless a `ClientGameTestStages.hold` covers it (`showStepAndHold` declares its hold). A frame in which the menu cursor creeps to another pixel, too little to change the picture's numbers, is not a still one. A film that marks no stage is judged inside each caption's time on screen. | after the recording, in `scripts/flipbook.py` | `MAX_FROZEN_FRAMES` (15 frames, half a second at 30 fps), `HOLD_SLACK_FRAMES` (2) either side of a hold |
| R4 | A caption changes only as its stage starts, in the first `StageChecks.CAPTION_SETTLE_TICKS` (2) client ticks, unless the stage is `StageOptions.withLiveCaption()` (a running counter). When you type `/<mod> config <key> ...`, include `FilmCaptions.setting(modId, key)` in the caption. It reads the same `config.<modId>.<key>` name as chat. The recorder warns if a wrapped caption leaves one word on the last line. | in the harness, at each caption push and typed command | `CAPTION_SETTLE_TICKS` |
| R5 | A stage that opens with a caption (a `caption` event with its `stage_id` between its markers) whose text differs from the caption in force at its start marker is cut from the first frame whose entry in the caption record is that caption's id. Any other stage, including one that pushes the text already on screen under a new id, is cut from its start marker's frame, or from the first frame that shows the caption in force at the marker if that comes later, and that frame must show that caption or one pushed since the marker. The last frame of each clip, the last before `TRAIL` after the end marker, must show a caption pushed at or before the end marker of the stage that supplies it; where stages overlap into one clip, that is the stage whose window ends last. A live stage (`StageOptions.withLiveCaption()`) may also end on a counter update, a `caption` event with no stage, pushed within `TRAIL` after its end marker. Each part is cut with `-copyts`, a quarter frame (`CUT_MARGIN_FRAMES`) before its first frame and after its last, so the part's first and last frame time are the times of the source frames it holds. The source frame nearest to each of those times is the part's real endpoint. A part that starts or ends on another source frame than planned fails, even when every frame looks the same, as does one that holds another number of frames, and the real endpoint frames must pass the caption rules above. A failure names the stage, the frames and the captions or frame counts. A missing or malformed event log or record, a log with no `manifest` line or no tick, a stage with no tick at or before its start marker or none at or after its end marker, a record whose frame count is not the video's, and a record id that no `caption` event pushed stop the trim before it cuts, with a message that starts "R5 not evaluated". R5 does not judge frames inside a clip. | after the recording, in `scripts/trim_stages.py`, from the caption record, the event log and the frame times of the cut | `TRAIL` (0.12 s), `CUT_MARGIN_FRAMES` (0.25), `CUT_TOLERANCE_S` (0.1 s, R2's check of the cut's length) |
| R6 | Every setting of the [film profile](#film-profile) stays at its profile value, unless the film opted out of it by name with a reason (`allowSetting` for a stage, `allowSettingForTake` for the take). A setting that differs is put back at once. | in the harness, every client tick (`RuntimeChecks.startClientTick`), reported at the stage's end marker (`StageChecks`) and, for drift while no stage is open, at `stopRecording` | the settings of `FilmProfile` |
| R7 | The stopwatch's place, the caption panel, the performance overlay, the table panel, the chat's lines and the keyboard never share a pixel, nor do the action bar's text, a line being typed into the chat, the attack indicator or the offhand slot and the keyboard, nor, in a config editor whose cursor rests, a tooltip and any panel, in any frame the HUD draws (a showcase recording only). | in the harness, every frame the HUD draws, reported at the stage's end marker (`ClientGameTestRecordingHud.firstOverlap`, `takeOverlap`) | none: any shared pixel fails |
| R8 | No line of the caption panel or the performance overlay is cut off: none ends in an ellipsis or is wider than its box, and no text of the table panel ends in one. | in the harness, every frame the HUD draws, reported at the stage's end marker (`ClientGameTestRecordingHud.noteCutOff`) | none: any cut line fails |
| R9 | No ridden entity's or rider's drawn model goes into the ground under it. The harness draws each of these models into nothing and tests each vertex against the blocks' collision boxes, because a renderer can bend a model while the hitbox stays level. Items and block models drawn on the entity are not tested. A film can name model parts that may touch the ground, such as tassels, with `ClientGameTestStages.allowPartsInGround`. | in the harness, every client tick of an open stage, judged by the stage's deepest point (`RiddenModelCheck`) | 1/16 block |
| R10 | An item goes into crafting slots by holding the right button and dragging wherever one drag can cover them, not by single right clicks, and the drag takes the shortest way. A drag goes straight from slot to slot, diagonals included, and passes over slots that already hold something else (`SlotPaths`, which `CraftingPlan` plans with). | in the harness, every click in a menu (`CraftingClicks`) | the second single click fails, and a drag may be 5 percent and half a slot longer than the shortest way |
| R11 | The stopwatch is on every frame and shows the film's own time, within one frame. A delta film is a review copy: it keeps the stopwatch of the film it was cut from. | on the cut film, as R12 | `CLOCK_TOLERANCE_FRAMES` in the script |
| R12 | The camera never turns in jumps: from one frame to the next, the turn may not gain or lose 2 degrees a frame or more, or 3 at 20 fps. Read from the `view` lines, over each piece of footage the film shows without a cut. A tick in which the player teleports is left out. | on the cut film, by `scripts/trim_stages.py` (`scripts/film_checks.py FILM.mp4 --events EVENTS.jsonl --metadata META.json` runs it alone) | `JUMP_DEGREES` in the script |
| R13 | Load the whole view with `ClientGameTestWaits.waitForWholeView` before the first scene in each dimension. No chunk in view may arrive afterwards or be missing during a scene. A first build of a nonempty section in view during a scene fails too. A film whose subject is flying to new chunks calls `ClientGameTestStages.allowArrivingChunks(context, "<reason>")`, and then only a missing chunk fails. | in the harness (`FilmChunks`), reported at the next stage's end marker | `ChunkTrackingView.isInViewDistance` at the effective render distance |
| R14 | The menu cursor moves like a hand: its speed never changes at once, on a glide or on a drag. Read from the `cursor` lines. | on the cut film, as R12 | `CURSOR_JERK` and `CURSOR_JERK_PIXELS` in the script |
| R15 | An overlay's box and its labels do not move while only its numbers change. The performance panel gives each number a column as wide as the largest it can show (`FixedNumbers`). The clicks counter centers its whole line in a key that keeps its width. A caption and a table keep their largest widths. A caption from `FilmMeasurements.showCounter` has room for its largest value from the first frame, so its panel may not grow. Any other caption counter's panel grows once when its number first gets a digit longer, because the film does not say how far it counts. | in the harness, every frame that draws the caption panel, the table, the performance panel or the keyboard (`OverlayStillness`) | none: any movement fails |
| R16 | The server keeps at least 19.5 TPS at the default rate. An external server has no reading and the check reports "not evaluated". | on the cut film, as R12 | `FULL_TPS` (97.5% of the rate set by `/tick rate`) |
| R17 | The filming player earns every mod advancement except recipe unlocks. The film shows the announcement in chat, and rests the cursor on each of them in the advancements screen, which `ClientGameTestAdvancements.show(context, modId)` does in the last scene. The report lists silent advancements (no display or `announce_to_chat: false`) by id and checks the award without requiring chat. | on the cut film, as R12 | every non-recipe advancement |
| R18 | Each scene has one second without input at its start and at its end, and at most one and a half seconds in which nothing moves either. At the end, that time starts only once the last `outcome` line has come, so a scene may wait for a fuse, a fire or a falling drop. | on the cut film, as R12 | `SCENE_PADDING_MILLIS`, `MAX_IDLE_MILLIS` |
| R19 | The world picture changes on every frame while the camera or player moves. The check compares brightness in the middle of the cut picture, away from the stopwatch and panels. Two pictures of empty sky in a row are left out, because no movement shows there. The check also looks for regular jumps over half a second within each shot. With a still camera, only larger jumps fail because fire and water also move in steps. | on the cut film, as R12 | `REPEAT_DIFF`, `STILL_CAMERA_DIFF` |
| R20 | Inside a stage, a file in the config folder, a gamerule, a client setting outside the [film profile](#film-profile) or a command's reply in the chat changes only right after an input of the same stage that the picture shows: a key other than the game's own keys, or any key or click on a screen. What a task of the script changes itself, and the reply to a command it did not type, fails even then. A key that the film's keyboard does not have fails too. What a second player's command changes while it runs is visible when the picture already shows the chat line `<name> /command` from the same stage. Without that line the command fails, and no exception allows it. A film allows one with `ClientGameTestStages.allowHiddenChange(context, name, reason)` for a stage or `allowHiddenChangeForTake` for the take, where the name is `gamerule <id>`, `config <file>`, `option <caption>`, `command reply` or the key's name. A setting that a mod changes only in memory leaves no trace the harness can see, and a config file does not say who wrote it, so only the time of an input counts there. | in the harness (`HiddenChanges`), reported at the stage's end marker | `CAUSE_TICKS` (20 ticks after the input) |
| R21 | An item that a stage lays into an inventory, a container or a crafting grid does not come out of its slot again unchanged, also not by a double click, and no stack is picked up and put back unused. The rest of a stack may go back and be used again. A film allows an item with `ClientGameTestStages.allowItemDetour(context, "minecraft:leather", reason)`. | in the harness, every click in a menu (`ItemDetours`) | none: the first one fails |
| R22 | The camera does not turn after the last input of a stage. Letting go of the sneak key is no input here. The result has to be in the picture from where the player acts. A film that shows something only a turn can show, such as the back of worn armor, says so with `ClientGameTestStages.allowClosingTurn(context, shown, reason)`. | in the harness, every turn of `ClientGameTestPlayerActions` (`ClosingTurn`) | `VISIBLE_DEGREES` |
| R23 | A graphics card drew and compressed the take: the metadata says `gpu.active` true, `videoEncoder` `h264_nvenc` and `fps` 60 or more. | by `scripts/trim_stages.py` before it cuts, `scripts/film_checks.py` and `scripts/verify_recording.py` | `CARD_ENCODER` in `scripts/film_checks.py` |
| R24 | The player neither walks nor turns in a stage, unless the film's code says why with `ClientGameTestStages.allowWalk(context, reason)` or `allowTurn(context, reason)`. A teleport, a push and a step against a wall are no walk. Read from the `tick` lines. | on the cut film, as R12 | `WALK_KEYS`, `VISIBLE_BLOCKS` and `PIXEL_DEGREES` in the script |
| R25 | A stage starts at the place and with the view at which the stage before it started, unless the film's code says why with `ClientGameTestStages.allowNewStart(context, reason)`. | on the cut film, as R12 | as R24 |
| R26 | Text appears one character a tick: a chat line, a command, a search field, a sign, an anvil name. A script that types a word at once, sets a text field, pastes, takes a suggestion or opens the chat with text in it fails. The name an anvil shows for its item and a field without the focus, such as the number beside a slider, are left out. A film that needs text at once says why with `ClientGameTestStages.allowInstantText(context, text, reason)`. `checkFilmSettings` finds `typeChars` and `setValue(text)` in the source already. | in the harness, every typed character and every change of a text field (`TextEntry`), reported at the stage's end marker | none: a second character in one tick fails |
| R27 | The film's keyboard and mouse do not cover the point that the cursor clicks or stops at in an open screen. `ClientGameTestMouse` makes room for it. A script that moves the cursor by itself does not. | in the harness, every press of the left or right button and the end of every glide (`KeyboardPlace`), reported at the stage's end marker | none: any such point fails |

- **The wait.** While a stage is open and a server is running, each client tick waits for the server to start its tick first (`RuntimeChecks.startClientTick`). The harness runs the two ticks in parallel, and a press sent before the server thread reaches its tick is handled at the head of that tick, ahead of the `START_SERVER_TICK` callback that publishes the tick number (`MinecraftServer.processPacketsAndTick`, `MinecraftServer.java:985-993` in the 26.3 server sources, runs `processQueuedPackets` before `tickServer`). Under CPU load that moved presses sent five client ticks apart to four and six server ticks apart.
- **Planned tick.** A press made after client tick N is sent in client tick N + 1, so its planned tick is the server tick that tick starts on. The server's side is the packet the press makes the server handle, counted on the server tick published at the start of the server's last tick, for the filming player only (`ServerGamePacketListenerImplMixin` names each packet's player, and a packet from another player counts for nothing): `ServerboundPunchPacket` (or a spear's `STAB` action) for an attack, at air too (`handlePunch`, `ServerGamePacketListenerImpl.java:1764-1770`), the player-input packet for movement, jump, sneak and sprint, the set-carried-item packet for a hotbar key, the drop and swap-with-offhand actions, and the use requests (`ServerboundUseItemPacket`, `ServerboundUseItemOnPacket`, `ServerboundInteractPacket`) for a use, counted when `handleUseItem`, `handleUseItemOn` or `handleInteract` receives them, so a request that spawn protection or a vanished target stops short of the game's use call still counts. A pick is answered by `ServerboundPickItemFromBlockPacket` or `ServerboundPickItemFromEntityPacket`, counted when `handlePickItemFromBlock` or `handlePickItemFromEntity` receives it. One packet answers one press: two attacks in a tick need two punch packets. A player-input packet carries every key that is down, so one packet answers every movement press of its tick whose key it carries, and a hotbar packet must carry the pressed slot. A hotbar press is planned for the server tick that the client tick which really sends its slot starts on: `RuntimeChecksPacketSendMixin` reports each `ServerboundSetCarriedItemPacket` the client sends (`MultiPlayerGameMode.ensureHasSentCarriedItem`, `MultiPlayerGameMode.java:310-316`), whichever path made the game send it (a use, an attack at an entity, a piercing attack, a drop, a held attack at a block through `continueDestroyBlock`, or the game mode's own tick). A hotbar press whose send is not seen is planned `StageChecks.HOTBAR_DELAY_TICKS` (1) tick after the tick that handles it, the lone-press path (`MultiPlayerGameMode.tick`, `:296-297`), so a press the game sent whose packet never arrives fails (a press the game never sent is taken back, see "What is judged"). One use click can send several requests (`Minecraft.startUseItem` tries both hands, `Minecraft.java:1691`), and the server receives one packet for each, so `RuntimeChecksPacketSendMixin` counts the use packets the client sends while one `startUseItem` runs, and the click needs one arrival for each (a click that sent nothing is taken back and judges nothing).
- **What is judged.** Every press of those keys in an open stage, from `RuntimeChecks.key`, except where the game sends the server nothing (`RuntimeChecks.expectedKind`): a screen is open, an attack, use or pick while an item is in use (a drawn bow, `Minecraft.java:1932-1948`), and a movement key that was already down. Attack, use, pick and hotbar presses are recorded when the key arrives and settled at the end of the client tick that handles them, from what the client sends, because the game applies every pending hotbar key first (ascending slot order) and only then the attack and use clicks (`Minecraft.java:1891-1903`, `:1946-1952`), so the item in hand, the target and the selected slot are not known at the key event. A use press is judged when `startUseItem` sent a request in the tick (the first presses up to the number of such clicks), and a hotbar press when a `ServerboundSetCarriedItemPacket` for its slot went out in the tick that consumes its click or the next (the first presses up to the packets sent for that slot). The game takes one click of a slot per tick, so the second click of a slot queued before a tick is consumed one tick later, and clicks the game clears when a screen opens are taken back. The rest are taken back too, so a slot key for the slot the game ends on, or a use click with nothing to use, fails nothing. For an attack: `RuntimeChecksPacketSendMixin` counts the attack packets the client sends in that tick (`ServerboundPunchPacket`, `Minecraft.java:1685` and `:1606`, or a piercing weapon's `STAB` action, `MultiPlayerGameMode.java:530-532`), the first presses up to that count are judged, and the rest are taken back, because the game drops a click while `missTime` is above 0, with busy hands, with a disabled item or when the item cannot attack (`Minecraft.java:1617`, `:1629`, `:1643`, `:1647`). A packet with no press behind it (a held attack) judges nothing, and a judged press whose packet never reaches the server still fails. A released attack key resets `missTime` to 0 at the end of each tick (`Minecraft.java:1590-1593`), so two released clicks 5 ticks apart are both judged. Attacks at air, drops and swaps of the offhand are judged. Any other key (a camera or interface key) is not judged: it sends the server nothing to match, so R1 has nothing to measure for it beyond the wait above. A stage with no server running is judged on R2 and R4 only.
- **Two clicks of one key inside one client tick.** `R1` judges each click the game really sends, and the table says how the game consumes them. Line numbers are `Minecraft.java` unless named.

| Key | How the game consumes two queued clicks | Packets and ticks | What R1 judges |
|---|---|---|---|
| Attack | `while (keyAttack.consumeClick())` (`:1946-1948`), discarded while an item is in use (`:1937-1938`) | one punch per handled click (`:1685`), a piercing weapon sends its `STAB` action instead (`MultiPlayerGameMode.java:530-532`), all in the same tick, and `missTime` above 0 drops a second attack at air (`:1617`, `:1677-1679`) | the k-th press is judged when the k-th attack packet went out, and a press the game dropped is taken back |
| Use | `while (keyUse.consumeClick()) startUseItem()` (`:1950-1952`), discarded while an item is in use (`:1940-1941`), and a held key repeats it once `rightClickDelay` is 0 (`:1965-1966`) | none while mining (`isDestroying`), otherwise per hand a use-on-block request that can be followed by a use-item request for the same hand (`MultiPlayerGameMode.java:318-330`, `:383-414`, `Minecraft.java:1722-1745`), so one call can send several requests in the same tick, up to four when both hands hold a plain item and the target is a block | the k-th press is judged when the k-th `startUseItem` call sent a request, and it needs one received packet for each request |
| Pick | `while (keyPickItem.consumeClick())` `:1954-1956`, discarded while an item is in use (`:1943-1944`) | one pick packet per click on a block or an entity (`Minecraft.java:2381-2393`, `MultiPlayerGameMode.java:571-577`) and none at air, same tick | the k-th press is judged when the k-th pick packet went out, and it needs one received pick packet. A pick at air is taken back |
| Inventory | `while (keyInventory.consumeClick())` (`:1905`) | opens a screen, or asks the server to open one when the player rides a vehicle with its own inventory screen (`Minecraft.java:1905-1912`, `LocalPlayer.java:412-414`) | not judged, because there is nothing for R1 to measure |
| Drop | `while (keyDrop.consumeClick()) dropItem()` (`:1925-1928`) | one drop action per click (`MultiPlayerGameMode.java:583-587`), none for a spectator, same tick | every press must arrive, so two clicks need two drop packets |
| Swap offhand | `while (keySwapOffhand.consumeClick())` (`:1918-1923`) | one swap action per click, none for a spectator, same tick | every press must arrive, so two clicks need two swap packets |
| Hotbar | `if (keyHotbarSlots[i].consumeClick())` (`:1894`), so one click of a slot per tick, slots in ascending order | a packet only when the selection differs from the last one sent, from the first action of the tick that syncs the slot or from `MultiPlayerGameMode.tick` at the head of the next tick (`MultiPlayerGameMode.java:296-316`) | click k of a slot is consumed in tick T + k and judged against a packet for that slot in that tick or the next, and a screen opening clears the queue (`Gui.java:263`, `KeyMapping.java:57-60`, `:122-125`) |
| Forward, back, left, right, jump, sneak, sprint | no click queue, `KeyboardInput.tick` reads `isDown()` once per tick (`KeyboardInput.java:23-33`, called at `LocalPlayer.java:800`) | one input packet only when the whole input differs from the last sent (`LocalPlayer.java:265-267`) | a second tap inside the tick cannot make a second packet, and one packet answers every press whose key it carries. A press and release before the tick samples makes no packet, and R1 then fails that press as never reaching the server, which is the signal that the script did nothing |

- **A film with no stage markers.** Each caption is a span: the caption's `showStep` opens a stage and the next different caption, or `stopRecording`, ends it, so R1 (presses in the span), R2 (the caption was on screen `STAGE_TAIL_TICKS` before the next), R3 and R6 (the settings held in the span) apply with no edit to the film. R4 has nothing to judge, because a caption change is the span's boundary. The spans only exist until the film's first `markStage`; after it the film's own markers rule. The event log keeps each span as one `span_start` line when it opens and one `span` line when it closes, so the offline checks (R2 after the cut, R3, the take checker) cover it as they cover a marked stage. A log that ends with a `span_start` no `span` line closes fails R1, R2 and R4 in the take checker, naming the span, and the flipbook judges its stretch up to the last tick as a stage. A log with no `span_start` lines (written before this line existed) is read as before.
- **Declaring.** `markStage(id, StageOptions)`, `pressCadence(context, options -> options.keyUse, gapTicks)` and `hold(context, ticks)` in `ClientGameTestStages`. A stage that pushes a caption on every tick needs `withLiveCaption()`.
- **Lifecycle.** The checks run from `RuntimeChecks.beginFilm`, which `ClientGameTestRecorder.startRecording` calls when the run is a film (`GameTestRecorderEnvironment.isFilm`: a recording, or a run with `minecraftmodconventions.clientGameTestRecorder.film=true`, which the `film` switch sets) and which gives each film a clean state (no stage, no span, no earlier film's markers), to `RuntimeChecks.endFilm`, which `stopRecording` calls. A plain client test goes through the same `ClientGameTestServers.withDedicatedServer` and `startRecording`, and is not checked, whatever its HUD does. `endFilm` ends the last caption span and fails R2 naming a marked stage that is still open: the film ended before its end marker.
- **Failing the take.** The event log keeps each stage's verdicts as `rule_check` lines. `recordClientGameTest` runs `scripts/flipbook.py` after every recording unless `GTR_RECORDING_FLIPBOOK=false`, and fails the recording when the script prints an `R2 FAIL` or `R3 FAIL` line (exit status 3).
- **Cost.** `StageChecks` writes into arrays sized once (`MAX_PRESSES`, `MAX_ARRIVALS`, `MAX_CADENCES`); `StageChecksTest.aSteadyStateTickAllocatesNothing` measures the heap over thousands of ticks, and `FilmProfileGuardTest.theComparisonOnAClientTickAllocatesNothing` does so for the R6 comparison. A stage that outgrows them fails R1 at its end marker.

### Flipbook

`scripts/flipbook.py VIDEO.mp4 EVENTS.jsonl META.json [--out DIR]` turns a recording into `VIDEO.flipbook/`, so a review can read every change on screen and every key the player pressed without sampling the film. It needs ffmpeg, ffprobe, Python 3 and an NVIDIA card, and reads the video, the [event log](#event-log) and the recording's metadata (`boundaries.selectedStartEpochSeconds` is where the video starts on the log's clock).

- **Stretches.** `stage_start` and `stage_end` lines cut the film into stages (a log with none is cut into one stage per caption instead, named by the caption's first `SPAN_NAME_CHARS` (40) characters). The frames before the first stage, between stages and after the last are stretches of their own, `unstaged-N`, so no frame is left out. Sheets are named `NN-<first stretch>.png`, or `NN-<first stretch>-to-<last stretch>.png` when a sheet holds several.
- **Sheets.** A sheet holds up to 4 rows of 5 tiles, so at most 20 drawn frames, 384 px wide each, labeled `f<frame> tick <world tick> (client <client tick>)`. Frames count from 0 in the video. A row holds tiles of one stretch only, so an input strip never spans two stretches. The rows of consecutive stretches follow each other down the sheets, which therefore hold several short stages. A band with the stretch's name stands above the first row of every stretch and above the first row of every sheet (`name (continued)` when the stretch began on an earlier sheet).
- **Repeats.** A frame is dropped when fewer than `CHANGED_PIXELS` (1) of the pixels of its 256-wide RGB picture have a channel that differs by more than `PIXEL_DELTA` (12) levels from the last frame drawn in its stretch, so any pixel past 12 levels makes a frame a change. The picture is in color because a gray one cannot see a change of color at the same brightness. A frame is compared with the last drawn frame and not the one before it, so a change too slow to pass the threshold from one frame to the next is drawn once it adds up. A stretch's first frame is always drawn. `index.md` lists every dropped frame as a range (`11-14 (of 10)` repeats frame 10), and `changed-pixels.csv` holds the count behind every decision. `--pixel-delta` and `--changed-pixels` change the two numbers.
- **How the numbers were chosen.** Measured on the two Accelerated Damage showcase takes of 28 Nov 2026 (2357 and 2332 frames, 1920x1080, 30 fps), counting each frame against the one before it. `PIXEL_DELTA`: the encoder's noise reaches past 4 levels in nearly every frame (only 89 and 60 frames have no pixel past 4 levels), and the share of frames with no pixel past the delta grows from 3-4 percent at 4 levels to 10-12 percent at 8, 14-15 percent at 12 and 17-18 percent at 24, so 12 sits where the curve flattens. `CHANGED_PIXELS`: the smallest change a reviewer needs is one digit of the caption. Counted in the caption's two lower lines alone, the 274 and 273 captions that change only in digits (`pushed 4.6 blocks` to `pushed 4.7 blocks`) changed 2 pixels at the least, 7 and 6 at the 10th percentile and 20 and 19 at the median, and 136 and 138 of them changed fewer than 20. In every case a frame was drawn at or within 3 frames after the change at any threshold from 1 to 20, but a still scene would have lost the ones under the threshold. At 1 a frame is a repeat only when no pixel passes the delta. That costs 130 images on the first take and 132 on the second, against 125 and 128 at 20. In the overlay's lower right corner a click changed at least 113 pixels (38 clicks on each take), so the overlay is not the limiting case.
- **Time.** A frame's time is the metadata's start plus its presentation time, the log's own clock. The screen shows a tick's caption later than the log's time for that tick. A check on both takes looked at the changes of the caption's last line that gave one clear jump in the video near the log's time (38 on each take). For 20 and 23 of them the new text first appears one frame after the first frame at or after the log's time, and the rest are scattered from 4 frames before to 7 after. The first tile of a stage can therefore still show the previous stage's caption (frame 349 of the first take).
- **Input strip.** Under each row of tiles is a band drawn from the log's `tick` and `input_end` lines, never from pixels, with the columns of the tiles above it. Column c covers the time from tile c's frame to the next drawn frame (the last one to the end of the stretch or of the video), so a mark sits in the column of the tile it follows. A row has one lane per key pressed or down under its tiles, in the order the stretch first uses them: a blue bar while the key is down, a green mark at a press, an orange mark at a release and a red mark with `t<tick>` at a press of a key that was already down (the log's `press_while_down`). Every press and release in the log is a mark of its own: several in one tick sit side by side, and their left-to-right order is a layout, not the order they happened in within the tick. A press and release in one client tick has no bar to show, so it is a short bar. A row with no input has one line that says so.
- **Crowded ticks.** When a key's marks in one tick are wider than the tile (49 presses while down, or 33 presses and 33 releases), the tick is drawn as one mark of each kind with its count (`x33`, and `t<tick> x49` for presses while down) so every event is counted and none leaves its tile. The index still has one line for each press while down.
- **Index.** `index.md` lists every press while down with its frame and sheet (`(1 of 2)` when a tick holds several), the ticks where a key has two or more events of one kind, then the sheets (one line for each stretch on a sheet), then for each stretch its frame range, drawn and repeated counts, and the repeat ranges.
- **One reading.** The card decodes the video once, shrinks every picture to 480 wide and hands the processor the small pictures and the strips of the keyboard's caps for the numbers below. The sheets take one more decode, and one ffmpeg writes all crops, reading only the pictures around the flagged frames. `scripts/trim_stages.py --flipbook DIR` takes the same numbers and crops from the decode that cuts the film, without the sheets.
- **Frame numbers and flags.** The script also writes `frames.tsv`, `flags.md` and `crops/` beside the sheets, for a review that checks every frame without looking at every picture. `frames.tsv` has a row for each frame: `luma` (mean brightness of a 480-wide gray picture), `chg` (mean change in that brightness from the previous frame, times 10), `LMB` and `RMB` (how many levels brighter that cap's strip of the input overlay is than the median of the A, S, D, Space, SHIFT and CTRL caps, so about 100 when lit and 0 when not), and `cap` (mean change inside the caption box, times 10). `flags.md` lists the log as frames, the runs of identical frames, and four flags, each with its crops: a cap lit (more than `LIT_EXCESS`, 45 levels) at a frame no logged press of that key explains (two flashes one unlit frame apart are two flags), a picture under `DARK_FRACTION` (a quarter) of the film's median brightness, `STILL_MIN_RUN` (3) or more frames in a row that change less than `REPEAT_DIFF` (0.04 levels) from the one before (the `STILL_FLAG_MAX`, 8, longest runs), and a caption box whose mean change is over `CAPTION_SPIKE` (5.0 levels) at one frame and again at the next but not before or after, unless the frame lies from `DARK_WINDOW_LEAD` (1) before a dark flag to `DARK_WINDOW_TRAIL` (4) after it. A cap flag has crops of the cap at its first frame and the next, zoomed 2 times, a caption flag crops of the caption box at the frame before, at and after, and a dark or still flag the whole frame, 480 wide. The thresholds are those of the frame-format comparison and were not tuned to any film.
- **Which frames a logged press explains.** The screen is `SCREEN_LAG_FRAMES` (1) behind the log. A press explains the frames from `LOG_LEAD_FRAMES` (1) before its cap lights to `LOG_TRAIL_FRAMES` (2) after the release is drawn. The overlay draws one queued press or release a frame and draws a queued press only once the cap before it has faded to dark (`InputOverlayState.frame`, a fade of `OVERLAY_TRANSITION_MS`, 100 ms, from `InputOverlay.TRANSITION_NANOS`), so presses logged in one tick explain one stretch of frames after another. A press logged before the film starts or after it ends explains only the frames its window reaches. These values come from reading the overlay's code and from the comparison's films, whose logs were built from the pictures. No recording with its real event log has been checked against them.
- **Overlay geometry.** The recording's metadata does not say where the input overlay's caps or the caption panel are, so the script derives them from the recorder's layout rules, which it keeps as `CAP_CELLS`. `InputOverlayFlipbookGeometryTest` fails when they and `FilmKeyboard` differ. Every recording runs with the recorder's options at GUI scale 3, whatever its profile (`ClientGameTestOptions`), and Minecraft lowers that scale until the GUI is at least 320 by 240 (`Window.calculateScale`), so a 1920x1080 or 1280x720 film is at scale 3 and a 1280x600 film at scale 2. The keyboard sits in the bottom right corner (`InputOverlay.videoRects`). The caption box sits in the top right corner and is as wide and tall as the widest panel the profile allows (`ClientGameTestRecordingHud.panelWidth` and `panelHeight`), 4 lines for the `showcase` profile (the header, title, subtitle and detail) and 10 for any other. A recording whose overlay is elsewhere, for example because a performance overlay or the chat moved it, or whose font widens the caps, needs `--gui-scale N`, `--cap NAME=X,Y,W,H` (NAME is one of `W`, `A`, `S`, `D`, `Space`, `LMB`, `RMB`, `SHIFT`, `CTRL`) or `--caption-box X,Y,W,H`, in video pixels.
- **Caption box and the comparison.** The comparison measured its caption box on three films' captions: 975 by 125 px at the top right, `--caption-box 930,10,975,125` at 1920x1080. The recorder's box now starts at x 1047, so it no longer covers the left end of those captions, and the counts below are from its earlier, wider box. On the comparison's three faulted films the recorder's box finds 11 of 12 planted faults and the measured box finds 12: with the recorder's box the wrong caption at frame 440 of the Accelerated Damage film is missed, because a natural caption change at frames 442 and 443 makes four frames in a row spike. The recorder's box stays the default so that it covers every caption the recorder can draw, and `--caption-box` selects the measured one.
- **Output directory.** A run writes `flipbook-manifest.json` with the names of its files, and the next run into the same directory removes those files and no others. A directory that holds files and no manifest is refused before the video is read and before anything is deleted. A file, directory or symlink (even a dangling one) that the manifest does not list is never overwritten or written through: if a sheet, `index.md`, `changed-pixels.csv`, `frames.tsv`, `flags.md`, `crops/` or a temporary `.graph` file would take its name, the run stops before it removes or writes anything. It stops the same way when `crops/`, or any directory on the way to a file the manifest lists, has become a symlink, so nothing is removed or written outside the output directory.
- **After each recording.** `recordClientGameTest` runs the script, which the plugin jar carries, on the recording host once the metadata is written, unless `GTR_RECORDING_FLIPBOOK=false`. It also checks R2 (every stage held through its end marker and the tail) and R3 (no still run longer than `MAX_FROZEN_FRAMES` outside a hold) and fails the recording on either, with the rule named in the message. Any other failure of the script is a warning: the recording is already saved.

### Take checks before keeping a recording

`tools/take-checks/take_checks.py` reads a take's per-tick CSV and event JSON lines. A `FAIL` rejects the take, so the helper fixes the scenario before recording again.

```shell
python3 tools/take-checks/take_checks.py --ticks samples.csv --events events.jsonl
```

Thresholds live in `tools/take-checks/take-checks.toml`. Each check has one named entry with its value, unit and source note. A missing stream prints `NOT EVALUATED` with its reason and never passes silently. The [take-check format and coverage](docs/TAKE-CHECKS.md) describes the event types, sample columns, Baritone mapping and instrumentation gaps.

```shell
python3 -m unittest discover -s tools/take-checks/tests -v
```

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

The harness starts the server, connects the client, and always disconnects, finishes the recording and stops the server, even when the callback fails. The optional `beforeJoin` callback (also with a `Properties` argument) runs after the server has started and before the client connects; a recording is trimmed to start 0.5 s (`GTR_RECORDING_PRE_PADDING_SECONDS`) before the first world tick, so setup done there (blocks, entities, game rules, teams) never shows. To place the client player, set the world spawn there: `minecraftServer.setRespawnData(LevelData.RespawnData.of(Level.OVERWORLD, pos, yaw, pitch))` plus `GameRules.RESPAWN_RADIUS` set to `0` puts a new player on that block, facing that way. A player that joins in `beforeJoin` (a Carpet fake player) takes a slot, so raise `max-players` in the properties for it. Java helpers live in `io.github.brainage04.minecraftmodconventions`.

### UI checks

`UiChecks` opens a mod's screens and HUD elements at every GUI scale that fits a 1920x1080 window and in the game's default 854x480 window. It reads the bounds of the widgets and the drawn text, and reports:

- rows that do not start and end where the other rows do
- gaps between neighbors that differ
- right-hand buttons of different widths
- labels closer to a button's side than the space above and below them, including on custom widgets. Widen the buttons to match their row or column. If they no longer fit, put equal buttons on the first row and let the next button span the whole row
- text that is cut off, overlaps something or leaves the screen. A screen without the blur behind it must also stay clear of the registered HUD elements
- a HUD element that moves or resizes when only its numbers change
- a screen that moves by itself in its first second and has no setting that turns motion off

A mod registers its screens and HUD elements once, in a client GameTest that is already in a world:

```java
UiChecks.forMod("example")
        .screen("Waypoints", () -> new WaypointsScreen(null))
        // a screen that only the server or a key can open
        .screenOpenedBy("Shop", context -> openShop(context, server))
        // widgets the mod adds to one of the game's screens: only these are judged
        .vanillaScreen("Trading", context -> openTrades(context, server), widget -> isMine(widget))
        .hud("Position", graphics -> hud.render(graphics))
        // each step changes numbers the HUD shows and leaves its words alone, and the last one puts them back
        .changeNumbers(context -> server.runCommand("tp @a 1234 64 1234"))
        .changeNumbers(context -> server.runCommand("tp @a 8 64 8"))
        // the mod's own option, where false turns motion off
        .motionSetting(() -> config.animations, on -> config.animations = on)
        .run(context);
```

Findings are warnings: the log names each one with its size in GUI units, and `ui-checks/<mod id>/report.md` in the client's run directory lists them with a marked screenshot each. The report ends with what the check saw on each screen, so a HUD element that drew nothing stands out. `.failOnFindings()` turns the findings into a failed test.

The game's own look is never a finding. Its screens, its option lists and screens built by Cloth Config or YACL are skipped, and centered buttons of the game's standard widths (120, 150 and 200) or square icon buttons may be narrower than the rows above them. A gap of 12 or more counts as the space between two sections and may differ.

`./gradlew uiChecksFixture` runs the checks on one bad and one good case each (it needs `xvfb-run`).

### Message check

Every GameTest run, on both loaders, on servers and in clients, collects the chat, title and action bar messages that the mod's own code sends or shows, and fails after the tests when one is not fit for players:

| Rule | Fails on |
| --- | --- |
| `RAW_ID` | `minecraft:iron_ore`, `#c:ores/iron`, `block.minecraft.iron_ore`. `Iron Ore (minecraft:iron_ore)` passes, for an id that the player types |
| `SETTING_KEY` | an unquoted word such as `never_arrived` or `showDate`, a line that is only a setting's key, or a line that starts with a lower-case word and a colon, such as `gap: 4` |
| `PLURAL` | `1 entries`, `all 1 map chunks` |
| `LABEL_MISSING` | a chat message that does not start with `[<mod_name>]`, unless an earlier line of the same answer, or of lines that reach the player at once, does. Titles and the action bar need no label |
| `LABEL_REPEATED` | a second label in one message or in one command's answer, or the mod's name right after the label |
| `INDENTED` | a chat line that starts with spaces. The check reads the text before the game wraps it, so the space that the game puts in front of a wrapped line does not count |
| `YELLOW` | a chat line that is mostly yellow or gold |
| `COLORS` | a chat message without the colors of BrainageLib's [`AnswerRows`](https://github.com/brainage04/BrainageLib/blob/main/docs/API.md#command-feedback) |

`COLORS` wants the label, headings and names gray (a heading may name its subject like a value), values white, `On` green, `Off` red (`enabled` and `disabled` fail), and what a player can click or type aqua. What a value was before stands in gray with an arrow behind it (`Price: 9 → 7`), and a value that ends in `(unchanged)` or `(gone)` is all gray. It looks at names with their values (`Gap: 4`, `The panel is now Off.`), headings that end in a colon, lists with `- `, lines of a help page (`/maptool next - opens the next map`) and lines of `[clickable words]`. A sentence can be green, red, white or gray, but the lines of one answer can't all be green or all be red. A red error may end in a colon, before the entries it is about. The game's own colors for items pass as values, but the gray of its enchantment names does not.

A message counts as the mod's own when a class of its `main` or `client` source set is on the call stack. The game's own translated messages are skipped with their arguments, unless the translation is only a frame such as `[%s] %s`. The echo of a reply to the other operators is skipped too, and `SETTING_KEY` skips the words of a command that the text tells the player to type. In sentences it also skips exact usernames from server joins and the client's player list.

An exception is a line in the mod's `gradle/message-exceptions.txt`, with a reason:

```text
LABEL_MISSING | ^\[riverside_live\] | a Twitch viewer's message carries the viewer's name instead
```

The collected messages are in `build/minecraftmodconventions/messages/<task>/messages.txt` of the loader's project, each with the color code of every character (`7` gray, `f` white, `.` without a color, `*` any other color that the game gave a name).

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

- **The server.** The task downloads Mojang's dedicated server jar for `minecraft_version` once into `<Gradle user home>/caches/minecraftmodconventions/vanilla-server/<version>/`, checked against Mojang's published SHA-1 (later runs use it offline), and starts it with the client's Java and `-Xmx1G` in a fresh `build/run/vanillaServer` (`fabric/build/...` in a multi-loader mod): offline mode, no whitelist, a flat creative world (`force-gamemode`), `127.0.0.1` on a free port. The client gets `127.0.0.1:<port>` in `MINECRAFTMODCONVENTIONS_VANILLA_SERVER`; the server is stopped when the client exits, also when it fails. Its console is `build/run/vanillaServer/console.log`, and the task logs its join, leave and disconnect lines.
- **The run fails** when the client GameTests fail, and when no client joined the server, since then nothing was checked (a missing entrypoint, say). All of the mod's client GameTests run, as in `runProductionClientGameTest`; the vanilla checks do nothing outside this task, so the ordinary client run and `runAllGameTests` are unchanged.
- **`checkCreativeItems`** joins the server and asserts: the mod's signal says the server lacks the mod; the player is in creative; no creative tab and no search result offers one of its items; a hotbar saved with one loads it empty; taking one into the hotbar in creative leaves the client connected and the slot empty. `CreativeItems.withExtraChecks(client -> ...)` adds the mod's own checks, which run on the client thread while it is still connected. Last, it sends the held-back `set_creative_mode_slot` packet with the mod's item directly and expects the server to drop the client with that decode error, so a pass also shows the check would catch the kick.
- **Other checks against a vanilla server:** `VanillaServerClientGameTests.withVanillaServer(context, test -> ...)` joins, runs `test`, checks the client is still connected, and leaves; `assertConnected(context, message)` checks it at any point.
- The server startup counts against the client's [startup deadline](#automated-client-launches) (300 s), as it happens inside the same task.

## Production GameTests

```gradle
productionGameTests {
    runtimeModDependencies.add("me.fzzyhmstrs:fzzy_config:${fzzy_config_version}")
    runtimeLibraryDependencies.add("com.github.twitch4j:twitch4j:${twitch4j_version}")
}
```

Loom's production runs do not inherit the dev classpath, so extra mods and libraries must be listed here; Fabric API is added automatically. Tasks: `productionGameTestJar`, `runProductionClientGameTest` (Xvfb by default), `runVanillaServerClientGameTest` (the same client against a vanilla server, see [vanilla-server checks](#vanilla-server-checks)), `runProductionServerGameTest`, and in single-loader builds `runAllProductionGameTests` (multi-loader builds use the root `runAllGameTests`; neither includes the vanilla-server run). `includeClient`, `includeServer`, `clientUseXvfb`, `clientSilenceAudio`, `clientJvmArgs` and `serverProgramArgs` override the defaults. Under `recordClientGameTest`, `client-gametest-recorder` turns `clientUseXvfb` and `clientSilenceAudio` off, so the production client uses the recorder's display and audio sink.

`runProductionClientGameTest` runs with Java's first compiler alone (`-XX:TieredStopAtLevel=1`), which took SimpleTPA's test a quarter less processor time. A recording keeps both. `clientJvmArgs.add('-XX:TieredStopAtLevel=4')` turns the second one back on.

## Publishing

`mod-publishing` enables a destination only when its block is configured:

```gradle
modPublishing {
    github { repository.set("brainage04/example-mod") }
    modrinth { projectId.set("example-project") }
    curseforge { projectId.set("123456") }
}
```

`publishGithub`, `publishModrinth` and `publishCurseforge` can be retried independently; `publishMods` runs all enabled ones. The Modrinth description is synced from `README.md` and the icon from `assets/<mod_id>/icon.png`. `build` and `check` never contact these services.

`maven-central-publishing` is for libraries. See [docs/PUBLISHING.md](docs/PUBLISHING.md) for credentials and the release command.

## Workflows

Consumer workflows call these and only supply triggers, profiles, artifact patterns and project IDs:

- `reusable-mod-build.yml` – `build` (`ci_build_task` in `gradle.properties` overrides it). A mod that also calls `reusable-production-gametests.yml` passes `skip_fabric_gametests: true`, since `runAllGameTests` runs the suite that Loom adds to `check`
- `reusable-client-gametests.yml` – Fabric client GameTests (`:fabric:runProductionClientGameTest`). Films are not recorded on GitHub, whose machines have no graphics card
- `reusable-production-gametests.yml` – `runAllGameTests`, every development and production GameTest run, including integration GameTest suites, which fetch and build their extra mods in Gradle (`gradle_task` overrides it)
  A consumer with its own exact-coverage sharding runner may set `test_runner: tools/run_production_shards.py`.
  The workflow invokes that repository-local Python script with `build/test-lanes/ci` followed by
  `--no-daemon` and `gradle_task` arguments, instead of invoking Gradle directly. The CI job's
  existing memory admission remains authoritative; the script must not acquire a second heavy slot.
- `reusable-neoforge-gametests.yml` – `:neoforge:runProductionServerGameTest` alone (`gradle_task` overrides it, for example with `:neoforge:runGameTest`)
- `reusable-multiloader-release.yml` – GitHub, Modrinth and CurseForge release of both loader JARs

`reusable-config.yml` reads the `ci_*` keys of `gradle.properties` once per run and returns them as `settings`, which the build and the two GameTest workflows require. It also returns `run_gametests`. This is `false` when a push changes only `docs/` or Markdown files at the root and the `build` run of the push before it passed. The caller grants `actions: read`, which that check needs:

```yaml
permissions:
  actions: read
  contents: read

jobs:
  config:
    uses: brainage04/MinecraftModConventions/.github/workflows/reusable-config.yml@v3.16.0

  build:
    needs: config
    uses: brainage04/MinecraftModConventions/.github/workflows/reusable-mod-build.yml@v3.16.0
    with:
      settings: ${{ needs.config.outputs.settings }}
```

The config job runs before `ci_runner` is known, so it runs on `ubuntu-24.04`. A repo with its own runner names it in its Actions variable `CI_CONFIG_RUNNER`, in the same JSON form.

`runAllGameTests` includes the client run of `reusable-client-gametests.yml`. When that job runs the suite in the same workflow run, the production job passes `gradle_task: runAllGameTests -x :fabric:runProductionClientGameTest`, and the client job names the same task in its own `gradle_task`. When it is switched off, the production job keeps the plain `runAllGameTests`. The template's `build.yml` picks between the two.

The client and production GameTest workflows set `SDL_VIDEO_FORCE_EGL=1` for the steps that start a client. Minecraft 26.3 asks SDL3 for an sRGB-capable OpenGL framebuffer, and Ubuntu 24.04's Xvfb (21.1.12) offers no sRGB-capable GLX visual, so through GLX the client fails with "Couldn't find matching GLX visual" before any test runs. Through EGL it finds one. This holds on self-hosted runners built from Ubuntu 24.04 too, so the workflows force EGL on every runner, and every runner needs EGL installed: `libegl1` and `libegl-mesa0`. The client workflow's package step installs them with the rest of its packages through `sudo apt-get`. The production workflow installs them through `sudo apt-get` only when `libEGL.so.1` or `libEGL_mesa.so.0` is missing, so a self-hosted runner without sudo or apt runs it as long as its image has both.

The build and GameTest workflows take `timeout_minutes`, the time limit of each step that runs Gradle (default 20, client GameTests 40); a mod whose `runAllGameTests` takes longer passes its own. The jobs themselves may take 360 minutes, so a self-hosted runner can hold a job until it has capacity (for example in a job-started hook) without eating into the steps' limits. None of them passes `--refresh-dependencies`: it made every job re-check every dependency against the remote repositories, and a network hiccup failed the build.

A mod that depends on an owned library that is not on Maven Central (BrainageLib) passes `prepare_siblings`, a space-separated list of brainage04 repositories, to `reusable-mod-build.yml`, the three GameTest workflows and `reusable-multiloader-release.yml`. Each one is cloned into `../<name>` and published with `publishAllPublicationsToLocalRepository`, so its `siblingMaven(...)` declaration resolves from `../<name>/build/local-repo`. An entry is `Name` for the repository's default branch, or `Name@ref` to pin a branch, a tag or a full commit sha, which builds against a sibling that is not released yet:

```yaml
    with:
      prepare_siblings: BrainageLib@release/2.0.0 MinecraftModConventions@v3.5.0
```

A pinned entry is fetched at depth 1 and checked out detached, so the build sees exactly that commit; a bare `Name` clones the default branch as before. Pinning this repository's own plugin works when the consumer's `settings.gradle` resolves it from `../MinecraftModConventions/build/local-repo` (every mod generated from the templates lists it in `pluginManagement`), because the step publishes both the runtime library and the Gradle plugins into that repository.

A mod that jar-in-jars the Baritone fork passes `prepare_baritone: true` to the same workflows. Each Gradle build then first clones the fork's `minecraft-<minecraft_version>` branch into `../baritone` and runs its `publishAllPublicationsToLocalBaritoneRepository`.

A build that clones a private brainage04 repository (SparringBots' `gitMod` of the private BrainageMinigames, or a private `prepare_siblings` library) passes `git_ssh_repositories`, the space-separated repository names, and the secret `git_ssh_key`, the private half of a read-only deploy key for them, to `reusable-mod-build.yml`, the three GameTest workflows and `reusable-multiloader-release.yml` (which forwards both to its prepare, Modrinth and CurseForge jobs); `reusable-release-prepare.yml`, `reusable-publish-modrinth.yml` and `reusable-publish-curseforge.yml` take them directly. `reusable-publish-github.yml` clones nothing but the public Baritone fork and takes neither. Right after the stale-sibling cleanup the job writes the key with mode 600 into `${RUNNER_TEMP}/git-ssh` and exports `GIT_SSH_COMMAND` (that key only, host keys recorded in a `known_hosts` file in the same directory) plus `GIT_CONFIG_COUNT`/`GIT_CONFIG_KEY_n`/`GIT_CONFIG_VALUE_n` through `$GITHUB_ENV`, before any `prepare_*` clone and the Gradle builds. They rewrite `https://github.com/brainage04/<name>.git` to `git@github.com:brainage04/<name>.git` for the later steps of that job only; nothing is written to the global git config or `~/.ssh`, and a final `if: always()` step deletes the directory. Without the secret the step does nothing.

```yaml
    with:
      git_ssh_repositories: BrainageMinigames
    secrets:
      git_ssh_key: ${{ secrets.BM_DEPLOY_KEY }}
```

Self-hosted runners keep their work tree between jobs, so every reusable workflow job deletes everything beside its checkout (`..`) right after checking out, before any `prepare_*` step; a stale `../MinecraftModConventions` would otherwise be picked up by `settings.gradle`'s `includeBuild` in place of the released plugin.

## Mod consistency

`scripts/mod_consistency.py` compares every published mod with the shared versions, dependency entries and license, and fails on reflection in shipped code or a missing Fabric or NeoForge edition. With `--stores` it also checks that the next version skips no number and that GitHub, Modrinth and CurseForge have the same releases.

```shell
./scripts/mod_consistency.py [--rev HEAD] [--stores] [--json report.json] [mod...]
```

It reads the committed files at `origin/HEAD` of the clones beside this one, so fetch them first. Minecraft and Java come from the `baseline` in `scripts/mod-fleet.json`. Fabric Loader, Fabric API, NeoForge, MinecraftModConventions and BrainageLib must be the latest release, which each run looks up. The mods, their known exceptions and the oldest loaders players may use are in `scripts/mod-consistency.json`. Each exception has a reason, and either the text in the mod's own files that proves it or the date it was decided. An exception fails when that text is gone or when it matches nothing. Reflection has no exceptions, not even for the GameTest helpers in this repo: a project that uses it fails until its code changes.

## Move every mod to a new version

`scripts/mod_sweep.py 3.11.0 --template ../ModernMinecraftModTemplate --work DIR` finds every repo that uses these conventions on GitHub, clones it, sets the versions, copies the template's shared files, and builds and tests it. `--plan` lists the branches to merge first, `--local-repository build/local-repo` rehearses a version that is not published yet, and `--land` pushes each mod that passed. Run it with `--help` for the rest.

Run `scripts/film_version.py CHECKOUT` when you send a film or gallery to a queue. It fails for a mod that is not on the newest published version, because the newest film checks would not run on it. The job keeps the version it was sent with. `recordClientGameTest` and `captureGallery` fail only for a version older than `scripts/oldest-film-version` on `main`. Raise that file when a recording fault makes the films of older versions useless.

## Fleet audit

`scripts/mod_fleet.py` checks every sibling mod against the versions, structure, workflows and recording policy in `scripts/mod-fleet.json`, and can record them all. `--private-manifest FILE` adds the `repositories` of a JSON file kept outside this public repo.

```shell
./scripts/mod_fleet.py audit --github --strict
./scripts/mod_fleet.py record [--include <repository>] [--dry-run]
./scripts/mod_fleet.py vanilla-identity [--output hits.md]
./scripts/mod_fleet.py vanilla-tags --tag-data <directory> [--output hits.md]
./scripts/mod_fleet.py world-height [--output hits.md]
```

`record` writes to a timestamped `~/Downloads/minecraft-mod-gametest-recordings-*` directory; `--output <dir> --resume` reruns only the repositories that failed. For a new Minecraft release, pass `--minecraft-version`, `--loader-version`, `--fabric-api-version`, `--java-version` and `--conventions-version` to `audit`, then update the manifest.

`vanilla-identity` lists the lines `checkVanillaIdentity` would flag in every git checkout beside this one, including mods that do not use the conventions plugins. `vanilla-tags` does the same for `checkVanillaTagIdentities` and names the tag each line should ask about; it reads the vanilla tags from `--tag-data`, the `data/minecraft/tags` directory of a decompiled Minecraft tree. `world-height` lists the literal overworld build limits `checkWorldHeight` would flag.
