# MinecraftModConventions

MinecraftModConventions provides Gradle plugins, GitHub workflows and client GameTest helpers for Fabric and NeoForge mods. Use 3.1.x or later for Minecraft 26.3 and 3.0.x for Minecraft 26.2.

## Installation

For a new Minecraft 26.3 mod, use Java 25 and follow the [ModernMinecraftModTemplate setup](https://github.com/brainage04/ModernMinecraftModTemplate/blob/main/docs/DEVELOPMENT.md). For an existing mod, choose the plugin by project layout:

- [Shared sources](docs/MOD_BUILDS.md#multi-loader-mods): apply `multiloader-mod-conventions` at the root. Include `common` and `fabric`, plus `neoforge` if you support NeoForge.
- [Single Fabric project](docs/MOD_BUILDS.md#single-loader-fabric-mods): apply `fabric-mod-conventions` and add the [plugins](docs/MOD_BUILDS.md#plugins) you need.

1. Copy `pluginManagement` from the template's [settings.gradle](https://github.com/brainage04/ModernMinecraftModTemplate/blob/main/settings.gradle). Include your modules after that block.
2. Set these values in [gradle.properties](https://github.com/brainage04/ModernMinecraftModTemplate/blob/main/gradle.properties):
   - Mod: `mod_id`, `mod_name`, `mod_version`, `maven_group`, `archives_base_name`
   - Versions: `minecraftmodconventions_version`, `java_version`, `minecraft_version`, `loader_version`, `fabric_api_version`, plus `neoforge_version` for the NeoForge module
3. Apply the plugin in the root `build.gradle`. For a single Fabric project, replace `multiloader-mod-conventions` with `fabric-mod-conventions`.

   ```gradle
   plugins {
       id "io.github.brainage04.multiloader-mod-conventions" version "${minecraftmodconventions_version}"
   }
   ```

## Checks

Run `./gradlew build` to build the mod and run the [quality checks](docs/QUALITY_CHECKS.md). For a shared-source project, run the [GameTest suites](docs/GRADLE_RUN_TASKS.md) too:

```shell
./gradlew --no-daemon build runAllGameTests
```

Run [vanilla-server checks](docs/CLIENT_GAMETESTS.md#vanilla-server-checks) separately.

### Integration GameTests

Define an [integration suite](docs/MOD_BUILDS.md#integration-gametests) to test with extra mods from Maven or a pinned Git commit.

## Documentation

- [Mod builds](docs/MOD_BUILDS.md) – plugins, source sets, sibling dependencies and production GameTests
- [Client GameTests](docs/CLIENT_GAMETESTS.md) – player input, positive and negative cases, film settings and captions
- [Recording](docs/RECORDING.md) – capture video and sound, read the event log and [check a take](docs/TAKE-CHECKS.md)
- [Gallery images](docs/GALLERY.md) – camera settings, worlds and player gear
- [Publishing](docs/PUBLISHING.md) – configure destinations for mods and publish libraries to Maven Central
- [Mod releases](docs/RELEASE.md) – release a mod on [Modrinth](docs/MODRINTH.md) or [CurseForge](docs/CURSEFORGE.md)
- [Workflows](docs/WORKFLOWS.md) – reusable GitHub Actions and checks across mods
- [Migration to 3.8](docs/MIGRATION.md) – move workflow inputs to `gradle.properties` and update films
- [Release notes](docs/RELEASE_NOTES.md) – changes by version
