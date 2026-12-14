#!/usr/bin/env python3
"""Headless pregeneration benchmark: a Fabric 26.3 server with Chunky, with or without C2ME.

usage: pregen_bench.py LABEL vanilla|c2me RADIUS_CHUNKS

Expects fabric-server.jar and mods/ (Chunky, Fabric API, and optionally C2ME and Lithium) next to the script.
Prints one RESULT line with the wall time and the chunks Chunky processed.
"""
import subprocess, sys, os, shutil, time, re, threading
label, flavour, radius = sys.argv[1], sys.argv[2], int(sys.argv[3])
base = os.path.dirname(os.path.abspath(__file__))
run = os.path.join(base, "run-" + label)
shutil.rmtree(run, ignore_errors=True)
os.makedirs(run + "/mods")
for jar in os.listdir(base + "/mods"):
    if flavour == "vanilla" and jar.startswith(("c2me", "lithium")):
        continue
    shutil.copy(base + "/mods/" + jar, run + "/mods/" + jar)
open(run + "/eula.txt", "w").write("eula=true\n")
open(run + "/server.properties", "w").write(
    "online-mode=false\nlevel-seed=5459\nview-distance=2\nsimulation-distance=5\nspawn-protection=0\n"
    "max-tick-time=-1\nsync-chunk-writes=false\nenable-rcon=false\nserver-port=%d\n" % (25600 + radius % 50 + (1 if flavour == "c2me" else 0) * 100))
proc = subprocess.Popen(["java", "-Xmx6G", "-Xms2G", "-jar", base + "/fabric-server.jar", "nogui"], cwd=run,
                        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
log = open(run + "/bench.log", "w")
state = {"ready": False, "done": False, "t_ready": None, "line": None}
def reader():
    for line in proc.stdout:
        log.write(line); log.flush()
        if "Done (" in line and not state["ready"]:
            state["ready"] = True
        if "Task finished for" in line or "Task finished" in line:
            state["done"] = True; state["line"] = line.strip()
threading.Thread(target=reader, daemon=True).start()
def send(c):
    proc.stdin.write(c + "\n"); proc.stdin.flush()
t0 = time.time()
while not state["ready"]:
    if proc.poll() is not None: sys.exit("server exited early; see " + run + "/bench.log")
    time.sleep(0.2)
    if time.time() - t0 > 300: sys.exit("startup timeout")
t_start = time.time()
for c in ["chunky world minecraft:overworld", "chunky center 0 0", "chunky shape circle", "chunky radius %d" % (radius * 16), "chunky start"]:
    send(c); time.sleep(0.3)
while not state["done"]:
    if proc.poll() is not None: sys.exit("server died")
    time.sleep(0.5)
wall = time.time() - t_start
send("stop"); proc.wait(timeout=120)
print("RESULT label=%s flavour=%s radius=%d wall_s=%.1f chunky=%r" % (label, flavour, radius, wall, state["line"]))
