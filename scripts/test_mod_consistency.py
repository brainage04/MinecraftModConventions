from __future__ import annotations

import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import mod_consistency
from mod_consistency import Releases, Shared

SHARED = Shared(
    minecraft="26.3",
    java="25",
    fabric_loader="0.20.1",
    fabric_api=("0.141.6+1.21.11", "0.141.7+1.21.11", "0.18.0+build.387-1.16.1", "0.169.0+26.3", "0.170.0+26.3", "0.171.0+26.4"),
    neoforge=("21.11.48", "26.3.0.118", "26.3.0.119", "26.3.0.120-beta", "26.4.0.1"),
    conventions="3.8.7",
    brainagelib="3.0.0",
    minimum_fabric_loader="0.19.5",
    minimum_neoforge="26.3.0.99",
)
LICENSE = "Copyright 2026 brainage04\n\nPermission is hereby granted"
PROPERTIES = """minecraft_version=26.3
loader_version=0.20.1
java_version=25
fabric_api_version=0.170.0+26.3
minecraftmodconventions_version=3.8.7
neoforge_version=26.3.0.119
brainagelib_version=3.0.0
mod_version=1.0.0
project_slug=mod
"""
FABRIC_PATH = "fabric/src/main/resources/fabric.mod.json"
NEOFORGE_PATH = "neoforge/src/main/resources/META-INF/neoforge.mods.toml"
JAVA_PATH = "common/src/main/java/Mod.java"
FABRIC = json.dumps({
    "license": "MIT",
    "depends": {
        "fabricloader": ">=0.19.5",
        "minecraft": "~${minecraft_version}",
        "java": ">=${java_version}",
        "fabric-api": "*",
        "brainagelib": ">=${brainagelib_version} <4.0.0",
    },
})
NEOFORGE = """license="MIT"
[[mods]]
modId="mod"
[[dependencies.mod]]
modId="neoforge"
type="required"
versionRange="[26.3.0.99,)"
[[dependencies.mod]]
modId="minecraft"
type="required"
versionRange="${minecraft_version_range}"
[[dependencies.mod]]
modId="brainagelib"
type="required"
versionRange="[${brainagelib_version},4.0.0)"
"""
DECIDED = {"reason": "a reason", "decided": "2026-12-22"}
FILES = {
    "gradle.properties": PROPERTIES,
    "LICENSE": LICENSE,
    FABRIC_PATH: FABRIC,
    NEOFORGE_PATH: NEOFORGE,
    JAVA_PATH: "import io.github.brainage04.brainagelib.Text;",
}


def problems(changes: dict[str, str | None] = {}, exceptions: dict[str, dict[str, str]] = {}, releases: Releases | None = None,
             source_sets: frozenset[str] = frozenset()) -> list[str]:
    files = {path: text for path, text in {**FILES, **changes}.items() if text is not None}
    result = mod_consistency.inspect("Mod", files, exceptions, SHARED, LICENSE, releases, source_sets)
    return [problem["id"] for problem in result["problems"]]


def releases(*github: str, tags: tuple[str, ...] | None = None, modrinth: tuple[str, ...] | None = None, curseforge: tuple[str, ...] | None = None) -> Releases:
    stores = (None if versions is None else frozenset(versions) for versions in (modrinth, curseforge))
    return Releases(frozenset(github if tags is None else tags), frozenset(github), *stores)


def mod_version(version: str) -> dict[str, str]:
    return {"gradle.properties": PROPERTIES.replace("mod_version=1.0.0", f"mod_version={version}")}


