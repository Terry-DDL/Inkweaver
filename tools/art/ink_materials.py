"""Deterministic generator for the Inkweaver ink material pack (IW-06A).

Python standard library only. Every pixel is computed here from a fixed seed;
no external image, photo or texture is read. Run:

    python3 tools/art/ink_materials.py --out <directory> [--seed 6061]

Outputs (see tools/art/README.md for UV, alpha and repeat behaviour):
    ink_material_xuan.png        512x512 RGB, opaque, tiles in U and V
    ink_material_sumi.png        512x512 RGB, opaque, tiles in U and V
    ink_material_brush_edge.png  512x128 RGBA (straight alpha), tiles in U only

Technique: noise is white noise blurred by repeated wrap-around box filters,
so every field is periodic and free of lattice or sine patterns. Fibers and
bristles are thin anti-aliased curves splatted with wrap-around coordinates.
"""
import argparse
import math
import os
import struct
import zlib
from itertools import accumulate

DEFAULT_SEED = 6061
MASK64 = (1 << 64) - 1


class Rng:
    """SplitMix64: small, portable and independent of Python's random module."""

    def __init__(self, seed):
        self.state = seed & MASK64

    def u64(self):
        self.state = (self.state + 0x9E3779B97F4A7C15) & MASK64
        z = self.state
        z = ((z ^ (z >> 30)) * 0xBF58476D1CE4E5B9) & MASK64
        z = ((z ^ (z >> 27)) * 0x94D049BB133111EB) & MASK64
        return z ^ (z >> 31)

    def random(self):
        return (self.u64() >> 11) * (1.0 / (1 << 53))

    def uniform(self, a, b):
        return a + (b - a) * self.random()

    def gauss(self):
        u1 = max(self.random(), 1e-12)
        return math.sqrt(-2.0 * math.log(u1)) * math.cos(2.0 * math.pi * self.random())


# ---------------------------------------------------------------- fields

def _blur_rows(rows, r):
    if r <= 0:
        return rows
    k = 2 * r + 1
    out = []
    for row in rows:
        ext = row[-r:] + row + row[:r]
        p = [0.0]
        p.extend(accumulate(ext))
        out.append([(p[i + k] - p[i]) / k for i in range(len(row))])
    return out


def _transpose(rows):
    return [list(c) for c in zip(*rows)]


def blur(rows, rx, ry, passes=3):
    """Wrap-around separable box blur; three passes approximate a Gaussian."""
    for _ in range(passes):
        rows = _blur_rows(rows, rx)
    rows = _transpose(rows)
    for _ in range(passes):
        rows = _blur_rows(rows, ry)
    return _transpose(rows)


def normalize(rows):
    n = sum(len(r) for r in rows)
    mean = sum(sum(r) for r in rows) / n
    var = sum(sum((v - mean) ** 2 for v in r) for r in rows) / n
    s = 1.0 / math.sqrt(var) if var > 0 else 0.0
    return [[(v - mean) * s for v in r] for r in rows]


def noise(rng, w, h, rx, ry, passes=3):
    """Periodic zero-mean unit-variance noise with blur radii rx (U) and ry (V)."""
    rows = [[rng.random() for _ in range(w)] for _ in range(h)]
    return normalize(blur(rows, rx, ry, passes))


def mix_fields(*pairs):
    rows = None
    for weight, field in pairs:
        if rows is None:
            rows = [[weight * v for v in r] for r in field]
        else:
            rows = [[a + weight * b for a, b in zip(ra, rb)] for ra, rb in zip(rows, field)]
    return normalize(rows)


def noise1d(rng, n, r, passes=3):
    return noise(rng, n, 1, r, 0, passes)[0]


def zeros(w, h):
    return [[0.0] * w for _ in range(h)]


def splat(field, x, y, sigma, amount):
    """Add a small Gaussian footprint centred at (x, y), wrapping both axes."""
    h, w = len(field), len(field[0])
    rad = 1 if sigma < 0.75 else 2
    inv = 1.0 / (2.0 * sigma * sigma)
    ix, iy = int(math.floor(x)), int(math.floor(y))
    for py in range(iy - rad, iy + rad + 2):
        fy = py + 0.5 - y
        row = field[py % h]
        for px in range(ix - rad, ix + rad + 2):
            fx = px + 0.5 - x
            row[px % w] += amount * math.exp(-(fx * fx + fy * fy) * inv)


def fiber(rng, field, x, y, angle, length, sigma, strength, wander, step=0.6):
    """Draw one tapered, gently wandering fiber into a periodic field."""
    steps = max(2, int(length / step))
    per_step = strength * step / (math.sqrt(2.0 * math.pi) * sigma)
    bend = rng.gauss() * wander
    for i in range(steps):
        t = i / (steps - 1)
        taper = math.sin(math.pi * t) ** 0.6
        splat(field, x, y, sigma, per_step * taper)
        bend = 0.92 * bend + rng.gauss() * wander * 0.4
        angle += bend
        x += math.cos(angle) * step
        y += math.sin(angle) * step


