# CurseForge publishing

A mod made from ModernMinecraftModTemplate publishes to CurseForge from `.github/workflows/release.yml`, alongside the GitHub release: the store jobs need only the `config` and `prepare` jobs, so they run in parallel with it and publish even if it fails. It is optional and off until the mod turns it on. [MODRINTH.md](MODRINTH.md) covers Modrinth and [RELEASE.md](RELEASE.md) covers cutting the release.

The CurseForge jobs in that workflow upload the built release jars as CurseForge files. They do not create the project and they do not sync its page.

## What you set up by hand

1. Create the project at <https://authors.curseforge.com>: name, summary, logo, class Mods, main and additional categories, licence and distribution. Upload `docs/icon/icon.png` as the project logo: the same valid 512x512 PNG of at most 524288 bytes that is byte-identical to every in-jar `assets/<modid>/icon.png`, so CurseForge, Modrinth and the jar share one icon. The description is not synced by the release (the `mod-publishing` plugin has no description code), so paste it by hand.
2. Copy the numeric project id from the project page.
3. Create a CurseForge API token and keep it for the secret below.

## Required settings

Turn publishing on in `gradle.properties`:

```properties
ci_publish_curseforge=true
curseforge_project_slug=<slug from the project URL>
```

The release run fails with a message naming `curseforge_project_slug` when `ci_publish_curseforge` is true and the slug is empty. A PR or push build reads neither property.

Add these to the GitHub repo:

| Name | Kind | Value |
|---|---|---|
| `CURSEFORGE_PROJECT_ID` | repo variable | the numeric project id |
| `CURSEFORGE_TOKEN` | repo secret | the CurseForge API token |

`release.yml` passes them to `reusable-multiloader-release.yml` as `curseforge_project_id: ${{ vars.CURSEFORGE_PROJECT_ID }}` and `curseforge_token: ${{ secrets.CURSEFORGE_TOKEN }}`. A release with no token skips CurseForge and prints a notice. A token with no project id fails the job with `Missing CurseForge project id.`

## What the release uploads

- The Fabric jar, then the NeoForge jar (`<archives_base_name>-neoforge-*.jar`) when the mod has a `neoforge` project. The jobs are `curseforge-fabric` and `curseforge-neoforge`.
- The Minecraft version from `minecraft_version` and the Java version from `java_version` in `gradle.properties`.
- Client and server environment from `mod_side`.
- The release notes from the annotated tag, the same text as the GitHub release and Modrinth.
- The release type from the tag: `alpha` in the tag gives alpha, a `-` or `beta`, `rc` or `pre` in it gives beta, anything else gives release.

## Run it locally

`./gradlew :fabric:publishCurseforge -PpublishCurseforge=true -PcurseforgeProjectId=<id> -PcurseforgeProjectSlug=<slug>` with `CURSEFORGE_TOKEN` in the environment uploads the Fabric jar. Add `-PmodPublishingDryRun=true` to check the settings without a token.