class RepoTest(unittest.TestCase):
    def test_a_mod_that_follows_everything_passes(self) -> None:
        self.assertEqual([], problems())

    def test_every_shared_version_is_compared(self) -> None:
        for key, expected in SHARED.versions("26.3").items():
            with self.subTest(key):
                name = mod_consistency.VERSIONS[key].names[0]
                line = f"{name}={expected}"
                self.assertIn(line, PROPERTIES)
                self.assertIn(f"version.{key}", problems({"gradle.properties": PROPERTIES.replace(line, f"{name}=0.0.1")}))

    def test_a_missing_version_fails(self) -> None:
        for key in ("minecraft", "fabric_loader", "fabric_api", "conventions", "neoforge"):
            with self.subTest(key):
                name = mod_consistency.VERSIONS[key].names[0]
                properties = "\n".join(line for line in PROPERTIES.splitlines() if not line.startswith(name + "="))
                self.assertIn(f"version.{key}", problems({"gradle.properties": properties}))

    def test_a_mod_without_neoforge_needs_no_neoforge_version(self) -> None:
        properties = PROPERTIES.replace("neoforge_version=26.3.0.119\n", "")
        self.assertEqual(["loader.neoforge"], problems({"gradle.properties": properties, NEOFORGE_PATH: None}))

    def test_an_older_minecraft_version_uses_its_own_latest_releases(self) -> None:
        for minecraft, fabric_api, neoforge in (
            ("1.21.11", "0.141.7+1.21.11", "21.11.48"), ("1.16.1", "0.18.0+build.387-1.16.1", None), ("26.3", "0.170.0+26.3", "26.3.0.119"),
        ):
            with self.subTest(minecraft):
                versions = SHARED.versions(minecraft)
                self.assertEqual((fabric_api, neoforge), (versions["fabric_api"], versions["neoforge"]))

    def test_neoforge_prefixes(self) -> None:
        for minecraft, prefix in (("1.21", "21.0."), ("1.21.1", "21.1."), ("26.3", "26.3.0."), ("26.1.2", "26.1.2.")):
            self.assertEqual(prefix, mod_consistency.neoforge_prefix(minecraft))

    def test_buildtools_property_names_are_read(self) -> None:
        properties = "mod.lib.minecraft=26.3\nmod.lib.fabric.loader=0.20.1\nmod.lib.fabric.api=0.170.0+26.3\nminecraftmodconventions_version=3.8.7\nproject_slug=mod\n"
        fabric = json.dumps({"license": "MIT", "depends": {
            "fabricloader": ">=0.19.5", "minecraft": "~${lib_minecraft}", "java": ">=25", "fabric-api": "*"}})
        self.assertEqual(["loader.neoforge"], problems({"gradle.properties": properties, FABRIC_PATH: fabric, NEOFORGE_PATH: None, JAVA_PATH: None}))

    def test_every_missing_or_differing_dependency_fails(self) -> None:
        for dependency in mod_consistency.expected_fabric(SHARED, True):
            with self.subTest(dependency):
                manifest = json.loads(FABRIC)
                manifest["depends"][dependency] = ">=0.0.1"
                self.assertEqual([f"depends.fabric.{dependency}"], problems({FABRIC_PATH: json.dumps(manifest)}))
                del manifest["depends"][dependency]
                self.assertEqual([f"missing.fabric.{dependency}"], problems({FABRIC_PATH: json.dumps(manifest)}))
        for dependency in mod_consistency.expected_neoforge(SHARED, True):
            with self.subTest(dependency):
                before, entry = NEOFORGE.split(f'modId="{dependency}"\n')
                optional = before + f'modId="{dependency}"\n' + entry.replace('type="required"', 'type="optional"', 1)
                self.assertEqual([f"missing.neoforge.{dependency}"], problems({NEOFORGE_PATH: optional}))
                other = NEOFORGE.replace(f'modId="{dependency}"', 'modId="other"')
                self.assertEqual([f"missing.neoforge.{dependency}"], problems({NEOFORGE_PATH: other}))

    def test_a_neoforge_dependency_without_a_type_is_required(self) -> None:
        self.assertEqual([], problems({NEOFORGE_PATH: NEOFORGE.replace('type="required"\n', "")}))

    def test_neoforge_dependencies_of_another_mod_do_not_count(self) -> None:
        self.assertEqual(
            ["missing.neoforge.neoforge", "missing.neoforge.minecraft", "missing.neoforge.brainagelib"],
            problems({NEOFORGE_PATH: NEOFORGE.replace("dependencies.mod", "dependencies.oldmod")}),
        )

    def test_every_mod_in_a_neoforge_manifest_needs_the_dependencies(self) -> None:
        second = NEOFORGE + '[[mods]]\nmodId="second"\n[[dependencies.second]]\nmodId="neoforge"\nversionRange="[1,)"\n'
        self.assertEqual(
            ["depends.neoforge.neoforge", "missing.neoforge.minecraft", "missing.neoforge.brainagelib"],
            problems({NEOFORGE_PATH: second}),
        )

    def test_a_range_exception_does_not_allow_a_missing_dependency(self) -> None:
        manifest = json.loads(FABRIC)
        manifest["depends"]["java"] = ">=8"
        exception = {"depends.fabric.java": DECIDED}
        self.assertEqual([], problems({FABRIC_PATH: json.dumps(manifest)}, exception))
        del manifest["depends"]["java"]
        self.assertIn("missing.fabric.java", problems({FABRIC_PATH: json.dumps(manifest)}, exception))

    def test_project_slug_is_the_only_slug(self) -> None:
        self.assertEqual(["release.slug"], problems({"gradle.properties": PROPERTIES.replace("project_slug=mod\n", "")}))
        self.assertEqual(["release.slug_copy"], problems({"gradle.properties": PROPERTIES + "curseforge_project_slug=mod\n"}))
        self.assertEqual(["release.slug_copy"], problems({".modrinth/project.json": '{"slug": "mod"}'}))

    def test_a_mod_without_a_manifest_fails(self) -> None:
        self.assertEqual(["manifest"], problems({FABRIC_PATH: None, NEOFORGE_PATH: None}))

    def test_a_missing_or_different_license_fails(self) -> None:
        for text in (None, LICENSE.replace("2026", "2025"), LICENSE.replace("brainage04", "someone"), LICENSE + "\nMore terms"):
            with self.subTest(text):
                self.assertEqual(["license.text"], problems({"LICENSE": text}))

    def test_a_manifest_with_another_license_fails(self) -> None:
        self.assertEqual(["license.metadata"], problems({FABRIC_PATH: FABRIC.replace("MIT", "GPL-3.0")}))
        self.assertEqual(["license.metadata"], problems({NEOFORGE_PATH: NEOFORGE.replace("MIT", "GPL-3.0")}))

    def test_reserved_default_keys_fail(self) -> None:
        for key in "12345QFGCRZV":
            for call in (
                f'new KeyMapping("key.open",\n InputConstants.Type.KEYBOARD, InputConstants.KEY_{key}, category)',
                f'new KeyMapping(name, GLFW.GLFW_KEY_{key}, category)',
                f'KeyMapping open = key("open", InputConstants.KEY_{key})',
            ):
                with self.subTest(call):
                    self.assertEqual([f"keybind.{JAVA_PATH}.{key}"], problems({JAVA_PATH: call}))

    def test_available_default_keys_pass(self) -> None:
        for key in ("F7", "B", "U", "K", "M", "LBRACKET", "RBRACKET", "BACKSLASH", "MINUS"):
            with self.subTest(key):
                self.assertEqual([], problems({JAVA_PATH: f'new KeyMapping(name, InputConstants.KEY_{key}, category)'}))

    def test_only_shipped_mapping_defaults_count(self) -> None:
        call = 'new KeyMapping(name, InputConstants.KEY_G, category)'
        self.assertEqual([], problems({
            "src/gametest/java/Test.java": call,
            JAVA_PATH: f'// {call}\nString example = "{call}"; /* {call} */\n'
                       'new KeyMapping(name, InputConstants.KEY_F7, category); handle(InputConstants.KEY_G);',
        }))

    def test_multiple_mappings_with_formatted_names(self) -> None:
        source = """
            val first = KeyMapping(label(mod, name), InputConstants.Type.KEYBOARD, InputConstants.KEY_Z, category)
            val second = KeyMapping(name, GLFW.GLFW_KEY_Q, category)
        """
        path = "src/client/kotlin/Keys.kt"
        self.assertCountEqual([f"keybind.{path}.Z", f"keybind.{path}.Q"], problems({path: source}))

    def test_reflection_in_shipped_code_fails(self) -> None:
        for call in ('Class.forName("a")', 'type.getDeclaredField("a")', "type.getClass().getMethods()", 'var type = object.getClass(); type.getMethod("run");',
                     'var type = Mod.class;\ntype.getField("a");', "val type = mod.javaClass\ntype.getMethods()", "mod.javaClass.getMethods()", "void a(Class<?> type) { type.getMethods(); }",
                     "void a(Class<? extends B> type) { type.getMethod(name); }", "field.setAccessible(true)",
                     "import java.lang.reflect.Method;", "MethodHandles.lookup()"):
            with self.subTest(call):
                self.assertEqual(["reflection.src/client/java/A.java"], problems({"src/client/java/A.java": call}))

    def test_reflection_in_every_actionassist_source_set_fails(self) -> None:
        mods = json.loads(mod_consistency.CONFIG.read_text(encoding="utf-8"))["mods"]
        source_sets = frozenset(mods["ActionAssist"]["sourceSets"])
        for source_set in ("core", "client-1.21", "client-26", "screen-gui", "screen-minecraft"):
            path = f"src/{source_set}/java/A.java"
            with self.subTest(source_set):
                self.assertEqual([f"reflection.{path}"], problems({path: 'Class.forName("a");'}, source_sets=source_sets))

    def test_a_mods_own_source_sets_are_shipped_and_others_are_not(self) -> None:
        for path, shipped in (
            ("src/client-26/java/A.java", True), ("common/src/compat/java/A.java", False), ("src/gametest/java/A.java", False),
            ("src/main/java/mod/recording/A.java", True), ("testworld/src/main/java/A.java", False), ("fabric/src/main/java/A.java", True),
        ):
            with self.subTest(path):
                self.assertEqual(shipped, mod_consistency.is_shipped_source(path, frozenset({"client-26"})))

    def test_ordinary_getters_are_not_reflection(self) -> None:
        self.assertEqual([], problems({"src/main/java/A.java": 'void a(Class<?> type, Table<Row> table) {} request.getMethod(); form.getField("name"); table.getFields(); // Class.forName\nlog("Class.forName");'}))

    def test_gson_types_and_test_code_are_not_reflection(self) -> None:
        self.assertEqual([], problems({"src/main/java/A.java": "import java.lang.reflect.Type;"}))

    def test_an_exception_covers_its_id_and_the_ids_below_it(self) -> None:
        old = {"gradle.properties": PROPERTIES.replace("minecraft_version=26.3", "minecraft_version=1.16.1")}
        self.assertIn("version.minecraft", problems(old))
        self.assertEqual([], problems(old, {"version": DECIDED, "depends.fabric": DECIDED}))

    def test_an_exception_that_matches_nothing_fails(self) -> None:
        self.assertEqual(["license.text"], problems(exceptions={"license.text": DECIDED}))

    def test_an_exception_needs_its_quote(self) -> None:
        exception = {"license.text": {"reason": "a fork", "path": "README.md", "quote": "It is a fork"}}
        fork = {"LICENSE": "GPL", "README.md": "# Mod\nIt is a fork of Other"}
        self.assertEqual([], problems(fork, exception))
        self.assertEqual(["license.text", "license.text"], problems({**fork, "README.md": "# Mod"}, exception))
        self.assertEqual("README.md:2", mod_consistency.exception_source(exception["license.text"], fork))

    def test_release_exceptions_are_only_judged_with_the_stores(self) -> None:
        self.assertEqual([], problems(exceptions={"release.first": DECIDED}))
        self.assertEqual(["release.first"], problems(exceptions={"release.first": DECIDED}, releases=releases()))