def smoothstep(a, b, x):
    t = (x - a) / (b - a)
    t = 0.0 if t < 0.0 else 1.0 if t > 1.0 else t
    return t * t * (3.0 - 2.0 * t)


def clamp(v, lo=0.0, hi=1.0):
    return lo if v < lo else hi if v > hi else v


def lerp3(c0, c1, t):
    return (c0[0] + (c1[0] - c0[0]) * t,
            c0[1] + (c1[1] - c0[1]) * t,
            c0[2] + (c1[2] - c0[2]) * t)


def to_byte(v):
    return 0 if v <= 0.0 else 255 if v >= 255.0 else int(v + 0.5)


# ---------------------------------------------------------------- materials

PAPER = (241.0, 235.0, 223.0)        # warm ivory, deliberately not sepia
PAPER_FIBER_DARK = (192.0, 181.0, 162.0)
PAPER_FIBER_LIGHT = (251.0, 249.0, 243.0)
INK_DEEP = (17.0, 17.0, 19.0)        # neutral sumi black
INK_PALE = (186.0, 181.0, 172.0)     # thinned ink / paper showing through


def xuan(seed, n=512):
    rng = Rng(seed * 7919 + 1)
    cloud = mix_fields((0.6, noise(rng, n, n, 44, 44)), (0.4, noise(rng, n, n, 16, 16)))
    mottle = noise(rng, n, n, 5, 5)
    grain = noise(rng, n, n, 1, 1, passes=2)
    dark = zeros(n, n)
    light = zeros(n, n)

    def start():
        # Fibers gather where the pulp cloud is denser.
        while True:
            x, y = rng.uniform(0, n), rng.uniform(0, n)
            c = cloud[int(y)][int(x)]
            if rng.random() < 0.3 + 0.7 * smoothstep(-1.5, 1.5, c):
                return x, y

    for _ in range(1500):   # fine translucent strands
        x, y = start()
        fiber(rng, light, x, y, rng.uniform(0, 2 * math.pi), rng.uniform(10, 46),
              rng.uniform(0.45, 0.75), rng.uniform(0.5, 1.0), 0.05)
    for _ in range(420):    # short darker strands
        x, y = start()
        fiber(rng, dark, x, y, rng.uniform(0, 2 * math.pi), rng.uniform(6, 30),
              rng.uniform(0.4, 0.6), rng.uniform(0.3, 0.7), 0.035)
    for _ in range(55):     # long wispy bark fibers, very faint
        x, y = start()
        fiber(rng, dark, x, y, rng.uniform(0, 2 * math.pi), rng.uniform(60, 190),
              rng.uniform(0.35, 0.5), rng.uniform(0.3, 0.5), 0.009)
    for _ in range(90):     # soft pulp specks, never hard blotches
        x, y = start()
        splat(dark, x, y, rng.uniform(0.6, 1.1), rng.uniform(0.25, 0.55))

    rows = []
    for y in range(n):
        out = bytearray()
        cr, mr, gr, dr, lr = cloud[y], mottle[y], grain[y], dark[y], light[y]
        for x in range(n):
            d = min(dr[x], 1.4)
            li = min(lr[x], 1.4)
            lum = 1.0 + 0.011 * cr[x] + 0.006 * mr[x] + 0.009 * gr[x]
            c = (PAPER[0] * lum, PAPER[1] * lum, PAPER[2] * lum)
            c = lerp3(c, PAPER_FIBER_DARK, clamp(d * 0.42))
            c = lerp3(c, PAPER_FIBER_LIGHT, clamp(li * 0.45))
            out += bytes((to_byte(c[0]), to_byte(c[1]), to_byte(c[2])))
        rows.append(bytes(out))
    return n, n, 2, rows


def sumi(seed, n=512):
    """Pigment for a brush ribbon or tube. Hair striation runs along U."""
    rng = Rng(seed * 104729 + 2)
    pool = mix_fields((0.6, noise(rng, n, n, 60, 22)), (0.4, noise(rng, n, n, 20, 9)))
    dryness = mix_fields((0.7, noise(rng, n, n, 40, 26)), (0.3, noise(rng, n, n, 14, 8)))
    hair = mix_fields((0.55, noise(rng, n, n, 36, 1)), (0.3, noise(rng, n, n, 90, 2)),
                      (0.15, noise(rng, n, n, 8, 1, passes=2)))
    grain = noise(rng, n, n, 1, 1, passes=1)

    rows = []
    for y in range(n):
        out = bytearray()
        pr, dr, hr, gr = pool[y], dryness[y], hair[y], grain[y]
        for x in range(n):
            dry = smoothstep(0.0, 1.8, dr[x])
            streak = 0.012 * hr[x] + 0.22 * dry * smoothstep(0.4, 1.8, hr[x])
            v = 0.105 + 0.03 * pr[x] + 0.025 * dry + streak + 0.014 * gr[x]
            c = lerp3(INK_DEEP, INK_PALE, clamp(v, 0.02, 0.5))
            out += bytes((to_byte(c[0]), to_byte(c[1]), to_byte(c[2])))
        rows.append(bytes(out))
    return n, n, 2, rows


