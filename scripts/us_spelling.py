#!/usr/bin/env python3
"""Finds British spelling in the text a mod shows, and writes the American one with --fix.

usage: us_spelling.py REPO [--fix]

Shown text is each value of an en_us.json, README.md outside code and links, and the Java strings that hold more than
one word or start with a capital, except constant names. Names in code, translation keys and keys of saved files stay as they are.
The words are in src/main/resources/us-spelling.txt, which the recorder's caption check reads too.
With --fix the strings of the tests change as well, because they name the same texts.

Exits 1 and prints a line for each file that has any, or 0. With --fix it prints the files it changed.
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

WORDS_FILE = Path(__file__).resolve().parents[1] / "src/main/resources/us-spelling.txt"
AMERICAN = dict(line.split("=") for line in WORDS_FILE.read_text(encoding="utf-8").splitlines()
                if line and not line.startswith("#"))
PREFIX = "(un|re|dis|multi|pre|)"
# CaptionWording.java has the same.
ENDING = "(?:s|d|r|rs|ed|er|ers|ing|ings|y|ly|ish|less|ful|fully|al|ally|able|ably|ist|ists|ite|ites|hood|hoods)?"
BRITISH = re.compile(rf"\b{PREFIX}({'|'.join(sorted(AMERICAN, key=len, reverse=True))})(?={ENDING}\b)", re.IGNORECASE)
LANGUAGE_VALUE = re.compile(r'("(?:[^"\\]|\\.)*"\s*:\s*")((?:[^"\\]|\\.)*)(?=")')
JSON_KEY = re.compile(r'("(?:[^"\\\n]|\\.)*"\s*:)')
# Comments and characters come first, so that a quote in one of them opens no string.
JAVA_TOKEN = re.compile(r'''//[^\n]*|/\*.*?\*/|'(?:[^'\\\n]|\\.)+'|"""(?P<block>(?:\\.|[^\\])*?)"""|"(?P<string>(?:[^"\\\n]|\\.)*)"''',
                        re.DOTALL)
CODE_OR_LINK = re.compile(r"```.*?```|`[^`\n]*`|\]\([^)\s]*\)|https?://[^\s)>]+|<[^>\n]*>", re.DOTALL)
SHOWN_SOURCES = ("/src/main/", "/src/client/", "/src/recording/")


def american(text: str) -> str:
    def replace(match: re.Match[str]) -> str:
        prefix, word = match.groups()
        new = AMERICAN[word.lower()]
        return prefix + (new.upper() if word.isupper() else new.capitalize() if word[0].isupper() else new)

    return BRITISH.sub(replace, text)


def american_prose(text: str) -> str:
    parts, end = [], 0
    for kept in CODE_OR_LINK.finditer(text):
        parts += [american(text[end:kept.start()]), kept.group()]
        end = kept.end()
    return "".join(parts) + american(text[end:])


def american_block(text: str) -> str:
    """The keys of JSON in a text block are names in code."""
    parts = JSON_KEY.split(text)
    return "".join(part if index % 2 else american(part) for index, part in enumerate(parts))


def american_java(text: str) -> str:
    def replace(match: re.Match[str]) -> str:
        if match["block"] is not None:
            return f'"""{american_block(match["block"])}"""'
        content = match["string"]
        shown = content and (" " in content.strip() or content[0].isupper() and not content.isupper())
        return f'"{american(content)}"' if shown else match.group()

    return JAVA_TOKEN.sub(replace, text)


def rewritten(path: str, text: str) -> str:
    if path.endswith("en_us.json"):
        return LANGUAGE_VALUE.sub(lambda match: match[1] + american(match[2]), text)
    if path == "README.md":
        return american_prose(text)
    return american_java(text)


def british_files(repo: Path, tests: bool = False) -> dict[str, tuple[str, str]]:
    """Each file with British text, as it is and as it should be."""
    listed = subprocess.run(["git", "-C", str(repo), "ls-files", "-z", "--", "README.md", "*en_us.json", "*.java"],
                            capture_output=True, text=True, check=True).stdout
    found = {}
    for path in filter(None, listed.split("\0")):
        if path.endswith(".java") and not tests and not any(part in f"/{path}" for part in SHOWN_SOURCES):
            continue
        text = (repo / path).read_bytes().decode("utf-8")
        new = rewritten(path, text)
        if new != text:
            found[path] = (text, new)
    return found


def problems(repo: Path) -> list[str]:
    lines = []
    for path, (text, new) in british_files(repo).items():
        number, line = next((number, line) for number, (line, other)
                            in enumerate(zip(text.splitlines(), new.splitlines()), 1) if line != other)
        lines.append(f"{path}:{number} has British spelling ({line.strip()[:80]}). Run scripts/us_spelling.py REPO --fix "
                     "of MinecraftModConventions")
    return lines


def fix(repo: Path) -> list[str]:
    found = british_files(repo, tests=True)
    for path, (_, new) in found.items():
        (repo / path).write_bytes(new.encode("utf-8"))
    return list(found)


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("repo", type=Path)
    parser.add_argument("--fix", action="store_true")
    args = parser.parse_args(argv)
    lines = fix(args.repo) if args.fix else problems(args.repo)
    print("\n".join(lines))
    return 1 if lines and not args.fix else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
