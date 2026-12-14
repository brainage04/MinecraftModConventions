#!/usr/bin/env python3
"""Pregenerate the 64-chunk gallery worlds listed in gallery-worlds.json with Chunky on a headless Fabric 26.3 server.

usage: showcase_pregen.py MODS_DIR SERVER_JAR OUT_DIR WORLD_ID [WORLD_ID...]

MODS_DIR holds Fabric API, Chunky and optionally C2ME and Lithium. Each world lands in
OUT_DIR/seed<seed>-<minecraft>-r<radius>/world. That folder is the cache key: a folder with a pregen-done file is
skipped, and a folder without one is an error (delete it by hand). Servers listen on 127.0.0.1 only.
"""
import json
import os
import shutil
import subprocess
import sys
import threading
import time

WORLDS_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "gallery-worlds.json")
DONE_FILE = "pregen-done"
STARTUP_TIMEOUT_S = 300
TASK_TIMEOUT_S = 3600
STOP_TIMEOUT_S = 120
POLL_S = 0.5
BASE_PORT = 25700
COMMAND_GAP_S = 0.3
SERVER_HEAP = "6G"
SERVER_HEAP_MIN = "2G"
SIMULATION_DISTANCE = 8


def pregenerate(spec: dict, minecraft: str, dimension: str, mods_dir: str, server_jar: str, out_dir: str, port: int) -> str:
    pregen = spec["pregen"]
    run = os.path.join(out_dir, "seed%s-%s-r%d" % (spec["seed"], minecraft, pregen["radius_chunks"]))
    if os.path.exists(os.path.join(run, DONE_FILE)):
        return "cached " + run
    os.makedirs(out_dir, exist_ok=True)
    os.mkdir(run)
    os.mkdir(run + "/mods")
    for jar in os.listdir(mods_dir):
        shutil.copy2(os.path.join(mods_dir, jar), run + "/mods/" + jar)
    with open(run + "/eula.txt", "w") as eula:
        eula.write("eula=true\n")
    with open(run + "/server.properties", "w") as properties:
        properties.write(
            "server-ip=127.0.0.1\nonline-mode=false\nlevel-name=world\nlevel-seed=%s\nview-distance=2\n"
            "simulation-distance=%d\nspawn-protection=0\nmax-tick-time=-1\nsync-chunk-writes=false\n"
            "enable-rcon=false\nserver-port=%d\n" % (spec["seed"], SIMULATION_DISTANCE, port))
    proc = subprocess.Popen(
        ["java", "-Xmx" + SERVER_HEAP, "-Xms" + SERVER_HEAP_MIN, "-jar", os.path.abspath(server_jar), "nogui"], cwd=run,
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
    state = {"ready": False, "finished": None, "rejected": None}

    def read() -> None:
        with open(run + "/pregen.log", "w") as log:
            for line in proc.stdout:
                log.write(line)
                log.flush()
                if "Done (" in line:
                    state["ready"] = True
                if "[Chunky] Task finished" in line:
                    state["finished"] = line.strip()
                if "Unknown or incomplete command" in line:
                    state["rejected"] = line.strip()

    threading.Thread(target=read, daemon=True).start()

    def send(command: str) -> None:
        proc.stdin.write(command + "\n")
        proc.stdin.flush()

    try:
        deadline = time.time() + STARTUP_TIMEOUT_S
        while not state["ready"]:
            if proc.poll() is not None or time.time() > deadline:
                raise RuntimeError("server did not start; see %s/pregen.log" % run)
            time.sleep(POLL_S)
        start = time.time()
        for command in ["chunky world " + dimension,
                        "chunky center %d %d" % (pregen["center_x"], pregen["center_z"]),
                        "chunky shape square", "chunky radius %dc" % pregen["radius_chunks"], "chunky start"]:
            send(command)
            time.sleep(COMMAND_GAP_S)
        deadline = time.time() + TASK_TIMEOUT_S
        while not state["finished"]:
            if proc.poll() is not None or state["rejected"] or time.time() > deadline:
                raise RuntimeError("chunky did not finish: %s; see %s/pregen.log" % (state["rejected"], run))
            time.sleep(POLL_S)
        wall_s = time.time() - start
    finally:
        if proc.poll() is None:
            send("stop")
            try:
                proc.wait(timeout=STOP_TIMEOUT_S)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()
                state["killed"] = True
    if state.get("killed") or proc.returncode != 0:
        raise RuntimeError("server did not stop cleanly (exit %s); see %s/pregen.log" % (proc.returncode, run))
    with open(os.path.join(run, DONE_FILE), "w") as done:
        done.write("wall_s=%.1f %s\n" % (wall_s, state["finished"]))
    return "generated %s in %.0f s" % (run, wall_s)


def main() -> int:
    if len(sys.argv) < 5:
        print(__doc__, file=sys.stderr)
        return 2
    mods_dir, server_jar, out_dir, ids = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4:]
    with open(WORLDS_FILE, encoding="utf-8") as handle:
        catalog = json.load(handle)
    by_id = {world["id"]: world for world in catalog["worlds"]}
    unknown = [world_id for world_id in ids if world_id not in by_id]
    if unknown:
        print("unknown world ids %s; known: %s" % (unknown, sorted(by_id)), file=sys.stderr)
        return 2
    for index, world_id in enumerate(ids):
        print(world_id, pregenerate(by_id[world_id], catalog["minecraft"], catalog["dimension"], mods_dir, server_jar,
                                    out_dir, BASE_PORT + index), flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
