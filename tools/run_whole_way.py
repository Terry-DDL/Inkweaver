#!/usr/bin/env python3
"""Reusable whole-way emulator runner for Inkweaver (IW-41).

Runs any list of design JSON fixtures through the real HomeStage app flow using
`tools/ai-bridge/bridge.py --fake` (over `adb reverse tcp:8787 tcp:8797` so it
never conflicts with a host bridge on 8787):
  unique stored strokes -> Enter -> own drawing alive -> AI handover -> wait ->
  touch -> touch twice quickly -> come close -> Return.

Measures: Enter-to-standing ms, longest frame ms, PSS memory after each round,
peak active sound players (never > 6), and app errors/crashes in logcat.
"""
import argparse
import re
import subprocess
import sys
import threading
import time
from pathlib import Path

TWELVE = [
    "beetle", "centipede", "caterpillar", "snail",
    "octopus", "ostrich", "crab", "umbrella",
    "teapot", "wheel", "kite", "scrawl",
]


def adb(device, *args, check=False, timeout=25):
    return subprocess.run(["adb", "-s", device, *args], capture_output=True, text=True, check=check, timeout=timeout)


def send_cmd(device, cmd):
    adb(device, "shell", "am", "broadcast", "-a", "dev.inkweaver.app.WHOLE_WAY", "-p", "dev.inkweaver.app", "--es", "cmd", cmd)


def pss_kb(device):
    r = adb(device, "shell", "dumpsys", "meminfo", "dev.inkweaver.app")
    m = re.search(r"TOTAL PSS:\s+(\d+)|TOTAL\s+(\d+)", r.stdout)
    return int(m.group(1) or m.group(2)) if m else -1


def capture(device, out_path):
    r = subprocess.run(
        ["pico-cli", "capture", "screenshot", "--device", device, "--out", str(out_path), "--replace"],
        capture_output=True, text=True, timeout=30,
    )
    return r.returncode == 0 and out_path.exists()


