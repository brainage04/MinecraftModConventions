"""The graphics card for the film scripts' tests. On a host without one, the processor stands in for it, with the filters
that do the same to a picture."""
import shutil
import subprocess

import flipbook

if not shutil.which("nvidia-smi") or subprocess.run(["nvidia-smi", "-L"], capture_output=True).returncode != 0:
    flipbook.CARD = flipbook.Card((), "scale={}:{}:flags=area", "format=nv12",
                                  ("-c:v", "libx264", "-crf", "18", "-pix_fmt", "yuv420p"))


def frame_count(video) -> int:
    return int(subprocess.run(["ffprobe", "-v", "error", "-count_frames", "-select_streams", "v:0",
                               "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", str(video)],
                              check=True, capture_output=True, text=True).stdout.strip())
