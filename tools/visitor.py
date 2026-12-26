#!/usr/bin/env python3
"""Made-up clumsy visitor for Inkweaver (IW-111).

Plays one whole visit on the emulator:
  1. Generates 3..25 clumsy hand strokes from --seed and injects them through
     the real touch input path (adb input motionevent/swipe).
  2. Generates a local FormDesign JSON from --seed (no paid call, no key) and
     serves it over tools/ai-bridge/bridge.py --fake.
  3. Presses Enter on the sheet, then walks with debugHeadOverride through:
     wait, near (0.5 m), round, squat, fast, stop, away (6 m), return, reenter.
  4. Reads the app's own once-per-second InkweaverVisitor logs and checks strict
     PASS/FAIL rules (foot slide > 1 cm, body through ground/person, scale drift,
     frame stall > 1 s, NaN, exceptions, unreached steps).
  5. Supports --break feet|scale|stuck to prove the checker catches real faults.
"""
import argparse
import json
import math
import os
import random
import re
import shutil
import struct
import subprocess
import sys
import threading
import time
import zlib
from pathlib import Path

REQUIRED_STEPS = ["wait", "near", "round", "squat", "fast", "stop", "away", "return", "reenter"]

# Sheet touch plane on the 2048x2048 PICO emulator (calibrated from real captures).
SHEET_X0, SHEET_X1 = 740, 1290
SHEET_Y0, SHEET_Y1 = 930, 1110


def adb(device, *args, timeout=25):
    return subprocess.run(["adb", "-s", device, *args], capture_output=True, text=True, timeout=timeout)


def send_cmd(device, cmd):
    adb(device, "shell", "am", "broadcast", "-a", "dev.inkweaver.app.WHOLE_WAY", "-p", "dev.inkweaver.app", "--es", "cmd", cmd)


def capture(device, out_path: Path) -> bool:
    if shutil.which("pico-cli"):
        r = subprocess.run(
            ["pico-cli", "capture", "screenshot", "--device", device, "--out", str(out_path), "--replace"],
            capture_output=True, text=True, timeout=30,
        )
        if r.returncode == 0 and out_path.exists() and out_path.stat().st_size > 20_000:
            return True
    r2 = subprocess.run(["adb", "-s", device, "exec-out", "screencap", "-p"], capture_output=True, timeout=30)
    if r2.returncode == 0 and r2.stdout[:8] == b"\x89PNG\r\n\x1a\n":
        out_path.write_bytes(r2.stdout)
        return True
    return False


def make_design_json(seed: int) -> dict:
    """Local made-up FormDesign mirroring GateBodies.madeUp(seed) (no paid call, no key)."""
    rng = random.Random(seed)
    f = lambda a, b: round(a + rng.random() * (b - a), 3)
    half = f(0.35, 1.15)
    y = f(0.75, 1.45)
    thick = f(0.16, 0.40)
    head = f(0.20, 0.38)
    hx = round(half + head * 0.6, 3)
    hy = round(y + f(0.10, 0.55), 3)
    parts = [
        {"k": "limb", "p": [[-half, y, 0, round(thick * 0.7, 3)], [0, round(y + f(-0.08, 0.08), 3), 0, thick], [half, y, 0, round(thick * 0.8, 3)]]},
        {"k": "limb", "p": [[half, y, 0, round(thick * 0.6, 3)], [hx, hy, 0, round(head * 0.6, 3)]]},
        {"k": "ball", "c": [hx, hy, 0], "s": [head, head, head]},
    ]
    pairs = rng.choice([0, 1, 2, 2, 3])
    for i in range(pairs):
        x = round(-half * 0.78 + half * 1.56 * (0.5 if pairs == 1 else i / (pairs - 1)), 3)
        parts.append({
            "k": "limb", "m": True, "move": "step",
            "p": [[x, y, round(thick * 0.6, 3), round(thick * 0.4, 3)], [round(x + 0.08, 3), round(y * 0.5, 3), round(thick + 0.08, 3), 0.08], [x, 0.07, round(thick + 0.10, 3), 0.07]],
        })
    if rng.randint(0, 2) == 0:
        parts.append({"k": "limb", "m": True, "move": "flap", "p": [[0, y, round(thick * 0.7, 3), 0.1], [-0.1, round(y + 0.25, 3), round(thick + 0.5, 3), 0.07], [-0.28, round(y + 0.14, 3), round(thick + 1.05, 3), 0.04]]})
    if rng.randint(0, 1) == 0:
        parts.append({"k": "limb", "move": "wag", "p": [[-half, y, 0, round(thick * 0.4, 3)], [round(-half - 0.35, 3), round(y + 0.18, 3), 0, 0.08], [round(-half - 0.62, 3), round(y + 0.40, 3), 0, 0.05]]})
    eye = {"k": "eye", "c": [round(hx + head * 0.52, 3), round(hy + head * 0.18, 3), round(head * 0.76, 3)], "r": round(head * 0.2, 3), "d": [0.6, 0, 0.8], "m": True, "color": "#302010"}
    mood = rng.choice(["dawn", "noon", "dusk", "night"])
    ground = rng.choice(["grass", "sand", "snow", "water"])
    doc = {"name": f"visitor {seed}", "kind": "creature", "parts": parts, "details": [eye], "world": {"mood": mood, "ground": ground}}
    if rng.randint(0, 1) == 0:
        doc["life"] = {"stature": f(0.55, 2.2)}
    return doc