class LoaderCodeTest(unittest.TestCase):
    def test_counts_lines_per_loader(self) -> None:
        lines = mod_consistency.code_lines({
            "common/src/main/java/A.java": "a\n\nb\n",
            "fabric/src/main/java/B.java": "a\n",
            "src/neoforge/java/C.java": "a\nb\nc\n",
            "src/main/java/fabric/D.java": "a\n",
        })
        self.assertEqual({"common": 3, "fabric": 1, "neoforge": 3}, lines)


class SharedTest(unittest.TestCase):
    def test_reads_the_newest_release_of_each(self) -> None:
        loaders = [{"version": "0.21.0", "stable": False}, {"version": "0.20.1", "stable": True}, {"version": "0.19.5", "stable": True}]
        with (
            mock.patch.object(mod_consistency, "fetch", side_effect=[loaders, {"versions": ["26.3.0.119"]}]),
            mock.patch.object(mod_consistency, "fetch_text", return_value="<version>0.169.0+26.3</version><version>0.170.0+26.3</version>"),
            mock.patch.object(mod_consistency, "github_releases", side_effect=[{"3.8.9", "3.8.10"}, {"2.2.0", "3.0.0"}]),
        ):
            shared = mod_consistency.read_shared(
                {"minecraftVersion": "26.3", "javaVersion": "25"}, {"fabric": "0.19.5", "neoforge": "26.3.0.99"}, "brainage04")
        self.assertEqual(
            {"minecraft": "26.3", "fabric_loader": "0.20.1", "fabric_api": "0.170.0+26.3", "java": "25",
             "conventions": "3.8.10", "neoforge": "26.3.0.119", "brainagelib": "3.0.0"},
            shared.versions("26.3"),
        )


