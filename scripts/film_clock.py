"""The stopwatch `trim_stages.py` draws on a cut film and `film_checks.py` reads back."""
from __future__ import annotations

import functools
import json
import subprocess
from fractions import Fraction
from pathlib import Path

# The stopwatch in the top row, in the recording HUD's look: its padding and pixel size (GUI scale 3 at 1080p).
CLOCK_ROWS = 360
CLOCK_PADDING = 4
# The recording HUD reads the same file (FilmClock.java) and keeps its panels beside this box.
_BOX = json.loads(Path(__file__).with_name("film_clock.json").read_text())
CLOCK_WIDTH, CLOCK_HEIGHT = _BOX["width"], _BOX["height"]
CLOCK_BACKDROP = bytes((0, 0, 0, 144))
CLOCK_COLOUR = bytes((255, 255, 255, 255))
CLOCK_SHADOW = bytes((62, 62, 62, 255))
CLOCK_GLYPH_HEIGHT = 7
CLOCK_GLYPHS = {
    "0": (" ### ", "#   #", "#  ##", "# # #", "##  #", "#   #", " ### "),
    "1": ("  #  ", " ##  ", "  #  ", "  #  ", "  #  ", "  #  ", "#####"),
    "2": (" ### ", "#   #", "    #", "  ## ", " #   ", "#   #", "#####"),
    "3": (" ### ", "#   #", "    #", "  ## ", "    #", "#   #", " ### "),
    "4": ("   ##", "  # #", " #  #", "#   #", "#####", "    #", "    #"),
    "5": ("#####", "#    ", "#### ", "    #", "    #", "#   #", " ### "),
    "6": ("  ## ", " #   ", "#    ", "#### ", "#   #", "#   #", " ### "),
    "7": ("#####", "#   #", "    #", "   # ", "  #  ", "  #  ", "  #  "),
    "8": (" ### ", "#   #", "#   #", " ### ", "#   #", "#   #", " ### "),
    "9": (" ### ", "#   #", "#   #", " ####", "    #", "   # ", " ##  "),
    ":": (" ", "#", " ", " ", " ", "#", " "),
    ".": (" ", " ", " ", " ", " ", " ", "#"),
}


def video_height_and_rate(path: Path) -> tuple:
    """The video's height in pixels and its exact frame rate, as a fraction."""
    height, rate = subprocess.run(
        ["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=height,r_frame_rate",
         "-of", "csv=p=0", str(path)], check=True, capture_output=True, text=True).stdout.strip().split(",")[:2]
    return int(height), Fraction(rate)


def clock_scale(height: int) -> int:
    return max(1, round(height / CLOCK_ROWS))


def clock_place(events: list, first_scene_millis: float) -> tuple:
    """The left and top edge of the stopwatch in the video, from the recorder's event log."""
    places = [event for event in events if event["event"] == "stopwatch"]
    if not places:
        raise SystemExit("the event log does not say where the stopwatch goes. Record the take again with this version")
    before = [place for place in places if place["time_millis"] <= first_scene_millis]
    place = before[-1] if before else places[0]
    if place is not places[-1]:
        moved = places[places.index(place) + 1]["time_millis"] - first_scene_millis
        raise SystemExit(f"the stopwatch would move {moved / 1000:.2f} s after the first scene starts. Set the GUI scale before it")
    return place["left"], place["top"]


def clock_text(seconds: Fraction) -> str:
    """The film's own time as MM:SS.cc."""
    hundredths = int(seconds * 100)
    return f"{hundredths // 6000:02d}:{hundredths // 100 % 60:02d}.{hundredths % 100:02d}"


@functools.lru_cache
def drawn_glyph(character: str, scale: int) -> tuple:
    """The rows of one character with its shadow and the gap after it, as RGBA bytes at `scale`."""
    glyph = CLOCK_GLYPHS[character]
    cells = [[CLOCK_BACKDROP] * (len(glyph[0]) + 1) for _ in range(CLOCK_GLYPH_HEIGHT + 1)]
    for offset, colour in ((1, CLOCK_SHADOW), (0, CLOCK_COLOUR)):
        for row, line in enumerate(glyph):
            for column, mark in enumerate(line):
                if mark == "#":
                    cells[offset + row][offset + column] = colour
    return tuple(b"".join(cell * scale for cell in row) for row in cells)


def clock_picture(text: str, scale: int) -> tuple:
    """The clock panel as (width, height, RGBA bytes): white pixel digits with a shadow on the overlay's backdrop."""
    columns = sum(len(CLOCK_GLYPHS[character][0]) + 1 for character in text)
    width, height = columns + 2 * CLOCK_PADDING, CLOCK_GLYPH_HEIGHT + 1 + 2 * CLOCK_PADDING
    if (width, height) != (CLOCK_WIDTH, CLOCK_HEIGHT):
        raise ValueError(f"the stopwatch at {text} is {width}x{height}, but film_clock.json reserves "
                         f"{CLOCK_WIDTH}x{CLOCK_HEIGHT}")
    side = CLOCK_BACKDROP * (CLOCK_PADDING * scale)
    band = CLOCK_BACKDROP * (width * scale * CLOCK_PADDING * scale)
    rows = zip(*(drawn_glyph(character, scale) for character in text))
    picture = band + b"".join((side + b"".join(row) + side) * scale for row in rows) + band
    return width * scale, height * scale, picture
