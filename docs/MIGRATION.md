# Migrating a mod's workflows to 3.8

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
| `curseforge_project_slug` | `curseforge_project_slug`, required when `ci_publish_curseforge=true` |
| `additional_artifact_pattern` | derived: `<archives_base_name>-neoforge-*.jar` when the repo has a `neoforge` directory |
| `release_name` | derived: `<mod_name> <tag>` |
| `check_scripts`, `run_template_smoke` | derived: on only in `brainage04/ModernMinecraftModTemplate` |

The build also runs `scripts/conventions_check.py`: no `todo` or `notes` file at the repo root or in `docs/`, and the workflows, Gradle wrapper, `LICENSE`, `.editorconfig`, `.gitattributes` and `.java-version` match the template commit named in `scripts/conventions-template-ref`. The check also fails a mod whose root or `docs/` holds a Markdown file named with migration, moved, renamed, history, tombstone or replaces as a whole word, or a `docs/` copy of an MMC page (`MODRINTH.md`, `RELEASE.md`, `GRADLE_RUN_TASKS.md`, `CURSEFORGE.md`), or a `docs/` page with at most 3 lines of text outside headings and link targets that says it moved (has moved, moved to, now lives at, was renamed, replaced by, see instead). `CHANGELOG.md` is exempt. A mod that cannot match a file or needs to keep such a doc is listed with its reason in `scripts/conventions-exceptions.json`. A mod that needs a dynamic client GameTest profile (a profile chosen by `workflow_dispatch` input or tag) keeps its own `build.yml` and is listed there.

Films on 3.8: a film that changes a [film profile](CLIENT_GAMETESTS.md#film-profile) setting (`fov`, `cameraType`, `renderDistance`, `particles`, `hideGui`, `guiScale`) fails R6 unless it calls `allowSetting` for the stage or `allowSettingForTake` for the take. `endStage` with a hold and `showStepAndHold` now add the [minimum caption time](CLIENT_GAMETESTS.md#shooting-a-recording) in every client GameTest that calls them, filmed or not (neither method checks for a film run), so a test that relied on a short hold or none gets longer. SimpleTPA's film is the one the 3.8.0 notes name. No other mod's film was checked for either change.
