"""Standard-library checks for the IW-06A ink material pack.

    python3 tools/art/check_ink_materials.py

Decodes the committed PNGs with an independent decoder, checks size, channels,
alpha bounds, variation and repeat-safe seams, then regenerates the pack twice
into separate temporary directories and compares hashes.
"""
import hashlib
import os
import struct
import sys
import tempfile
import unittest
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.normpath(os.path.join(HERE, "..", "..", "pico", "app", "src", "main", "res", "drawable-nodpi"))
sys.path.insert(0, HERE)
import ink_materials  # noqa: E402

SEAM_RANK_LIMIT = 0.98


def read(path):
    with open(path, "rb") as f:
        return f.read()


def decode_png(path_or_bytes):
    """Return (width, height, channels, rows) for 8-bit non-interlaced RGB/RGBA PNGs."""
    data = path_or_bytes if isinstance(path_or_bytes, bytes) else read(path_or_bytes)
    assert data[:8] == b"\x89PNG\r\n\x1a\n", "not a PNG"
    pos, idat, ihdr = 8, b"", None
    while pos < len(data):
        (length,) = struct.unpack(">I", data[pos:pos + 4])
        tag = data[pos + 4:pos + 8]
        body = data[pos + 8:pos + 8 + length]
        (crc,) = struct.unpack(">I", data[pos + 8 + length:pos + 12 + length])
        assert crc == zlib.crc32(tag + body) & 0xFFFFFFFF, "bad CRC"
        if tag == b"IHDR":
            ihdr = struct.unpack(">IIBBBBB", body)
        elif tag == b"IDAT":
            idat += body
        pos += 12 + length
    w, h, depth, ctype, _, _, interlace = ihdr
    assert depth == 8 and ctype in (2, 6) and interlace == 0, "unsupported PNG layout"
    bpp = 3 if ctype == 2 else 4
    raw = zlib.decompress(idat)
    stride = w * bpp
    rows, prev, pos = [], bytearray(stride), 0
    for _ in range(h):
        ftype, line = raw[pos], bytearray(raw[pos + 1:pos + 1 + stride])
        pos += 1 + stride
        for i in range(stride):
            a = line[i - bpp] if i >= bpp else 0
            b = prev[i]
            c = prev[i - bpp] if i >= bpp else 0
            if ftype == 1:
                line[i] = (line[i] + a) & 255
            elif ftype == 2:
                line[i] = (line[i] + b) & 255
            elif ftype == 3:
                line[i] = (line[i] + ((a + b) >> 1)) & 255
            elif ftype == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[i] = (line[i] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        rows.append(bytes(line))
        prev = line
    return w, h, bpp, rows


def pixel_hash(png):
    w, h, bpp, rows = png
    return hashlib.sha256(struct.pack(">III", w, h, bpp) + b"".join(rows)).hexdigest()


def channel(png, k):
    w, h, bpp, rows = png
    return [[row[x * bpp + k] for x in range(w)] for row in rows]


def luma(png):
    w, h, bpp, rows = png
    return [[(299 * r[x * bpp] + 587 * r[x * bpp + 1] + 114 * r[x * bpp + 2]) / 1000.0
             for x in range(w)] for r in rows]


def stats(grid):
    vals = [v for r in grid for v in r]
    m = sum(vals) / len(vals)
    return m, (sum((v - m) ** 2 for v in vals) / len(vals)) ** 0.5, min(vals), max(vals)


def seam_rank(grid, axis):
    """Fraction of interior line-to-line steps smaller than the wrap-around step.

    A repeat-safe tile has an ordinary wrap step (rank well below 1); a hard
    seam makes the wrap step an outlier (rank close to 1).
    """
    if axis == "u":
        grid = [list(c) for c in zip(*grid)]  # columns become rows
    n = len(grid)
    steps = [sum(abs(a - b) for a, b in zip(grid[i], grid[i + 1])) for i in range(n - 1)]
    wrap = sum(abs(a - b) for a, b in zip(grid[-1], grid[0]))
    return sum(1 for s in steps if s < wrap) / len(steps)


def load(name):
    return decode_png(os.path.join(ASSETS, name))


class Xuan(unittest.TestCase):
    def test_opaque_ivory_restrained_seamless(self):
        png = load("ink_material_xuan.png")
        self.assertEqual(png[:3], (512, 512, 3))
        lum = luma(png)
        mean, std, lo, hi = stats(lum)
        self.assertTrue(220 <= mean <= 240, mean)       # light paper ground
        self.assertTrue(1.0 <= std <= 6.0, std)         # visible but restrained grain
        self.assertGreater(lo, 170)                     # no hard dark blotches
        r, b = stats(channel(png, 0))[0], stats(channel(png, 2))[0]
        self.assertTrue(8 <= r - b <= 26, r - b)        # warm, not heavily sepia
        for axis in "uv":
            self.assertLess(seam_rank(lum, axis), SEAM_RANK_LIMIT, axis)


class Sumi(unittest.TestCase):
    def test_opaque_dark_varied_seamless(self):
        png = load("ink_material_sumi.png")
        self.assertEqual(png[:3], (512, 512, 3))
        lum = luma(png)
        mean, std, lo, hi = stats(lum)
        self.assertTrue(25 <= mean <= 70, mean)         # reads as a dark silhouette
        self.assertGreater(std, 6.0)                    # organic dry/wet variation
        self.assertLess(hi, 150)                        # no bright specular highlight
        rows = [sum(r) / len(r) for r in lum]
        self.assertLess(abs(sum(rows[:128]) - sum(rows[-128:])) / 128, 6.0)  # no V gradient
        for axis in "uv":
            self.assertLess(seam_rank(lum, axis), SEAM_RANK_LIMIT, axis)


class BrushEdge(unittest.TestCase):
    def test_rgba_mask_layout(self):
        png = load("ink_material_brush_edge.png")
        self.assertEqual(png[:3], (512, 128, 4))
        alpha = channel(png, 3)
        flat = [a for r in alpha for a in r]
        self.assertEqual(max(alpha[0] + alpha[-1]), 0)            # clamped V borders transparent
        self.assertEqual(max(max(r[:2]) for r in alpha[:2] + alpha[-2:]), 0)
        self.assertGreaterEqual(max(flat), 250)                    # cohesive dark core
        partial = sum(1 for a in flat if 16 <= a <= 239) / len(flat)
        self.assertGreater(partial, 0.08)                          # useful wet and dry alpha
        clear = sum(1 for a in flat if a == 0) / len(flat)
        self.assertGreater(clear, 0.05)                            # real transparency at sides
        centre = alpha[60:68]
        self.assertGreater(sum(sum(r) for r in centre) / (8 * 512), 200)
        lum = luma(png)
        self.assertLess(max(v for r in lum for v in r), 90)        # no bright fringe colour
        self.assertLess(seam_rank(alpha, "u"), SEAM_RANK_LIMIT)    # repeats along U


class SeamCheck(unittest.TestCase):
    def test_detects_a_cut_tile(self):
        # Counterexample: a crop is not periodic, so its wrap step must be flagged.
        lum = luma(load("ink_material_xuan.png"))
        self.assertGreaterEqual(seam_rank([r[:400] for r in lum], "u"), SEAM_RANK_LIMIT)
        alpha = channel(load("ink_material_brush_edge.png"), 3)
        self.assertGreaterEqual(seam_rank([r[:300] for r in alpha], "u"), SEAM_RANK_LIMIT)


class Determinism(unittest.TestCase):
    def test_two_isolated_runs_match_committed(self):
        runs = []
        for _ in range(2):
            with tempfile.TemporaryDirectory() as tmp:
                ink_materials.generate(tmp)
                runs.append({n: read(os.path.join(tmp, n)) for n in ink_materials.MATERIALS})
        self.assertEqual(runs[0], runs[1])                         # byte-identical
        for name, data in runs[0].items():
            if read(os.path.join(ASSETS, name)) != data:          # another zlib build may encode differently
                self.assertEqual(pixel_hash(decode_png(data)), pixel_hash(load(name)), name)


def report():
    total = 0
    for name in ink_materials.MATERIALS:
        path = os.path.join(ASSETS, name)
        size = os.path.getsize(path)
        total += size
        png = decode_png(path)
        print(f"{name} {png[0]}x{png[1]} channels={png[2]} bytes={size}")
        print(f"  file_sha256={hashlib.sha256(read(path)).hexdigest()}")
        print(f"  pixel_sha256={pixel_hash(png)}")
    print(f"total_bytes={total}")


if __name__ == "__main__":
    report()
    unittest.main(verbosity=2)
