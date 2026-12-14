#!/usr/bin/env python3
"""Headless pregeneration benchmark: a Fabric 26.3 server with Chunky, with or without C2ME.

usage: pregen_bench.py LABEL vanilla|c2me RADIUS_CHUNKS

Expects fabric-server.jar and mods/ (Chunky, Fabric API, and optionally C2ME and Lithium) next to the script.
Both arms get every jar in mods/ except C2ME in the vanilla arm. The server listens on 127.0.0.1 only, in a new
run-LABEL directory (an existing one is an error). Prints one RESULT line with the wall time from the start of the
Chunky task and the chunks and duration Chunky reports; exits 1 when the task does not finish or when the
server log shows C2ME loaded in the vanilla arm or missing in the c2me arm, and 2 when the c2me arm has no c2me*.jar.
"""
import os
import re
import subprocess
import sys
import threading
import time

STARTUP_TIMEOUT_S = 300
TASK_TIMEOUT_S = 3600
STOP_TIMEOUT_S = 120
POLL_S = 0.5
BASE_PORT = 25600
COMMAND_GAP_S = 0.3
C2ME_JAR_PREFIX = "c2me"
LOADED_C2ME = re.compile(r"^\s*- c2me \S+")


def is_c2me_jar(name: str) -> bool:
    return name.startswith(C2ME_JAR_PREFIX) and name.endswith(".jar")


def main() -> int:
    if len(sys.argv) != 4 or sys.argv[2] not in ("vanilla", "c2me"):
        print(__doc__, file=sys.stderr)
        return 2
    label, flavour, radius = sys.argv[1], sys.argv[2], int(sys.argv[3])
    base = os.path.dirname(os.path.abspath(__file__))
    run = os.path.join(base, "run-" + label)
    jars = os.listdir(base + "/mods")
    if flavour == "c2me" and not any(is_c2me_jar(jar) for jar in jars):
        print("the c2me arm needs a %s* jar in %s/mods" % (C2ME_JAR_PREFIX, base), file=sys.stderr)
        return 2
    os.mkdir(run)
    os.mkdir(run + "/mods")
    for jar in jars:
        if flavour == "vanilla" and jar.startswith(C2ME_JAR_PREFIX):
            continue
        os.link(base + "/mods/" + jar, run + "/mods/" + jar)
    with open(run + "/eula.txt", "w") as eula:
        eula.write("eula=true\n")
    with open(run + "/server.properties", "w") as properties:
        properties.write(
            "server-ip=127.0.0.1\nonline-mode=false\nlevel-seed=5459\nview-distance=2\nsimulation-distance=5\n"
            "spawn-protection=0\nmax-tick-time=-1\nsync-chunk-writes=false\nenable-rcon=false\n"
            "server-port=%d\n" % (BASE_PORT + radius))
    proc = subprocess.Popen(
        ["java", "-Xmx6G", "-Xms2G", "-jar", base + "/fabric-server.jar", "nogui"], cwd=run,
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
    state = {"ready": False, "finished": None, "rejected": None, "c2me_loaded": False}

    def read() -> None:
        with open(run + "/bench.log", "w") as log:
            for line in proc.stdout:
                log.write(line)
                log.flush()
                if LOADED_C2ME.match(line):
                    state["c2me_loaded"] = True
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
                print("server did not start; see " + run + "/bench.log", file=sys.stderr)
                return 1
            time.sleep(POLL_S)
        if state["c2me_loaded"] != (flavour == "c2me"):
            print("the %s arm started with C2ME %s; see %s/bench.log"
                  % (flavour, "loaded" if state["c2me_loaded"] else "missing", run), file=sys.stderr)
            return 1
        start = time.time()
        for command in ["chunky world minecraft:overworld", "chunky center 0 0", "chunky shape circle",
                        "chunky radius %dc" % radius, "chunky start"]:
            send(command)
            time.sleep(COMMAND_GAP_S)
        deadline = time.time() + TASK_TIMEOUT_S
        while not state["finished"]:
            if proc.poll() is not None or state["rejected"] or time.time() > deadline:
                print("chunky did not finish: %s; see %s/bench.log" % (state["rejected"], run), file=sys.stderr)
                return 1
            time.sleep(POLL_S)
        print("RESULT label=%s flavour=%s radius=%d wall_s=%.1f chunky=%r"
              % (label, flavour, radius, time.time() - start, state["finished"]))
        return 0
    finally:
        if proc.poll() is None:
            send("stop")
            try:
                proc.wait(timeout=STOP_TIMEOUT_S)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()


if __name__ == "__main__":
    sys.exit(main())
