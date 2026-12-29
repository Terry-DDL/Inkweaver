"""Deterministic generator for the two pictures of the desk (IW-383).

Python standard library only. Every pixel is computed here from a fixed seed;
no external image, photo or texture is read. Run:

    python3 tools/art/desk_materials.py --out pico/app/src/main/res/drawable-nodpi

Outputs (albedo only; the light is in the vertex colours of the meshes):
    ink_desk_wood.png    1024x512 RGB, old dark rosewood, grain along U
    ink_desk_things.png  1024x1024 RGB, atlas; the cells are listed in CELLS and
                         again in DeskCraft.kt (Cell)
"""
import argparse
import math
import os
import random
import struct
import zlib

SEED = 3830

# name: (left, top, width, height) in pixels
CELLS = {
    "white": (0, 0, 64, 64),
    "spiral": (0, 64, 256, 256),
    "paper": (256, 0, 256, 320),
    "porcelain": (512, 0, 256, 320),
    "ink": (768, 0, 256, 320),
    "stone": (0, 320, 512, 320),
    "celadon": (512, 320, 512, 320),
    "silk": (0, 640, 512, 64),
    "eye": (512, 640, 128, 128),
    "petal": (640, 640, 128, 128),
}


def clamp(v, lo=0.0, hi=1.0):
    return lo if v < lo else hi if v > hi else v


def smooth(a, b, x):
    t = clamp((x - a) / (b - a))
    return t * t * (3.0 - 2.0 * t)


def mix(a, b, t):
    return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t)


class Noise:
    """Value noise on a 256 x 256 lattice."""

    def __init__(self, seed):
        r = random.Random(seed)
        self.g = [r.random() for _ in range(65536)]

    def at(self, x, y):
        ix, iy = math.floor(x), math.floor(y)
        fx, fy = x - ix, y - iy
        fx = fx * fx * (3 - 2 * fx)
        fy = fy * fy * (3 - 2 * fy)
        x0, x1 = ix & 255, (ix + 1) & 255
        y0, y1 = (iy & 255) << 8, ((iy + 1) & 255) << 8
        g = self.g
        a = g[y0 | x0] + (g[y0 | x1] - g[y0 | x0]) * fx
        b = g[y1 | x0] + (g[y1 | x1] - g[y1 | x0]) * fx
        return a + (b - a) * fy

    def fbm(self, x, y):
        return self.at(x, y) * 0.57 + self.at(x * 2.1 + 17, y * 2.1 + 5) * 0.29 + self.at(x * 4.3 + 41, y * 4.3 + 29) * 0.14


def wood():
    w, h = 1024, 512
    n = Noise(SEED)
    r = random.Random(SEED)
    knots = [(r.uniform(60, w - 60), r.uniform(40, h - 40), r.uniform(10, 22)) for _ in range(5)]
    dark, body, warm = (72, 34, 29), (130, 68, 48), (170, 98, 62)
    px = []
    for y in range(h):
        row = []
        for x in range(w):
            # The grain flows: it is bent by slow noise and goes round the knots.
            v = y + (n.fbm(x / 260.0, y / 150.0) - 0.5) * 34
            eye = 0.0
            for kx, ky, kr in knots:
                dx, dy = (x - kx) / 4.0, y - ky
                d = math.sqrt(dx * dx + dy * dy)
                v += (ky - y) * 0.75 * math.exp(-d * d / (kr * kr * 3.0))
                eye = max(eye, math.exp(-d * d / (kr * kr * 0.35)))
            band = n.fbm(x / 420.0, v / 21.0)
            line = n.at(x / 120.0, v / 4.2)
            fine = n.at(x / 22.0, v / 1.6)
            c = mix(body, warm, smooth(0.46, 0.72, band))
            c = mix(c, dark, smooth(0.56, 0.84, line) * 0.52 + smooth(0.62, 0.9, fine) * 0.2)
            c = mix(c, dark, smooth(0.45, 0.20, band) * 0.45)
            c = mix(c, (40, 17, 16), eye * 0.85)
            # Pores.
            if n.at(x / 3.1 + 7, v / 1.3 + 3) > 0.80:
                c = mix(c, dark, 0.45)
            row.append(c)
        px.append(row)
    return w, h, px


