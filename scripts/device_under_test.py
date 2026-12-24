"""The graphics card for the film scripts' tests. On a host without one, the processor stands in for it, with the filters
that do the same to a picture."""
import shutil
import subprocess

import flipbook

NAL_LENGTH_BYTES = 4
FILLER_NAL = 12

if shutil.which("ffmpeg") and subprocess.run(
        ["ffmpeg", "-v", "error", "-f", "lavfi", "-i", "color=s=320x180", "-frames:v", "1", *flipbook.CARD.encode,
         "-f", "null", "-"], capture_output=True).returncode != 0:
    flipbook.CARD = flipbook.Card((), "scale={}:{}:flags=area", "format=nv12",
                                  ("-c:v", "libx264", "-crf", "18", "-pix_fmt", "yuv420p"))


def spoil_last_packet(video) -> None:
    """Turns the video's last packet into filler data, which decodes to no picture."""
    packets = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "packet=pos,pts",
                              "-of", "csv=p=0", str(video)], check=True, capture_output=True, text=True).stdout.split()
    at = int(packets[-1].split(",")[1])
    with open(video, "r+b") as file:
        file.seek(at + NAL_LENGTH_BYTES)
        file.write(bytes([FILLER_NAL]))


def frame_count(video) -> int:
    return int(subprocess.run(["ffprobe", "-v", "error", "-count_frames", "-select_streams", "v:0",
                               "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", str(video)],
                              check=True, capture_output=True, text=True).stdout.strip())