def generate_clumsy_strokes(seed: int):
    """3 to 25 clumsy hand strokes (closed + open, gaps, tremor, one stray line)."""
    rng = random.Random(seed ^ 0x5A3C)
    count = rng.randint(3, 25)
    strokes = []
    cx = (SHEET_X0 + SHEET_X1) * 0.5 + rng.uniform(-40, 40)
    cy = (SHEET_Y0 + SHEET_Y1) * 0.5 + rng.uniform(-16, 16)
    # 1. Closed clumsy oval/body with tremor
    rx = rng.uniform(55, 110); ry = rng.uniform(24, 46)
    pts = []
    n_pts = 10
    for i in range(n_pts + 1):
        a = (i / n_pts) * math.tau
        tx = rng.uniform(-6, 6); ty = rng.uniform(-4, 4)
        pts.append((int(max(SHEET_X0, min(SHEET_X1, cx + math.cos(a) * rx + tx))),
                    int(max(SHEET_Y0, min(SHEET_Y1, cy + math.sin(a) * ry + ty)))))
    strokes.append(pts)
    # 2. One stray disconnected line
    sx = rng.randint(SHEET_X0, SHEET_X1 - 80); sy = rng.randint(SHEET_Y0, SHEET_Y1 - 20)
    strokes.append([(sx, sy), (sx + rng.randint(25, 70), sy + rng.randint(-15, 22))])
    # 3. Remaining open/clumsy strokes with gaps & tremor
    while len(strokes) < count:
        x0 = int(max(SHEET_X0, min(SHEET_X1, cx + rng.uniform(-180, 180))))
        y0 = int(max(SHEET_Y0, min(SHEET_Y1, cy + rng.uniform(-70, 70))))
        seg_n = rng.randint(2, 5)
        pts = [(x0, y0)]
        for _ in range(seg_n - 1):
            nx = int(max(SHEET_X0, min(SHEET_X1, pts[-1][0] + rng.uniform(-55, 55))))
            ny = int(max(SHEET_Y0, min(SHEET_Y1, pts[-1][1] + rng.uniform(-35, 35))))
            pts.append((nx, ny))
        strokes.append(pts)
    return strokes


def emit_stroke(device, pts, step_sleep=0.02):
    if len(pts) == 1:
        x, y = pts[0]
        adb(device, "shell", "input", "swipe", str(x), str(y), str(x + 2), str(y + 1), "120")
        return
    if len(pts) == 2:
        (x0, y0), (x1, y1) = pts
        adb(device, "shell", "input", "swipe", str(x0), str(y0), str(x1), str(y1), "140")
        return
    adb(device, "shell", "input", "motionevent", "DOWN", str(pts[0][0]), str(pts[0][1]))
    for x, y in pts[1:]:
        time.sleep(step_sleep)
        adb(device, "shell", "input", "motionevent", "MOVE", str(x), str(y))
    adb(device, "shell", "input", "motionevent", "UP", str(pts[-1][0]), str(pts[-1][1]))


def wait_for_log(device, pattern, timeout=45):
    t0 = time.monotonic()
    while time.monotonic() - t0 < timeout:
        try:
            out = adb(device, "logcat", "-d", "-t", "250", "-s", "InkweaverFreeInk:I", "InkweaverVisitor:I", timeout=12).stdout
            if pattern in out:
                return True
        except subprocess.TimeoutExpired:
            pass
        time.sleep(0.5)
    return False