class ReleaseTest(unittest.TestCase):
    def test_a_first_store_release_is_1_0_0(self) -> None:
        self.assertEqual([], problems(releases=releases()))
        self.assertEqual(["release.first"], problems(mod_version("1.1.0"), releases=releases()))

    def test_an_existing_1_0_0_tag_collides_with_the_first_store_release(self) -> None:
        self.assertEqual(["release.tag"], problems(releases=releases(tags=("1.0.0", "1.0.1"))))

    def test_a_release_on_github_only_fails(self) -> None:
        self.assertEqual(["release.stores"], problems(releases=releases("0.9.0")))

    def test_a_first_changelog_describes_one_version(self) -> None:
        self.assertEqual([], problems({"CHANGELOG.md": "## 1.0.0\n- First release"}, releases=releases()))
        self.assertEqual(["release.changelog"], problems({"CHANGELOG.md": "## [1.1.0]\n- Fix\n## 1.0.0"}, releases=releases()))

    def test_a_published_mod_never_skips_a_number(self) -> None:
        everywhere = releases("1.0.9", "1.1.0", modrinth=("1.0.9", "1.1.0"), curseforge=("1.0.9", "1.1.0"))
        for version in ("1.1.0", "1.1.1", "1.2.0", "2.0.0"):
            self.assertEqual([], problems(mod_version(version), releases=everywhere))
        for version in ("1.0.0", "1.1.2", "1.3.0", "2.1.0", "3.0.0"):
            self.assertEqual(["release.next"], problems(mod_version(version), releases=everywhere))

    def test_numbers_are_compared_as_numbers(self) -> None:
        self.assertEqual([], problems(mod_version("1.0.11"), releases=releases(
            "1.0.9", "1.0.10", modrinth=("1.0.9", "1.0.10"), curseforge=("1.0.9", "1.0.10"))))

    def test_every_place_has_the_same_versions(self) -> None:
        both = ("1.0.0", "1.1.0")
        self.assertEqual(["release.curseforge"], problems(mod_version("1.1.0"), releases=releases(*both, modrinth=both)))
        self.assertEqual(["release.modrinth"], problems(mod_version("1.1.0"), releases=releases(*both, modrinth=("1.1.0",), curseforge=both)))
        self.assertEqual(["release.github"], problems(mod_version("1.1.0"), releases=releases("1.0.0", modrinth=both, curseforge=both)))