def brush_edge(seed, w=512, h=128):
    """Stroke band: U (x) runs along the stroke and repeats, V (y) runs across it."""
    rng = Rng(seed * 15485863 + 3)
    centre = (h - 1) / 2.0
    top = [46 + 1.2 * a + 1.0 * b + 0.5 * c for a, b, c in
           zip(noise1d(rng, w, 40), noise1d(rng, w, 8), noise1d(rng, w, 2))]
    bottom = [47 + 1.1 * a + 0.9 * b + 0.5 * c for a, b, c in
              zip(noise1d(rng, w, 40), noise1d(rng, w, 8), noise1d(rng, w, 2))]
    dry_u = noise1d(rng, w, 40)
    lanes = mix_fields((0.6, noise(rng, w, h, 60, 2)), (0.4, noise(rng, w, h, 24, 1)))
    fray = mix_fields((0.6, noise(rng, w, h, 6, 0, passes=2)), (0.4, noise(rng, w, h, 2, 1, passes=2)))
    tone = mix_fields((0.7, noise(rng, w, h, 40, 1)), (0.3, noise(rng, w, h, 8, 2)))

    rows = []
    for y in range(h):
        out = bytearray()
        dv = y - centre
        side = 1.0 if dv < 0 else 0.35     # V < centre is the dry flank, V > centre the wet one
        border = smoothstep(1.0, 5.0, min(y, h - 1 - y))
        for x in range(w):
            hw = top[x] if dv < 0 else bottom[x]
            d = abs(dv) / hw
            dry = clamp(side * smoothstep(0.3, 0.95, d) * (0.7 + 0.45 * dry_u[x])
                        + 0.15 * smoothstep(0.5, 2.0, dry_u[x]))
            thr = -1.2 + 2.4 * dry
            keep = smoothstep(thr - 0.35, thr + 0.35, lanes[y][x])
            inner = 1.0 + (0.1 + 0.9 * keep - 1.0) * min(1.0, dry * 1.3)
            body = 1.0 - smoothstep(0.86, 1.0, d + 0.03 * fray[y][x])
            tips = 0.7 * side * keep * (1.0 - smoothstep(0.92, 1.1, d + 0.02 * fray[y][x]))
            bleed = 0.13 * (1.0 - smoothstep(0.97, 1.1, d + 0.015 * fray[y][x])) * (1.0 - dry)
            a = max(body * inner, tips, bleed) * border
            rim = math.exp(-((d - 0.88) / 0.08) ** 2) * (1.0 - dry)
            v = clamp(0.1 + 0.045 * tone[y][x] + 0.07 * dry - 0.05 * rim, 0.02, 0.4)
            c = lerp3(INK_DEEP, INK_PALE, v)
            out += bytes((to_byte(c[0]), to_byte(c[1]), to_byte(c[2]), to_byte(clamp(a) * 255.0)))
        rows.append(bytes(out))
    return w, h, 6, rows


MATERIALS = {
    "ink_material_xuan.png": xuan,
    "ink_material_sumi.png": sumi,
    "ink_material_brush_edge.png": brush_edge,
}


# ---------------------------------------------------------------- PNG output

def _paeth(a, b, c):
    p = a + b - c
    pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
    return a if pa <= pb and pa <= pc else b if pb <= pc else c


def _filter_rows(rows, bpp):
    """Adaptive PNG filtering (minimum sum of absolute differences per row)."""
    prev = bytes(len(rows[0]))
    out = bytearray()
    for row in rows:
        n = len(row)
        left = bytes(bpp) + row[:-bpp]
        upleft = bytes(bpp) + prev[:-bpp]
        cands = [
            row,
            bytes((row[i] - left[i]) & 255 for i in range(n)),
            bytes((row[i] - prev[i]) & 255 for i in range(n)),
            bytes((row[i] - ((left[i] + prev[i]) >> 1)) & 255 for i in range(n)),
            bytes((row[i] - _paeth(left[i], prev[i], upleft[i])) & 255 for i in range(n)),
        ]
        cost = [sum(v if v < 128 else 256 - v for v in c) for c in cands]
        best = cost.index(min(cost))
        out.append(best)
        out += cands[best]
        prev = row
    return bytes(out)


def encode_png(w, h, color_type, rows):
    bpp = 4 if color_type == 6 else 3

    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))

    ihdr = struct.pack(">IIBBBBB", w, h, 8, color_type, 0, 0, 0)
    idat = zlib.compress(_filter_rows(rows, bpp), 9)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", idat) + chunk(b"IEND", b"")


def generate(out_dir, seed=DEFAULT_SEED):
    os.makedirs(out_dir, exist_ok=True)
    written = []
    for name, build in MATERIALS.items():
        data = encode_png(*build(seed))
        path = os.path.join(out_dir, name)
        with open(path, "wb") as f:
            f.write(data)
        written.append(path)
    return written


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", required=True, help="output directory")
    parser.add_argument("--seed", type=int, default=DEFAULT_SEED)
    args = parser.parse_args()
    for path in generate(args.out, args.seed):
        print(path)


if __name__ == "__main__":
    main()