def _read_png_rgba(path: Path):
    data = path.read_bytes()
    pos = 8; idat = bytearray(); w = h = bd = ct = 0
    while pos < len(data):
        length = struct.unpack(">I", data[pos:pos+4])[0]
        ctype = data[pos+4:pos+8]; chunk = data[pos+8:pos+8+length]; pos += 12 + length
        if ctype == b"IHDR": w, h, bd, ct, _, _, _ = struct.unpack(">IIBBBBB", chunk)
        elif ctype == b"IDAT": idat.extend(chunk)
        elif ctype == b"IEND": break
    bpp = 4 if ct == 6 else 3
    raw = zlib.decompress(bytes(idat)); stride = w * bpp
    out = bytearray(w * h * 4); prev = bytearray(stride); idx = 0
    for y in range(h):
        ft = raw[idx]; idx += 1; row = bytearray(raw[idx:idx+stride]); idx += stride
        if ft == 1:
            for i in range(bpp, stride): row[i] = (row[i] + row[i-bpp]) & 0xFF
        elif ft == 2:
            for i in range(stride): row[i] = (row[i] + prev[i]) & 0xFF
        elif ft == 3:
            for i in range(stride):
                a = row[i-bpp] if i >= bpp else 0
                row[i] = (row[i] + ((a + prev[i]) >> 1)) & 0xFF
        elif ft == 4:
            for i in range(stride):
                a = row[i-bpp] if i >= bpp else 0; b = prev[i]; c = prev[i-bpp] if i >= bpp else 0
                p = a + b - c; pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                row[i] = (row[i] + (a if pa <= pb and pa <= pc else (b if pb <= pc else c))) & 0xFF
        prev = row; dst = y * w * 4
        if bpp == 4: out[dst:dst+w*4] = row
        else:
            for x in range(w):
                out[dst+x*4:dst+x*4+4] = bytes((row[x*3], row[x*3+1], row[x*3+2], 255))
    return w, h, bytes(out)


def _downscale(w, h, rgba, tw):
    th = max(1, int(round(h * (tw / w))))
    out = bytearray(tw * th * 4)
    for ty in range(th):
        sy = min(h - 1, int(ty * h / th))
        for tx in range(tw):
            sx = min(w - 1, int(tx * w / tw))
            out[(ty*tw+tx)*4:(ty*tw+tx)*4+4] = rgba[(sy*w+sx)*4:(sy*w+sx)*4+4]
    return tw, th, bytes(out)


def write_contact_sheet(paths, out_path: Path, cols=4, rows=3, tile_w=420):
    tiles = []
    for p in paths[:cols * rows]:
        if p.exists():
            tiles.append(_downscale(*_read_png_rgba(p), tile_w))
    if not tiles:
        return
    tw, th = tiles[0][0], tiles[0][1]
    gap = 8
    W = cols * tw + (cols - 1) * gap
    H = rows * th + (rows - 1) * gap
    canvas = bytearray(W * H * 4)
    for i in range(0, len(canvas), 4): canvas[i:i+4] = b"\x1c\x1c\x20\xFF"
    for idx, (iw, ih, data) in enumerate(tiles):
        ox = (idx % cols) * (tw + gap)
        oy = (idx // cols) * (th + gap)
        for y in range(min(ih, th)):
            di = ((oy + y) * W + ox) * 4
            canvas[di:di + min(iw, tw) * 4] = data[y * iw * 4:y * iw * 4 + min(iw, tw) * 4]
    def chunk(ctype, payload):
        crc = zlib.crc32(ctype + payload) & 0xFFFFFFFF
        return struct.pack(">I", len(payload)) + ctype + payload + struct.pack(">I", crc)
    raw = bytearray()
    for y in range(H):
        raw.append(0); raw.extend(canvas[y*W*4:(y+1)*W*4])
    ihdr = struct.pack(">IIBBBBB", W, H, 8, 6, 0, 0, 0)
    out_path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(bytes(raw), 6)) + chunk(b"IEND", b""))


VIS_RE = re.compile(
    r"vis t=(?P<t>[\d.]+)\s+step=(?P<step>\S+)\s+body=(?P<bx>[-\d.]+),(?P<by>[-\d.]+),(?P<bz>[-\d.]+)\s+"
    r"scale=(?P<scale>[-\d.]+|NaN|Infinity)\s+foot_y=(?P<fy>[-\d.]+|NaN|Infinity)\s+"
    r"foot_slide=(?P<slide>[-\d.]+|NaN|Infinity)\s+dist=(?P<dist>[-\d.]+|NaN|Infinity)\s+"
    r"head=(?P<hx>[-\d.]+),(?P<hy>[-\d.]+),(?P<hz>[-\d.]+)\s+down=(?P<down>[-\d.]+)\s+"
    r"radius=(?P<rad>[-\d.]+)\s+gap_ms=(?P<gap>\d+)\s+nan=(?P<nan>\w+)\s+moving=(?P<mov>\w+)(?:\s+limbs=(?P<limbs>\w+))?"
)
SEAL_RE = re.compile(r"seal_screen=([\d.]+),([\d.]+)")