class StoreTest(unittest.TestCase):
    def test_modrinth_loader_uploads_are_one_version_and_betas_are_not_released(self) -> None:
        project = {"id": "a", "slug": "mod", "source_url": "https://github.com/brainage04/Mod/"}
        versions = [
            {"version_number": number, "version_type": kind}
            for number, kind in (("1.0.0", "release"), ("1.0.0-neoforge", "release"), ("1.1.0-neoforge", "release"), ("1.2.0-beta", "beta"))
        ]
        with mock.patch.object(mod_consistency, "fetch", side_effect=[[project], versions]):
            self.assertEqual({"https://github.com/brainage04/mod": {"1.0.0", "1.1.0"}}, mod_consistency.modrinth_releases("brainage04"))

    def test_curseforge_counts_approved_releases_on_every_page(self) -> None:
        def file(name: str, status: int = 4, kind: int = 1) -> dict[str, object]:
            return {"fileName": name, "status": status, "releaseType": kind}

        first = [file("mod-neoforge-1.0.0.jar")] * mod_consistency.CURSEFORGE_PAGE_SIZE
        second = [file("mod-1.1.0+26.3.jar"), file("mod-1.2.0.jar", status=1), file("mod-2.0.0-beta.jar", kind=2)]
        with mock.patch.object(mod_consistency, "fetch", side_effect=[{"data": first}, {"data": second}]):
            self.assertEqual({"1.0.0", "1.1.0"}, mod_consistency.curseforge_releases(1))

    def test_curseforge_without_an_approved_file_is_not_public(self) -> None:
        with mock.patch.object(mod_consistency, "fetch", return_value={"data": []}):
            self.assertIsNone(mod_consistency.curseforge_releases(1))