def paper(u, v, n, _):
    base = (236, 226, 204)
    cloud = n.fbm(u * 7, v * 9)
    fibre = n.at(u * 90 + n.at(u * 9, v * 9) * 7, v * 14)
    across = n.at(u * 11, v * 120)
    c = mix(base, (219, 205, 176), smooth(0.45, 0.8, cloud) * 0.8)
    c = mix(c, (200, 184, 150), smooth(0.66, 0.92, fibre) * 0.6)
    return mix(c, (250, 244, 228), smooth(0.68, 0.95, across) * 0.6)


def spiral(u, v, n, _):
    dx, dy = u * 2 - 1, v * 2 - 1
    d = math.hypot(dx, dy)
    a = math.atan2(dy, dx) / (2 * math.pi)
    turn = (d * 6.5 - a + (n.at(u * 9, v * 9) - 0.5) * 0.35) % 1.0
    c = mix((238, 228, 205), (214, 197, 164), n.fbm(u * 14, v * 14))
    c = mix(c, (132, 108, 78), smooth(0.62, 0.86, turn) * smooth(1.0, 0.86, turn))
    c = mix(c, (78, 60, 44), smooth(0.20, 0.09, d))
    return mix(c, (250, 243, 226), smooth(0.90, 0.99, d))


def stone(u, v, n, _):
    a = n.fbm(u * 6, v * 4)
    b = n.fbm(u * 19 + 9, v * 13 + 4)
    c = mix((82, 66, 80), (112, 91, 102), smooth(0.35, 0.75, a))
    c = mix(c, (66, 56, 70), smooth(0.55, 0.8, b) * 0.7)
    vein = abs(n.fbm(u * 3 + 30, v * 5 + 30) - 0.5)
    c = mix(c, (154, 134, 138), smooth(0.016, 0.0, vein) * 0.6)
    if n.at(u * 220, v * 140) > 0.84:
        c = mix(c, (158, 142, 150), 0.45)
    return c


def eye(u, v, n, _):
    dx, dy = u * 2 - 1, (v * 2 - 1) * 1.15
    d = math.hypot(dx, dy) + (n.at(u * 8, v * 8) - 0.5) * 0.12
    edge = (100, 81, 94)
    c = (168, 172, 112)
    c = mix(c, (112, 126, 82), smooth(0.18, 0.34, d))
    c = mix(c, (182, 186, 130), smooth(0.40, 0.55, d))
    c = mix(c, (92, 100, 78), smooth(0.60, 0.72, d))
    c = mix(c, (44, 34, 40), smooth(0.16, 0.05, d))
    return mix(c, edge, smooth(0.70, 0.98, d))


def celadon(u, v, n, cracks):
    c = mix((158, 190, 171), (181, 208, 190), n.fbm(u * 5, v * 3))
    x, y = u * 14, v * 8.75
    ix, iy = int(x), int(y)
    best, second = 9.0, 9.0
    wx = x + (n.at(u * 40, v * 25) - 0.5) * 0.25
    wy = y + (n.at(u * 25 + 8, v * 40) - 0.5) * 0.25
    for j in range(iy - 1, iy + 2):
        for i in range(ix - 1, ix + 2):
            px, py = cracks[(i % 64) + 64 * (j % 64)]
            d = math.hypot(i + px - wx, j + py - wy)
            if d < best:
                best, second = d, best
            elif d < second:
                second = d
    return mix(c, (96, 126, 112), smooth(0.055, 0.0, second - best) * 0.62)