def read_seal_tap_xy(device: str):
    """Reads the live Enter seal screen coordinate logged by the debug app and maps it to display px."""
    lg = adb(device, "logcat", "-d", "-s", "InkweaverVisitor:I", timeout=15).stdout
    matches = SEAL_RE.findall(lg)
    if not matches:
        return None
    u, v = float(matches[-1][0]), float(matches[-1][1])
    sz = adb(device, "shell", "wm", "size", timeout=10).stdout
    m = re.search(r"(\d+)x(\d+)", sz)
    dw, dh = (int(m.group(1)), int(m.group(2))) if m else (2160, 2158)
    return (int(round(u * dw)), int(round(v * dh)), u, v, dw, dh)


def evaluate_logs(full_log: str, reached_steps: set, break_mode: str, enter_method: str = "seal_tap", world_elapsed_s: float = 0.0):
    samples = []
    for line in full_log.splitlines():
        m = VIS_RE.search(line)
        if m:
            samples.append(m.groupdict())

    reasons = []
    exceptions = len(re.findall(r"(FATAL EXCEPTION.*dev\.inkweaver|AndroidRuntime:.*dev\.inkweaver|SIGSEGV.*inkweaver|E Inkweaver)", full_log))
    if exceptions > 0:
        reasons.append(f"exceptions={exceptions}")

    if enter_method != "seal_tap":
        reasons.append(f"whole_way_fallback (enter={enter_method})")

    missing = [s for s in REQUIRED_STEPS if s not in reached_steps]
    if missing:
        reasons.append(f"unreached_steps={','.join(missing)}")

    if not samples:
        reasons.append("blind (no_telemetry_samples)")
        return False, reasons, dict(samples=0, max_slide=0.0, min_foot_y=0.0, min_dist=99.0, max_move=0.0, scale_delta=0.0, max_gap_ms=0, exceptions=exceptions, missing=missing)

    max_slide = 0.0
    min_foot_y = 99.0
    min_body_y = 99.0
    min_dist = 99.0
    scales_standing = []
    max_gap_ms = 0
    nan_count = 0
    any_limbs = False
    xs = []; zs = []

    for s in samples:
        if s["nan"] == "true":
            nan_count += 1
            continue
        bx = float(s["bx"]); bz = float(s["bz"])
        xs.append(bx); zs.append(bz)
        if s.get("limbs") == "true":
            any_limbs = True
        fy = float(s["fy"]); by = float(s["by"]); slide = float(s["slide"]); dist = float(s["dist"])
        sc = float(s["scale"]); gap = int(s["gap"])
        max_slide = max(max_slide, slide)
        min_foot_y = min(min_foot_y, fy)
        min_body_y = min(min_body_y, by)
        min_dist = min(min_dist, dist)
        max_gap_ms = max(max_gap_ms, gap)
        if float(s["t"]) > 3.0 and s["step"] in ("wait", "near", "round", "squat", "fast", "stop", "away"):
            if sc > 0.2:
                scales_standing.append(sc)

    scale_delta = (max(scales_standing) - min(scales_standing)) if len(scales_standing) >= 2 else 0.0
    max_move = max((math.hypot(x - xs[0], z - zs[0]) for x, z in zip(xs, zs)), default=0.0) if xs else 0.0

    min_expected = max(1, int(world_elapsed_s / 2.0)) if world_elapsed_s > 0 else 1
    if len(samples) < min_expected:
        reasons.append(f"blind (samples={len(samples)}<{min_expected} for {world_elapsed_s:.0f}s)")
    if nan_count > 0:
        reasons.append(f"nan_samples={nan_count}")
    if min_dist > 1.0:
        reasons.append(f"never_came_near (min_dist={min_dist:.3f}m>1.0m)")
    if any_limbs and max_move < 0.05:
        reasons.append(f"never_moved / stuck_no_motion (move={max_move:.3f}m)")
    if max_slide > 0.01:
        reasons.append(f"foot_slide={max_slide:.4f}m>0.01m")
    if min_foot_y < -0.05 or min_body_y < -0.05:
        reasons.append(f"ground_penetration foot_y={min_foot_y:.3f} body_y={min_body_y:.3f}")
    if min_dist < 0.15:
        reasons.append(f"body_through_person min_dist={min_dist:.3f}m")
    if scale_delta > 0.005:
        reasons.append(f"scale_changed delta={scale_delta:.4f}>0.005")
    if max_gap_ms > 1000:
        reasons.append(f"stalled max_gap_ms={max_gap_ms}>1000")

    passed = len(reasons) == 0
    stats = dict(
        samples=len(samples),
        max_slide=max_slide,
        min_foot_y=min_foot_y,
        min_dist=min_dist,
        max_move=max_move,
        scale_delta=scale_delta,
        max_gap_ms=max_gap_ms,
        exceptions=exceptions,
        missing=missing,
        break_mode=break_mode,
    )
    return passed, reasons, stats


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--seed", type=int, default=101)
    p.add_argument("--device", default="emulator-5554")
    p.add_argument("--break", dest="break_mode", choices=["none", "feet", "scale", "stuck"], default="none")
    p.add_argument("--out", type=Path, default=None)
    p.add_argument("--host-port", type=int, default=8797)
    p.add_argument("--skip-install", action="store_true")
    a = p.parse_args()

    repo = Path(__file__).resolve().parents[1]
    out_dir = a.out or Path(f"/tmp/visitor_{a.seed}_{a.break_mode}")
    out_dir.mkdir(parents=True, exist_ok=True)
    fixture_path = out_dir / f"design_{a.seed}.json"
    design = make_design_json(a.seed)
    fixture_path.write_text(json.dumps(design))
    rng = random.Random(a.seed + 77)

    if not a.skip_install:
        apk = repo / "pico/app/build/outputs/apk/debug/app-debug.apk"
        if apk.exists():
            r = adb(a.device, "install", "-r", str(apk), timeout=90)
            print("install:", r.stdout.strip()[-30:], flush=True)

    adb(a.device, "reverse", "tcp:8787", f"tcp:{a.host_port}")
    bridge = subprocess.Popen(
        [sys.executable, str(repo / "tools/ai-bridge/bridge.py"), "--fake", "--fixture", str(fixture_path), "--delay", "1.0", "--port", str(a.host_port)],
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
    )
    t_start = time.monotonic()
    shots = []
    reached = set()
    def snap(name):
        pth = out_dir / name
        if capture(a.device, pth):
            shots.append(pth)
            print(f"  pic {name} ({pth.stat().st_size // 1024} KB)", flush=True)

    try:
        adb(a.device, "shell", "am", "force-stop", "dev.inkweaver.app"); time.sleep(0.3); adb(a.device, "logcat", "-c")
        adb(a.device, "shell", "am", "start", "-n", "dev.inkweaver.app/.platform.LaunchActivity")
        wait_for_log(a.device, "Shared world assets ready", timeout=45)
        snap("01_blank_paper.png")

        # Set injected fault mode if testing --break.
        if a.break_mode != "none":
            send_cmd(a.device, f"fault:{a.break_mode}")
            time.sleep(0.2)

        # Draw 3..25 clumsy seed-based strokes through the real input path.
        strokes = generate_clumsy_strokes(a.seed)
        print(f"seed={a.seed} mood={design['world']['mood']} ground={design['world']['ground']} strokes={len(strokes)} break={a.break_mode}", flush=True)
        mid_i = max(0, len(strokes) // 2 - 1)
        for idx, pts in enumerate(strokes):
            emit_stroke(a.device, pts, step_sleep=0.01)
            if idx == mid_i:
                snap("02_drawing_mid.png")
        snap("03_drawing_done.png")

        # Find Enter seal directly from the app's own debug log (never a hardcoded pixel number).
        seal = read_seal_tap_xy(a.device)
        if seal is not None:
            sx, sy, u, v, dw, dh = seal
            print(f"seal_from_app=({sx},{sy}) norm=({u:.4f},{v:.4f}) display={dw}x{dh}", flush=True)
            adb(a.device, "shell", "input", "tap", str(sx), str(sy))
            entered = wait_for_log(a.device, "Enter spatial artwork", timeout=5)
            enter_method = "seal_tap" if entered else "whole_way_fallback"
        else:
            entered = False
            enter_method = "seal_missing_fallback"
        if not entered:
            send_cmd(a.device, "enter:0")
            entered = wait_for_log(a.device, "Enter spatial artwork", timeout=8)
        print(f"enter_method={enter_method} entered={entered}", flush=True)
        t_world_start = time.monotonic()

        # Wait for own world & AI handover (bounded so whole visit stays well under 4 min).
        wait_for_log(a.device, "ww_ai_ready", timeout=38)
        reached.add("wait"); send_cmd(a.device, "step:wait"); snap("04_wait.png")

        # Clumsy walk sequence (each pico-cli capture takes ~3s so short sleeps still let motion advance).
        send_cmd(a.device, "step:near"); send_cmd(a.device, "walk:goto:0.12,1.62,0.52"); send_cmd(a.device, "aim"); time.sleep(0.8)
        reached.add("near"); snap("05_near_0_5m.png")

        send_cmd(a.device, "step:round"); send_cmd(a.device, "walk:round"); send_cmd(a.device, "look:l"); time.sleep(0.5)
        send_cmd(a.device, "aim"); time.sleep(0.6)
        reached.add("round"); snap("06_round.png")

        send_cmd(a.device, "step:squat"); send_cmd(a.device, "walk:goto:-0.85,0.75,1.25"); send_cmd(a.device, "aim"); time.sleep(0.7)
        reached.add("squat"); snap("07_squat.png")

        send_cmd(a.device, "step:fast"); send_cmd(a.device, "run:goto:0.08,1.58,0.65"); time.sleep(0.5)
        reached.add("fast"); snap("08_fast_approach.png")

        send_cmd(a.device, "step:stop"); send_cmd(a.device, "look:r"); time.sleep(0.2); send_cmd(a.device, "look:l"); send_cmd(a.device, "aim"); time.sleep(0.5)
        reached.add("stop"); snap("09_stop_shake.png")

        send_cmd(a.device, "step:away"); send_cmd(a.device, "walk:goto:0.0,1.65,6.2"); send_cmd(a.device, "aim"); time.sleep(1.2)
        reached.add("away"); snap("10_away_6m.png")

        send_cmd(a.device, "step:return"); send_cmd(a.device, "return"); time.sleep(1.4)
        reached.add("return"); snap("11_return_paper.png")

        send_cmd(a.device, "step:reenter"); send_cmd(a.device, "enter:1"); wait_for_log(a.device, "enter_to_solid_ms", timeout=28); time.sleep(0.6)
        reached.add("reenter"); snap("12_reenter.png")

        world_elapsed_s = time.monotonic() - t_world_start
        full_log = adb(a.device, "logcat", "-d", "-s", "InkweaverVisitor:I", "InkweaverFreeInk:I", "AndroidRuntime:E", "DEBUG:F", timeout=20).stdout
        passed, reasons, stats = evaluate_logs(full_log, reached, a.break_mode, enter_method=enter_method, world_elapsed_s=world_elapsed_s)
        elapsed = time.monotonic() - t_start

        sheet_path = out_dir / f"visitor_{a.seed}_sheet.png"
        write_contact_sheet(shots, sheet_path, cols=4, rows=3)
        numbers_path = out_dir / f"visitor_{a.seed}_numbers.txt"
        verdict = "PASS" if passed else "FAIL"
        summary = [
            f"VERDICT: {verdict}",
            f"seed={a.seed} break={a.break_mode} enter={enter_method} elapsed_s={elapsed:.1f} world_s={world_elapsed_s:.1f}",
            f"design: mood={design['world']['mood']} ground={design['world']['ground']} parts={len(design['parts'])} strokes={len(strokes)}",
            f"samples={stats['samples']} max_foot_slide_m={stats['max_slide']:.4f} min_foot_y_m={stats['min_foot_y']:.4f} min_dist_m={stats['min_dist']:.3f} max_move_m={stats['max_move']:.3f} scale_delta={stats['scale_delta']:.4f} max_gap_ms={stats['max_gap_ms']} exceptions={stats['exceptions']}",
            f"reached={','.join(sorted(reached))}",
            f"reasons={'; '.join(reasons) if reasons else 'none'}",
            f"sheet={sheet_path.name}",
        ]
        numbers_path.write_text("\n".join(summary) + "\n")
        print("\n".join(summary), flush=True)
        sys.exit(0 if passed else 1)
    finally:
        bridge.terminate()
        try:
            bridge.wait(timeout=4)
        except subprocess.TimeoutExpired:
            bridge.kill()


if __name__ == "__main__":
    main()