class GitHubTest(unittest.TestCase):
    def test_drafts_and_prereleases_are_not_released(self) -> None:
        releases = [
            {"tag_name": "v1.0.0", "draft": False, "prerelease": False},
            {"tag_name": "v1.1.0", "draft": True, "prerelease": False},
            {"tag_name": "v1.2.0", "draft": False, "prerelease": True},
        ]

        def gh(command: list[str], **_: object) -> subprocess.CompletedProcess[str]:
            query = command[command.index("--jq") + 1]
            return run(["jq", "-r", query], input=json.dumps(releases), capture_output=True, text=True)

        run = subprocess.run
        with mock.patch.object(mod_consistency.subprocess, "run", side_effect=gh):
            self.assertEqual({"1.0.0"}, mod_consistency.github_releases("brainage04", "Mod"))


class ReadFilesTest(unittest.TestCase):
    def test_reads_committed_shipped_files(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            clone = Path(directory)
            for path in ("LICENSE", "src/main/java/A.java", "src/gametest/java/B.java", "gallery/src/main/java/C.java", FABRIC_PATH):
                (clone / path).parent.mkdir(parents=True, exist_ok=True)
                (clone / path).write_text("committed", encoding="utf-8")
            git = ["git", "-c", "user.name=Test", "-c", "user.email=test@example.com", "-c", "commit.gpgsign=false"]
            for command in (["init", "-q"], ["add", "."], ["commit", "-q", "-m", "Add files"]):
                subprocess.run([*git, *command], cwd=clone, check=True)
            (clone / "LICENSE").write_text("changed", encoding="utf-8")
            self.assertEqual(
                {"LICENSE": "committed", "src/main/java/A.java": "committed", FABRIC_PATH: "committed"},
                mod_consistency.read_files(clone, "HEAD"),
            )
            with self.assertRaises(ValueError):
                mod_consistency.read_files(clone, "missing")


if __name__ == "__main__":
    unittest.main()
