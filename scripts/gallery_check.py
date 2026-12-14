#!/usr/bin/env python3
"""Checks that a mod's gallery capture uses the shared gallery preset.

usage: gallery_check.py REPO [--name NAME] [--table]

Reads every *Gallery*.java under a recording source set and the gallery tasks of every build.gradle (a task whose
register line names "allery", up to the next closing brace in column 0). A setting the preset owns must have the
preset's value there: the distance (32 vanilla chunks, 64 with LODs), simulation distance, GUI scale, FOV, chat width,
biome blend, mipmaps, entity distance scaling, clouds and the three times of day.

A constant is resolved through a `static final` number in the same file or a `def` in the build script. A value that
cannot be resolved, such as a local variable, is reported as unresolved. A gallery that sets `view-distance` on the
server without `simulation-distance` is reported, because the server then keeps its own default. Serialized FOV in
options.txt is decoded the way the game does ((int) (value * 40 + 70)). A `"time set " + name` whose name is a method
parameter is followed to the arguments of that method's calls.

A repository that needs another value lists the setting, the values it may have, the source expressions that may
set them (a constant name for Java, the literal for Gradle; leave out to allow any) and the reason in
gallery-exceptions.json (next to this script) under NAME. --table prints every setting found as a tab-separated
table instead of failing.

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
SERIALIZED_FOV_SCALE = 40
SERIALIZED_FOV_BASE = 70
TIME_MARKERS = {"NOON": DAYTIME_TICK, "DAY": 1000, "NIGHT": 13000, "MIDNIGHT": 18000}
NAMED_TIMES = {"noon": DAYTIME_TICK, "day": 1000, "night": 13000, "midnight": 18000}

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
    "renderClouds": "true",
    "preferredGraphicsBackend": "opengl",
}
TIMES = {str(SUNRISE_TICK), str(DAYTIME_TICK), str(SUNSET_TICK)}
JAVA_OPTIONS = (
    "renderDistance|simulationDistance|guiScale|fov|chatWidth|biomeBlendRadius|mipmapLevels|entityDistanceScaling")
GRADLE_OPTIONS = f"{JAVA_OPTIONS}|renderClouds|preferredGraphicsBackend"

JAVA_OPTION_SET = re.compile(rf"\boptions(?:\(\))?\.({JAVA_OPTIONS})\(\)\.set\(")
JAVA_CLOUD_SET = re.compile(r"\bcloudStatus\(\)\.set\(")
JAVA_PROPERTY = re.compile(r"\bsetProperty\(")
JAVA_TIME = re.compile(r"\"time set \"\s*\+\s*([\w.]+(?:\(\))?)|\"time set ([a-z0-9]+)\"")
JAVA_TIME_MARKER = re.compile(r"moveToTimeMarker\(")
JAVA_CONSTANT = re.compile(r"static final (?:int|long|double|float) (\w+)\s*=\s*([0-9_.]+)[DdLlFf]?;")
MAX_HELPER_DEPTH = 3
PRESET_CONSTANTS = {
    "GalleryPreset.VANILLA_DISTANCE_CHUNKS": PRESET["renderDistance"],
    "GalleryPreset.SIMULATION_DISTANCE_CHUNKS": PRESET["simulationDistance"],
    "GalleryPreset.GUI_SCALE": PRESET["guiScale"],
    "GalleryPreset.FOV": PRESET["fov"],
    "GalleryPreset.CHAT_WIDTH": PRESET["chatWidth"],
    "GalleryPreset.BIOME_BLEND_RADIUS": PRESET["biomeBlendRadius"],
    "GalleryPreset.MIPMAP_LEVELS": PRESET["mipmapLevels"],
    "GalleryPreset.ENTITY_DISTANCE_SCALING": PRESET["entityDistanceScaling"],
    "GalleryPreset.TimeOfDay.SUNRISE.dayTime()": str(SUNRISE_TICK),
    "GalleryPreset.TimeOfDay.DAYTIME.dayTime()": str(DAYTIME_TICK),
    "GalleryPreset.TimeOfDay.SUNSET.dayTime()": str(SUNSET_TICK),
}
JAVA_DECLARATION_PREFIX = re.compile(r"\b(?:void|int|long)\s+$")
JAVA_TIME_CALL = re.compile(r"(?<!\w)(?:setWorldTime|setTimeOfDay)\(")
GRADLE_PUT = re.compile(rf"options\.put\(\s*[\"']({GRADLE_OPTIONS})[\"']\s*,\s*(.*)\)\s*;?\s*\}}*\s*(?://.*)?$")
GRADLE_LINE = re.compile(rf"'({GRADLE_OPTIONS}):([^']*)'")
GRADLE_LINE_DOUBLE = re.compile(rf"\"({GRADLE_OPTIONS}):((?:[^\"\\]|\\.)*)\"")
QUOTES = "\"'"
GRADLE_CONSTANT = re.compile(r"^\s*def (\w+)\s*=\s*([0-9.]+)\s*$")
GRADLE_REFERENCE = re.compile(r"^\$\{(\w+)\}$")
GALLERY_TASK = re.compile(r"register\(.*allery")
IDENTIFIER = re.compile(r"[A-Za-z_]\w*")
METHOD_DECLARATION = re.compile(
    r"(?:private|public|protected|static|final|\s)+[\w<>\[\], ?]+\s+(\w+)\s*\(([^()]*)\)\s*(?:throws [\w., ]+)?\{")

Entry = tuple[int, str, str, str]


def number(value: str) -> str:
    value = value.strip().strip('"').replace("_", "")
    if re.fullmatch(r"-?[0-9]+(\.[0-9]*)?[DdFfLl]?", value):
        value = value.rstrip("DdFfLl")
        return str(float(value)) if "." in value else value
    return value


def normalise(setting: str, value: str) -> str:
    value = value.strip().strip('"')
    if setting == "renderClouds":
        return {"fancy": "true", "off": "false"}.get(value.lower(), value.lower())
    if setting == "preferredGraphicsBackend":
        return value.lower()
    if setting in ("chatWidth", "entityDistanceScaling"):
        return str(float(number(value))) if re.fullmatch(r"[0-9.]+[DdFf]?", value) else value
    return number(value)


def line_of(text: str, offset: int) -> int:
    return text.count("\n", 0, offset) + 1


def arguments(text: str, open_paren: int) -> list[str]:
    """The top-level arguments of the call whose opening parenthesis is at open_paren."""
    depth = 0
    start = open_paren + 1
    found = []
    quoted = False
    for index in range(open_paren, len(text)):
        char = text[index]
        if char == '"' and text[index - 1] != "\\":
            quoted = not quoted
        if quoted:
            continue
        if char in "([{":
            depth += 1
        elif char in ")]}":
            depth -= 1
            if depth == 0:
                found.append(text[start:index].strip())
                return found
        elif char == "," and depth == 1:
            found.append(text[start:index].strip())
            start = index + 1
    return found


def resolve(argument: str, constants: dict[str, str]) -> str | None:
    """The value, or None when the argument is not a literal or a known constant."""
    argument = argument.strip()
    reference = GRADLE_REFERENCE.match(argument)
    if reference:
        argument = reference.group(1)
    wrapped = re.fullmatch(r"(?:Integer|String)\.(?:toString|valueOf)\((.*)\)", argument, re.DOTALL)
    if wrapped:
        return resolve(wrapped.group(1), constants)
    if argument in PRESET_CONSTANTS:
        return PRESET_CONSTANTS[argument]
    if IDENTIFIER.fullmatch(argument):
        return constants.get(argument)
    return argument if re.fullmatch(r'-?[0-9_.]+[DdFfLl]?|"[^"]*"', argument) else None


def method_calls(text: str, offset: int, parameter: str) -> list[tuple[int, str]] | None:
    """The offset and source of every argument passed for the parameter of the method that contains offset."""
    declaration = None
    for match in METHOD_DECLARATION.finditer(text, 0, offset):
        declaration = match
    if declaration is None:
        return None
    names = [part.split()[-1] for part in declaration.group(2).split(",") if part.strip()]
    if parameter not in names:
        return None
    position = names.index(parameter)
    calls = []
    for call in re.finditer(rf"(?<![\w.]){declaration.group(1)}\(", text):
        if call.start() == declaration.start(1):
            continue
        given = arguments(text, call.end() - 1)
        if position < len(given):
            calls.append((call.start(), given[position]))
    return calls or None


def time_values(
        text: str, offset: int, argument: str, constants: dict[str, str], depth: int = MAX_HELPER_DEPTH
) -> list[tuple[int, str, str]]:
    """Every (line, value, expression) a time argument can take, following method parameters to their callers."""
    value = resolve(argument, constants)
    if value is not None:
        return [(line_of(text, offset), value, argument)]
    calls = method_calls(text, offset, argument) if IDENTIFIER.fullmatch(argument) and depth else None
    if calls is None:
        return [(line_of(text, offset), f"?{argument}", argument)]
    return [found for call_offset, given in calls for found in time_values(text, call_offset, given, constants, depth - 1)]


def scan_java(path: Path) -> list[Entry]:
    text = path.read_text(encoding="utf-8")
    constants = {name: value for name, value in JAVA_CONSTANT.findall(text)}
    found: list[Entry] = []
    for match in JAVA_OPTION_SET.finditer(text):
        argument = arguments(text, match.end() - 1)[0]
        found.append((line_of(text, match.start()), match.group(1), resolve(argument, constants) or f"?{argument}", argument))
    for match in JAVA_CLOUD_SET.finditer(text):
        argument = arguments(text, match.end() - 1)[0].rsplit(".", 1)[-1]
        found.append((line_of(text, match.start()), "renderClouds", argument, argument))
    server_properties = set()
    for match in JAVA_PROPERTY.finditer(text):
        key, value = (arguments(text, match.end() - 1) + ["", ""])[:2]
        if key in ('"view-distance"', '"simulation-distance"'):
            server_properties.add(key.strip('"'))
            found.append((line_of(text, match.start()), key.strip('"'), resolve(value, constants) or f"?{value}", value))
    if "view-distance" in server_properties and "simulation-distance" not in server_properties:
        found.append((1, "simulation-distance", "unset", "unset"))
    for match in JAVA_TIME.finditer(text):
        named, literal = match.groups()
        line = line_of(text, match.start())
        if literal:
            found.append((line, "time", str(NAMED_TIMES.get(literal, literal)), literal))
        elif named in constants:
            found.append((line, "time", constants[named], named))
        else:
            for value_line, value, expression in time_values(text, match.start(), named, constants):
                found.append((value_line, "time", value, expression))
    for match in JAVA_TIME_CALL.finditer(text):
        if JAVA_DECLARATION_PREFIX.search(text, max(0, match.start() - 16), match.start()):
            continue
        for value_line, value, expression in time_values(text, match.start(), arguments(text, match.end() - 1)[-1], constants):
            found.append((value_line, "time", value, expression))
    for match in JAVA_TIME_MARKER.finditer(text):
        marker = arguments(text, match.end() - 1)[-1].rsplit(".", 1)[-1]
        found.append((line_of(text, match.start()), "time", str(TIME_MARKERS.get(marker, f"?{marker}")), marker))
    return found


def unquoted(argument: str) -> str:
    argument = argument.strip()
    return argument[1:-1] if len(argument) >= 2 and argument[0] == argument[-1] and argument[0] in QUOTES else argument


def serialized_fov(value: str) -> str:
    return str(int(float(value) * SERIALIZED_FOV_SCALE + SERIALIZED_FOV_BASE))


def scan_gradle(path: Path) -> list[Entry]:
    lines = path.read_text(encoding="utf-8").splitlines()
    constants = {name: value for line in lines for name, value in [m.groups() for m in [GRADLE_CONSTANT.match(line)] if m]}
    found: list[Entry] = []
    inside = False
    for index, line in enumerate(lines, 1):
        if GALLERY_TASK.search(line):
            inside = True
        elif inside and line.startswith("}"):
            inside = False
        if not inside:
            continue
        puts = [(setting, unquoted(argument)) for setting, argument in GRADLE_PUT.findall(line)]
        for setting, argument in puts + GRADLE_LINE.findall(line) + GRADLE_LINE_DOUBLE.findall(line):
            expression = argument.replace('\\"', '"').strip()
            value = resolve(expression, constants)
            value = f"?{argument}" if value is None else value
            if setting == "fov" and not value.startswith("?"):
                value = serialized_fov(value)
            found.append((index, setting, value, expression))
    return found


def settings(repo: Path) -> list[tuple[str, int, str, str, str]]:
    found = []
    for path in sorted(repo.rglob("*Gallery*.java")):
        if "recording" in path.parts and ".git" not in path.parts:
            found += [(str(path.relative_to(repo)), *entry) for entry in scan_java(path)]
    for path in sorted(repo.rglob("build.gradle")):
        if ".git" not in path.parts and "build" not in path.relative_to(repo).parts[:-1]:
            found += [(str(path.relative_to(repo)), *entry) for entry in scan_gradle(path)]
    return found


def difference(setting: str, value: str) -> str | None:
    if value.startswith("?"):
        return f"unresolved ({value[1:]})"
    if value == "unset":
        return f"is not set, so the server keeps its default instead of the preset's {PRESET[setting]}"
    value = normalise(setting, value)
    if setting == "time":
        return None if value in TIMES else f"time {value} is not one of {sorted(TIMES)}"
    expected = PRESET[setting]
    return None if value == expected else f"{value} differs from the preset's {expected}"


def allowed(exceptions: dict[str, dict[str, dict]], name: str, setting: str, value: str, expression: str) -> bool:
    entry = exceptions.get(name, {}).get(setting)
    return (entry is not None and normalise(setting, value) in entry["values"]
            and ("expressions" not in entry or expression in entry["expressions"]))


def check(repo: Path, name: str, exceptions: dict[str, dict[str, dict]]) -> list[str]:
    problems = []
    for file, line, setting, value, expression in settings(repo):
        problem = difference(setting, value)
        if problem and not allowed(exceptions, name, setting, value, expression):
            problems.append(f"{name}: {file}:{line} {setting} {problem}")
    return list(dict.fromkeys(problems))


def table(repo: Path, name: str) -> list[str]:
    return [f"{name}\t{file}:{line}\t{setting}\t{value if value.startswith('?') or value == 'unset' else normalise(setting, value)}"
            for file, line, setting, value, _ in settings(repo)]


def parse_arguments(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Checks a mod's gallery capture against the shared preset.")
    parser.add_argument("repo", type=Path)
    parser.add_argument("--name")
    parser.add_argument("--table", action="store_true")
    parsed = parser.parse_args(argv)
    if not parsed.repo.is_dir():
        parser.error(f"{parsed.repo} is not a directory")
    return parsed


def main(argv: list[str]) -> int:
    parsed = parse_arguments(argv)
    name = parsed.name or parsed.repo.resolve().name
    if parsed.table:
        print("\n".join(table(parsed.repo, name)))
        return 0
    if not EXCEPTIONS_FILE.is_file():
        print(f"approved exceptions file {EXCEPTIONS_FILE} is missing", file=sys.stderr)
        return 2
    exceptions = json.loads(EXCEPTIONS_FILE.read_text(encoding="utf-8"))
    problems = check(parsed.repo, name, exceptions)
    print("\n".join(problems))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
