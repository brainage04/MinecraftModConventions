# Modrinth publishing

A mod made from ModernMinecraftModTemplate publishes to Modrinth from `.github/workflows/release.yml`, alongside the GitHub release: the store jobs need only the `config` and `prepare` jobs, so they run in parallel with it and publish even if it fails. It is optional and off until `gradle.properties` sets `ci_publish_modrinth=true`. [RELEASE.md](RELEASE.md) covers cutting the release and [CURSEFORGE.md](CURSEFORGE.md) covers CurseForge.

The Modrinth job in that workflow does two things:

1. Creates the Modrinth project if a project with slug `project_slug` does not already exist.
2. Uploads the built Fabric and NeoForge release jars as Modrinth versions if that `mod_version` has not already been uploaded.

The Modrinth job is skipped unless the repo has a `MODRINTH_TOKEN` secret configured.

## Required secret

Create a Modrinth personal access token and add it as a repo secret to the GitHub repo as `MODRINTH_TOKEN`.

Minimum useful scopes:

- `PROJECT_CREATE`
- `PROJECT_READ`
- `PROJECT_WRITE`
- `VERSION_READ`
- `VERSION_CREATE`

The release workflow uses the Modrinth API directly:

- Project creation: `POST /project`
- Version upload: `POST /version`

## Project metadata

The workflow reads:

- `fabric/src/main/resources/fabric.mod.json` for the title, fallback description, contact links, licence, and side support inference
- `README.md` for the long project description. Relative Markdown links, images and link reference definitions (such as `docs/DEVELOPMENT.md`) are rewritten to absolute `github.com` blob and tree URLs and `raw.githubusercontent.com` image URLs, because Modrinth serves the page from another host. They must be written `[text](path)`, `[text](path "title")`, `[text](<path>)` or `[label]: path` on one line, otherwise the build fails naming the link. A link to a path that does not exist in the repo fails the build too. Relative links inside raw HTML are not rewritten, the build logs a warning for each, so write them absolute
- The GitHub repo description for the Modrinth project summary
- `.modrinth/project.json` for optional Modrinth-specific overrides
- `gradle.properties` for `project_slug`, `mod_version` and `minecraft_version`

Defaults:

- The slug is `project_slug` in `gradle.properties`, which CurseForge uses too. A `slug` in `.modrinth/project.json` fails the build
- The project is created as `draft`
- The GitHub repo URL is used when `fabric.mod.json.contact.sources` is absent
- The GitHub issues URL is used when `fabric.mod.json.contact.issues` is absent
- The GitHub wiki URL is used when `fabric.mod.json.contact.wiki` is absent
- The licence link points at `LICENSE` by default
- `fabric` is used as the default loader for versions when no override is supplied
- `utility` is used as the default project category when no override is supplied
- `discord_url` is always set to `https://discord.gg/N4zfhBx8Fm`
- The workflow syncs the project summary, long description, `issues_url`, `source_url`, `wiki_url`, and `license_url` on every release so existing Modrinth projects stay aligned with the repo. Between releases, [`scripts/store_descriptions.py`](CURSEFORGE.md#descriptions-of-all-mods) copies the README to drafts
- Existing Modrinth project icons are only replaced when the current Modrinth icon URL does not already contain the SHA-1 of the local icon file

In practice, `.modrinth/project.json` can be kept very small. The template only needs it when you want to override defaults such as:

- `categories`
- `additional_categories`
- `wiki_url`
- `license_url`
- `dependency_overrides`

Valid values for `categories` and `additional_categories` are as follows:

- `adventure`
- `cursed`
- `decoration`
- `economy`
- `equipment`
- `food`
- `game-mechanics`
- `library`
- `magic`
- `management`
- `minigame`
- `mobs`
- `optimization`
- `social`
- `storage`
- `technology`
- `transportation`
- `utility`
- `worldgen`

Every release sends both lists to Modrinth. Leave a key out to keep what the page has, or use an empty list for none.

`additional_categories` uses the same values as `categories`. They are searchable but not shown as primary display categories.

If you do not need any overrides, you can remove `.modrinth/project.json` entirely and the workflow will fall back to defaults.

Modrinth categories are separate from loaders. Do not use `fabric` in `categories` or `additional_categories`. Keep Fabric in `version.loaders` if you need to override loaders.

## Version dependencies

Version dependencies are inferred from `fabric/src/main/resources/fabric.mod.json` and sent to both Modrinth and CurseForge:

- `depends` becomes `required`
- `recommends` and `suggests` become `optional`
- `conflicts` and `breaks` become `incompatible`
- `minecraft`, `java`, and `fabricloader` are ignored

The workflow first tries the Fabric mod ID as a Modrinth slug, then simple normalisations such as replacing `_` with `-`.

If a dependency uses a different slug, add an override in `.modrinth/project.json`:

```json
{
  "dependency_overrides": {
    "some-mod-id": {
      "project_slug": "some-modrinth-slug"
    }
  }
}
```

You can also override the dependency type, provide a Modrinth project ID, or skip a dependency entirely. CurseForge finds a dependency only by its slug, so a `project_id` needs a `project_slug` beside it when `ci_publish_curseforge` is true:

```json
{
  "dependency_overrides": {
    "some_mod": {
      "project_id": "AABBCCDD",
      "project_slug": "some-mod",
      "dependency_type": "optional"
    },
    "local_only_mod": {
      "skip": true
    }
  }
}
```

Manual extra version dependencies are still supported with `version.dependencies` if you need to append entries that do not come from `fabric.mod.json`.

## Side support defaults

Side support is inferred from `fabric.mod.json`:

- `environment=client`: `client_side=required`, `server_side=unsupported`
- `environment=server`: `client_side=unsupported`, `server_side=required`
- `environment=*` with a client entrypoint: `client_side=required`, `server_side=required`
- `environment=*` without a client entrypoint: `client_side=unsupported`, `server_side=required`

You can still override the inferred values in `.modrinth/project.json` if needed.

## Release notes

The Modrinth changelog is taken from the same annotated tag notes that are used for the GitHub release body. See [RELEASE.md](RELEASE.md) for more info.

The release workflow fetches the remote tag object before reading notes so annotated tag messages are preserved in GitHub Actions checkouts.

## Notes

- The workflow uploads the Fabric release jar and the NeoForge jar (`<archives_base_name>-neoforge-*.jar`) from `build/libs` and ignores `*-dev.jar` and `*-sources.jar`.
- If the Modrinth project already exists, it is reused instead of recreated. When a project is newly created, the separate icon sync step is skipped for that release because the create request already uploads the icon.
- If an existing Modrinth project icon must change and Modrinth rejects the icon replacement, the workflow still publishes the Modrinth version, then fails the job at the end so the stale icon remains visible.
- If the Modrinth version already exists for the current `mod_version`, publishing is skipped.
- The Modrinth scripts can also be run locally for validation. When they run outside GitHub Actions, `GITHUB_ENV` is optional and no step output file is written.
