# CurseForge publishing

A mod made from ModernMinecraftModTemplate publishes to CurseForge from `.github/workflows/release.yml`, alongside the GitHub release: the store jobs need only the `config` and `prepare` jobs, so they run in parallel with it and publish even if it fails. It is optional and off until the mod turns it on. [MODRINTH.md](MODRINTH.md) covers Modrinth and [RELEASE.md](RELEASE.md) covers cutting the release.

The CurseForge jobs in that workflow upload the built release jars as CurseForge files. They do not create the project or change its page. `scripts/curseforge_sync.py` does that from Thomas's PC, see [Project page](#project-page).

## What you set up by hand

1. Create the project with `scripts/curseforge_sync.py REPO --create`, then submit it for review on the site.
2. Copy the numeric project id from the project page.
3. Create a CurseForge API token and keep it for the secret below.

## Required settings

Turn publishing on in `gradle.properties`:

```properties
ci_publish_curseforge=true
project_slug=<slug from the project URL, the same on Modrinth>
```

The release run fails with a message naming `project_slug` when `ci_publish_curseforge` or `ci_publish_modrinth` is true and the slug is empty. A PR or push build reads none of these.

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

`./gradlew :fabric:publishCurseforge -PpublishCurseforge=true -PcurseforgeProjectId=<id>` with `CURSEFORGE_TOKEN` in the environment uploads the Fabric jar. Add `-PmodPublishingDryRun=true` to check the settings without a token.

## Project page

`scripts/curseforge_sync.py` creates and updates a project page through the internal API of <https://authors.curseforge.com>. CurseForge's documented [Upload API](https://support.curseforge.com/en/support/solutions/articles/9000197321-curseforge-upload-api) only uploads files.

```bash
python3 scripts/curseforge_sync.py REPO --dry-run          # print live and wanted values, write nothing
python3 scripts/curseforge_sync.py REPO                    # write every changed field
python3 scripts/curseforge_sync.py REPO --only slug,links  # write only these
python3 scripts/curseforge_sync.py REPO --create           # create a project that does not exist yet
python3 scripts/curseforge_sync.py --export-json           # print every project's live page
```

### Where the values come from

| Field | Source |
|---|---|
| `slug` | `project_slug` in `gradle.properties` |
| `summary` | `mod_description` in `gradle.properties` |
| `name` | `title` in `.modrinth/project.json`, else `name` in `fabric.mod.json` |
| `description` | `README.md`, with relative links made absolute. One that contains `<` is saved as HTML, because CurseForge escapes it in Markdown, and `<details>` sections become headings |
| `primary_category_id`, `sub_category_ids` | `categories` and `additional_categories` in `.modrinth/project.json`, mapped to CurseForge's ids |
| `links`, `wiki_url`, `source` | `source_url`, `discord_url` and `wiki_url` in `.modrinth/project.json`. CurseForge has no issues link |
| `icon` | `docs/icon/icon.png`. CurseForge takes a PNG of at most 102400 bytes |
| `gallery` | the PNG, JPEG and WebP images in `gallery/`, at most 20 of 2 MiB each |

The licence and distribution setting are written only when the project is created. For an existing project the diff shows a difference in either as `differs, not written by this command`.

An optional `.curseforge/project.json` holds what Modrinth has no field for: `project_id`, `primary_category_id`, `sub_category_ids`, `license_id`, `license_body`, `allow_distribution`, `links`, `wiki_url`, `gallery` (objects with `path`, `title` and `description`) and `icon`. The two category keys go together. Any other key is an error.

### Descriptions of all mods

`MODRINTH_TOKEN=<token> python3 scripts/store_descriptions.py` copies the README on every public mod's default branch to its Modrinth and CurseForge page. A mod is a repo with a `project_slug`, and its page is the one with that slug whose source link is the repo. For a page that is in review or public the command prints the difference and writes nothing, unless `--published REPO,...` names the repo. `--dry-run` writes nothing at all.

A timer on Thomas's PC runs it every six hours, because a release updates only the Modrinth page.

### Session

The command reads the CurseForge session from the `Default` profile of Google Chrome on Linux with KDE. It decrypts the cookies in memory, sends them only to `authors.curseforge.com`, and never prints or stores them. It opens no browser tab and cannot run in CI. When Chrome is signed out it stops with `Not signed in to CurseForge`.

### Saving

CurseForge's servers keep separate copies of a page. After a slug change on 22 December 2026, reads alternated between the old and new slug for at least 14 minutes. The command therefore:

- reads the page six times before a save, because a save carries every field and a stale read would undo a recent change. It stops if the reads differ in a field it is not about to replace
- rereads for up to five minutes after a save and fails unless one read shows every value the save sent

`--delete-old-pictures` then deletes the gallery pictures that the repo does not have, once the page shows every picture the repo has. Without that option the command deletes nothing.

It never uploads a mod file or submits a project for review.
