#!/usr/bin/env python3
"""Checks that a mod's gallery capture uses the shared gallery preset.

usage: gallery_check.py REPO [--name NAME] [--table]

Reads every *Gallery*.java under a recording source set and the gallery tasks of every build.gradle (a task whose
register line names "allery", up to the next closing brace in column 0). A setting the preset owns must have the
preset's value there: the distance (32 vanilla chunks, 64 with LODs), GUI scale, FOV, chat width, biome blend,
mipmaps, entity distance scaling and the three times of day. A constant is resolved through a `static final int` in the same file
or a `def` in the build script; an argument that cannot be resolved is reported as unresolved.

A repository that needs another value lists the setting with its reason in gallery-exceptions.json (next to this
script) under NAME. --table prints every setting found as a tab-separated table instead of failing.

Exits 1 when any setting differs and is not an exception; any bad argument exits 2.
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

EXCEPTIONS_FILE = Path(__file__).with_name("gallery-exceptions.json")
SUNRISE_TICK = 23200
DAYTIME_TICK = 6000
SUNSET_TICK = 12800
NAMED_TIMES = {"noon": DAYTIME_TICK}

PRESET: dict[str, str] = {
    "renderDistance": "32",
    "simulationDistance": "8",
    "view-distance": "32",
    "simulation-distance": "8",
    "guiScale": "3",
    "fov": "70",
    "chatWidth": "1.0",
    "biomeBlendRadius": "2",
    "mipmapLevels": "4",
    "entityDistanceScaling": "1.0",
}
TIMES = {str(SUNRISE_TICK), str(DAYTIME_TICK), str(SUNSET_TICK)}

OPTION_SET = re.compile(
    r"options(?:\(\))?\.(renderDistance|simulationDistance|guiScale|fov|biomeBlendRadius|entityDistanceScaling)\(\)\.set\(([^)]+)\)")
PROPERTY_SET = re.compile(r"setProperty\(\"(view-distance|simulation-distance)\",\s*(.+?)\);")
OPTION_PUT = re.compile(
    r"options\.put\(\"(renderDistance|simulationDistance|chatWidth|biomeBlendRadius|mipmapLevels|entityDistanceScaling)\",\s*\"([^\"]*)\"\)")
OPTION_LINE = re.compile(
    r"'(renderDistance|simulationDistance|guiScale|biomeBlendRadius|mipmapLevels|entityDistanceScaling):([^']*)'")
TIME_SET = re.compile(r"\"time set \"\s*\+\s*(\w+)|\"time set ([a-z0-9]+)\"|time set (\d+)")
JAVA_CONSTANT = re.compile(r"static final (?:int|long|double) (\w+)\s*=\s*([0-9_.]+)[DdLlFf]?;")
TIME_CONSTANT = re.compile(r"(?:^|_)(?:TIME|MORNING|NOON|SUNRISE|SUNSET|DAWN|DUSK)(?:_|$)")
GRADLE_CONSTANT = re.compile(r"^\s*def (\w+)\s*=\s*([0-9.]+)\s*$")
GRADLE_REFERENCE = re.compile(r"^\$\{(\w+)\}$")
PARAMETER = ""
GALLERY_TASK = re.compile(r"register\(.*allery")


def normalise(setting: str, value: str) -> str:
    value = value.strip().strip('"').replace("_", "")
    if setting in ("chatWidth", "entityDistanceScaling", "fov") and re.fullmatch(r"[0-9.]+[DdFf]?", value):
        number = float(value.rstrip("DdFf"))
        return str(int(number)) if setting == "fov" and number == int(number) else str(number)
    return value[:-1] if re.fullmatch(r"[0-9]+[LlDdFf]", value) else value


def resolve(argument: str, constants: dict[str, str]) -> str | None:
    """The value, None when a constant is unknown, or PARAMETER when the argument is a method parameter or local."""
    argument = argument.strip()
    reference = GRADLE_REFERENCE.match(argument)
    if reference:
        argument = reference.group(1)
    if re.fullmatch(r"[A-Za-z_]\w*", argument):
        if argument in constants:
            return constants[argument]
        return None if argument.isupper() else PARAMETER
    return argument


def scan_java(path: Path) -> list[tuple[int, str, str | None]]:
    lines = path.read_text(encoding="utf-8").splitlines()
    constants = {name: value for line in lines for name, value in JAVA_CONSTANT.findall(line)}
    found = []
    for number, line in enumerate(lines, 1):
        for name, value in JAVA_CONSTANT.findall(line):
            if TIME_CONSTANT.search(name):
                found.append((number, "time", value))
            elif name.endswith("SIMULATION_DISTANCE"):
                found.append((number, "simulationDistance", value))
        for setting, argument in OPTION_SET.findall(line):
            found.append((number, setting, resolve(argument, constants)))
        for setting, argument in PROPERTY_SET.findall(line):
            argument = re.sub(r"^Integer\.toString\((.*)\)$", r"\1", argument.strip())
            found.append((number, setting, resolve(argument, constants)))
        for named, constant, literal in TIME_SET.findall(line):
            if not named:
                text = constant or literal
                found.append((number, "time", str(NAMED_TIMES.get(text, text))))
    return found


def scan_gradle(path: Path) -> list[tuple[int, str, str | None]]:
    lines = path.read_text(encoding="utf-8").splitlines()
    constants = {name: value for line in lines for name, value in [m.groups() for m in [GRADLE_CONSTANT.match(line)] if m]}
    found = []
    inside = False
    for number, line in enumerate(lines, 1):
        if GALLERY_TASK.search(line):
            inside = True
        elif inside and line.startswith("}"):
            inside = False
        if not inside:
            continue
        for setting, argument in OPTION_PUT.findall(line) + OPTION_LINE.findall(line):
            found.append((number, setting, resolve(argument, constants)))
    return found


def settings(repo: Path) -> list[tuple[str, int, str, str | None]]:
    found = []
    for path in sorted(repo.rglob("*Gallery*.java")):
        if "recording" in path.parts and ".git" not in path.parts:
            found += [(str(path.relative_to(repo)), *entry) for entry in scan_java(path)]
    for path in sorted(repo.rglob("build.gradle")):
        if ".git" not in path.parts and "build" not in path.relative_to(repo).parts[:-1]:
            found += [(str(path.relative_to(repo)), *entry) for entry in scan_gradle(path)]
    return [entry for entry in found if entry[3] != PARAMETER]


def difference(setting: str, value: str | None) -> str | None:
    if value is None:
        return "unresolved"
    value = normalise(setting, value)
    if setting == "time":
        return None if value in TIMES else f"time {value} is not one of {sorted(TIMES)}"
    expected = PRESET[setting]
    return None if value == expected else f"{value} differs from the preset's {expected}"


def check(repo: Path, name: str, exceptions: dict[str, dict[str, str]]) -> list[str]:
    allowed = exceptions.get(name, {})
    problems = []
    for file, line, setting, value in settings(repo):
        problem = difference(setting, value)
        if problem and setting not in allowed:
            problems.append(f"{name}: {file}:{line} {setting} {problem}")
    return problems


def table(repo: Path, name: str) -> list[str]:
    return [f"{name}\t{file}:{line}\t{setting}\t{'?' if value is None else normalise(setting, value)}"
            for file, line, setting, value in settings(repo)]


def arguments(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Checks a mod's gallery capture against the shared preset.")
    parser.add_argument("repo", type=Path)
    parser.add_argument("--name")
    parser.add_argument("--table", action="store_true")
    parsed = parser.parse_args(argv)
    if not parsed.repo.is_dir():
        parser.error(f"{parsed.repo} is not a directory")
    return parsed


def main(argv: list[str]) -> int:
    parsed = arguments(argv)
    name = parsed.name or parsed.repo.resolve().name
    if parsed.table:
        print("\n".join(table(parsed.repo, name)))
        return 0
    exceptions = json.loads(EXCEPTIONS_FILE.read_text(encoding="utf-8")) if EXCEPTIONS_FILE.exists() else {}
    problems = check(parsed.repo, name, exceptions)
    print("\n".join(problems))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