def run_one(device, repo, idx, name, fixture, delay, host_port, out_dir, snap_moments=False, record_sec=0):
    bridge_cmd = [
        sys.executable, str(repo / "tools/ai-bridge/bridge.py"),
        "--fake", "--fixture", str(fixture), "--delay", str(delay), "--port", str(host_port),
    ]
    bridge_lines = []
    bridge = subprocess.Popen(bridge_cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)

    def drain():
        for line in bridge.stdout:
            bridge_lines.append(line.strip())

    t_drain = threading.Thread(target=drain, daemon=True)
    t_drain.start()
    rec_proc = None
    try:
        time.sleep(0.5)
        adb(device, "logcat", "-c")
        t_enter = time.monotonic()
        send_cmd(device, f"enter:{idx}")

        # Capture own drawing inflated before AI answers.
        time.sleep(3.5)
        if snap_moments:
            capture(device, out_dir / f"{name}_1_own.png")

        if record_sec > 0:
            rec_proc = subprocess.Popen(
                ["adb", "-s", device, "shell", "screenrecord", "--time-limit", str(record_sec), "/sdcard/iw41_round.mp4"],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
            )

        # Wait until fake bridge actually answers AND HomeStage finishes handover + bloom.
        deadline = time.monotonic() + max(24.0, delay + 18.0)
        answered = False
        while time.monotonic() < deadline:
            if any("ok in " in l for l in bridge_lines):
                answered = True
                break
            time.sleep(0.5)
        # Allow second world build + ink handover + bloom (about 7 s).
        time.sleep(7.5)
        if snap_moments:
            capture(device, out_dir / f"{name}_2_changed.png")

        # Touch once -> capture touched.
        send_cmd(device, "touch")
        time.sleep(1.1)
        if snap_moments:
            capture(device, out_dir / f"{name}_4_touched.png")

        # Touch twice quickly + come close + observe moving.
        send_cmd(device, "touch")
        time.sleep(0.22)
        send_cmd(device, "touch")
        send_cmd(device, "near")
        time.sleep(2.4)
        if snap_moments:
            capture(device, out_dir / f"{name}_3_moving.png")

        # Return cleanly.
        send_cmd(device, "return")
        time.sleep(2.8)

        if rec_proc is not None:
            rec_proc.wait(timeout=record_sec + 6)
            adb(device, "pull", "/sdcard/iw41_round.mp4", str(out_dir / "one_round.mp4"))

        mem = pss_kb(device)
        full_log = adb(device, "logcat", "-d").stdout
        errs = len(re.findall(r"(FATAL EXCEPTION.*dev\.inkweaver|AndroidRuntime:.*dev\.inkweaver|SIGSEGV.*inkweaver)", full_log))
        app_err_lines = re.findall(r"E Inkweaver[^\n]*", full_log)
        errs += len(app_err_lines)

        m_enter = re.findall(r"enter_to_solid_ms=(\d+)", full_log)
        enter_ms = int(m_enter[0]) if m_enter else -1
        if enter_ms < 0:
            m_b = re.findall(r"build_ms=(\d+)", full_log)
            enter_ms = int(m_b[0]) if m_b else -1

        frames = [int(x) for x in re.findall(r"max_frame_ms=(\d+)", full_log)]
        max_frame = max(frames) if frames else -1
        players = [int(x) for x in re.findall(r"peak_players=(\d+)", full_log)] + [int(x) for x in re.findall(r"players=(\d+)", full_log)]
        peak_players = max(players) if players else -1

        print(f"{name:14s} enter={enter_ms:5d}ms max_frame={max_frame:4d}ms pss={mem:7d}KB peak_players={peak_players:2d} errs={errs} answered={answered}", flush=True)
        return dict(name=name, enter_ms=enter_ms, max_frame_ms=max_frame, pss_kb=mem, peak_players=peak_players, errs=errs, answered=answered)
    finally:
        if rec_proc is not None and rec_proc.poll() is None:
            rec_proc.terminate()
        bridge.terminate()
        try:
            bridge.wait(timeout=3)
        except subprocess.TimeoutExpired:
            bridge.kill()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--device", default="emulator-5554")
    p.add_argument("--out", type=Path, default=Path("/tmp/iw41_ww2"))
    p.add_argument("--delay", type=float, default=1.0)
    p.add_argument("--host-port", type=int, default=8797)
    p.add_argument("--designs", nargs="*", default=TWELVE)
    p.add_argument("--snaps", nargs="*", default=["beetle", "octopus", "umbrella", "wheel"])
    p.add_argument("--rounds", type=int, default=3)
    p.add_argument("--record", type=int, default=0)
    a = p.parse_args()

    repo = Path(__file__).resolve().parents[1]
    a.out.mkdir(parents=True, exist_ok=True)
    adb(a.device, "reverse", "tcp:8787", f"tcp:{a.host_port}")
    adb(a.device, "shell", "am", "force-stop", "dev.inkweaver.app")
    time.sleep(0.6)
    adb(a.device, "shell", "am", "start", "-W", "-n", "dev.inkweaver.app/.platform.LaunchActivity")
    time.sleep(6.0)

    print("design         enter_ms  max_frame  pss_kb    peak_players  errs  answered", flush=True)
    for idx, name in enumerate(a.designs):
        fix = repo / f"pico/app/src/test/resources/motion/{name}.json"
        run_one(
            a.device, repo, idx + 1, name, fix, a.delay, a.host_port, a.out,
            snap_moments=(name in a.snaps),
            record_sec=(a.record if idx == 0 else 0),
        )
    print("--- EXTRA CONSECUTIVE ROUNDS (NO RESTART) ---", flush=True)
    for r in range(1, a.rounds + 1):
        name = a.designs[(r - 1) % len(a.designs)]
        fix = repo / f"pico/app/src/test/resources/motion/{name}.json"
        run_one(a.device, repo, 100 + r, f"r{r}_{name}", fix, a.delay, a.host_port, a.out, snap_moments=False)


if __name__ == "__main__":
    main()
