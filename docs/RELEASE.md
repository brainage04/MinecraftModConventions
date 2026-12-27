# Releases

1. Update `mod_version` in `gradle.properties`.
2. Commit that change.
3. Push that commit.
4. For a mod's first release, 1.0.0, run `scripts/squash_history.py --save DIR REPO` from MinecraftModConventions. It saves the old history in `DIR` and gives `main` one commit with the same files. Then run `git fetch && git reset --keep origin/main` in your clone, or the tag lands on the old history. The release workflow refuses `v1.0.0` on a longer history.
5. Create a matching annotated git tag in the form `vX.Y.Z` so the tag message becomes the GitHub release notes.
6. For a short release note, run `git tag -a v1.0.1 -m "Summarise the release here"`.
7. For longer release notes, put them in a file and run `git tag -a v1.0.1 --cleanup=verbatim -F RELEASE_NOTES.md`. Without `--cleanup=verbatim`, git deletes every line that starts with `#`, so Markdown headings would vanish from the notes.
8. Push the tag with `git push origin v1.0.1`.

The release workflow reads the annotated tag message and uses it as the GitHub release body.
If the tag has no annotation text, GitHub auto-generated release notes are used as a fallback.
GitHub Actions checks out tag pushes in a way that can obscure annotated tag contents, so the workflow fetches the remote tag object before reading the notes.

The release workflow builds both loader JARs and attaches the Fabric and NeoForge artifacts to the GitHub Release.
If `ci_publish_modrinth=true` is set in `gradle.properties` and the `MODRINTH_TOKEN` secret is configured, the same workflow creates or updates the Modrinth project and publishes both loader JARs. If `ci_publish_curseforge=true` and `project_slug` are set in `gradle.properties`, the `CURSEFORGE_TOKEN` secret is configured and the `CURSEFORGE_PROJECT_ID` variable holds the project id, it publishes both loader JARs to CurseForge. See [MODRINTH.md](MODRINTH.md) and [CURSEFORGE.md](CURSEFORGE.md).
All destinations use the same tag notes. Missing third-party credentials skip only that destination, and the GitHub Release still proceeds.

## Upstream Baritone

A mod with `ci_prepare_baritone=true` runs the Baritone prepare step in each reusable workflow. It fetches the reviewed cabaletta/baritone commit for its `minecraft_version`, rejects versions without a reviewed commit before fetching, and publishes its `baritone-common`, `baritone-fabric` and `baritone-neoforge` jars under Maven group `baritone` to `../baritone/build/local-repo`. Update the reviewed commit in all eight reusable workflows when adding a Minecraft version.