def porcelain(u, v, n, _):
    c = mix((236, 239, 236), (222, 230, 232), n.fbm(u * 5, v * 6))
    # A breath of blue: washed low on the peaks, the top of the cell is the top of a thing.
    wash = smooth(0.30, 1.0, v + (n.fbm(u * 6, v * 6) - 0.5) * 0.55)
    c = mix(c, (116, 147, 178), wash * 0.82)
    line = abs(n.fbm(u * 8 + 3, v * 4 + 3) - 0.52)
    return mix(c, (86, 116, 156), smooth(0.022, 0.0, line) * wash * 0.7)


def ink(u, v, n, _):
    c = mix((26, 23, 24), (44, 39, 39), n.fbm(u * 9, v * 11))
    worn = smooth(0.34, 0.62, n.fbm(u * 17 + 2, v * 21 + 2))
    border = min(abs(u - 0.14), abs(u - 0.86), abs(v - 0.08), abs(v - 0.92))
    inside = 0.13 < u < 0.87 and 0.07 < v < 0.93
    gold = smooth(0.022, 0.008, border) if inside else 0.0
    # A long cloud scroll down the middle.
    s = u - 0.5 - 0.17 * math.sin(v * 17.0)
    if 0.17 < v < 0.83:
        gold = max(gold, smooth(0.055, 0.02, abs(s)))
        for k in range(4):
            cy = 0.24 + k * 0.175
            side = 0.20 if k % 2 else -0.20
            d = math.hypot(u - 0.5 - side, (v - cy) * 1.25)
            gold = max(gold, smooth(0.022, 0.006, abs(d - 0.085)))
    return mix(c, (188, 150, 80), gold * (0.35 + 0.65 * worn))


def silk(u, v, n, _):
    twist = math.sin((u * 90 + v * 7) * 2 * math.pi)
    edge = min(v, 1 - v)
    k = 0.80 + 0.16 * twist + 0.10 * (n.at(u * 60, v * 9) - 0.5)
    k *= 0.65 + 0.35 * smooth(0.0, 0.22, edge)
    return (255 * k, 255 * k, 255 * k)


def petal(u, v, n, _):
    # The foot of the petal is at the bottom of the cell.
    c = mix((250, 232, 232), (219, 128, 142), smooth(0.25, 1.0, v))
    vein = abs(math.sin((u - 0.5) / (1.15 - v) * 16.0))
    c = mix(c, (196, 112, 128), smooth(0.14, 0.0, vein) * smooth(0.2, 0.7, v) * 0.55)
    return mix(c, (253, 242, 240), smooth(0.6, 0.9, n.fbm(u * 6, v * 6)) * 0.4)


def things():
    w, h = 1024, 1024
    px = [[(255, 255, 255)] * w for _ in range(h)]
    n = Noise(SEED + 1)
    r = random.Random(SEED + 2)
    cracks = [(r.random(), r.random()) for _ in range(4096)]
    painters = {
        "paper": paper, "spiral": spiral, "stone": stone, "eye": eye, "celadon": celadon,
        "porcelain": porcelain, "ink": ink, "silk": silk, "petal": petal,
    }
    for name, paint in painters.items():
        left, top, cw, ch = CELLS[name]
        for y in range(ch):
            for x in range(cw):
                px[top + y][left + x] = paint((x + 0.5) / cw, (y + 0.5) / ch, n, cracks)
    return w, h, px


def write_png(path, w, h, px):
    raw = bytearray()
    for row in px:
        raw.append(0)
        for c in row:
            raw += bytes((int(clamp(c[0], 0, 255) + 0.5), int(clamp(c[1], 0, 255) + 0.5), int(clamp(c[2], 0, 255) + 0.5)))

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    with open(path, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n")
        f.write(chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)))
        f.write(chunk(b"IDAT", zlib.compress(bytes(raw), 9)))
        f.write(chunk(b"IEND", b""))


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--out", required=True)
    out = ap.parse_args().out
    write_png(os.path.join(out, "ink_desk_wood.png"), *wood())
    write_png(os.path.join(out, "ink_desk_things.png"), *things())


if __name__ == "__main__":
    main()
