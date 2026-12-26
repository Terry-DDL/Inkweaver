#!/usr/bin/env python3
"""Draws the launcher icon: a brush ring on paper with a vermilion seal. Our own art, standard library only.

python3 tools/art/app_icon.py    writes the five icon files into pico/app/src/main/res
"""
import math
import random
import struct
import zlib
from pathlib import Path

SIZE = 1024
RES = Path(__file__).resolve().parents[2] / "pico/app/src/main/res"
PAPER = (242, 235, 220)
INK = (30, 30, 34)
SEAL = (176, 56, 40)
FIELD = 24.0  # Pixels over which the distance field of the launcher rises from the edge inwards.


def blank():
    return [0.0] * (SIZE * SIZE)


def stamp(cover, cx, cy, radius):
    """Adds one soft-edged dot."""
    for y in range(max(0, int(cy - radius - 1)), min(SIZE, int(cy + radius + 2))):
        for x in range(max(0, int(cx - radius - 1)), min(SIZE, int(cx + radius + 2))):
            a = min(1.0, max(0.0, radius + 0.5 - math.hypot(x - cx, y - cy)))
            if a > cover[y * SIZE + x]:
                cover[y * SIZE + x] = a


def brush_ring():
    """One open ring drawn with a brush: heavy where it starts, thinning into separate hairs."""
    cover = blank()
    rng = random.Random(7)
    hairs = [(rng.uniform(-1, 1), rng.uniform(0.10, 0.22), rng.uniform(0.62, 1.0)) for _ in range(34)]
    for offset, thickness, reach in [(0.0, 0.78, 0.70)] + hairs:
        for i in range(900):
            t = i / 899 * reach
            angle = math.radians(118 + 322 * t)
            width = 58 * (1 - 0.55 * t) * min(1.0, 0.45 + 9 * t)
            radius = 250 + 14 * math.sin(2.6 * t) + offset * width
            fade = min(1.0, (reach - i / 899 * reach) * 9)
            stamp(cover, 500 + radius * math.cos(angle), 505 + radius * math.sin(angle), max(0.6, width * thickness * fade))
    return cover


def seal():
    cover = blank()
    for y in range(SIZE // 2, SIZE):
        for x in range(SIZE // 2, SIZE):
            dx, dy = max(abs(x - 770) - 44, 0), max(abs(y - 748) - 44, 0)
            a = min(1.0, max(0.0, 14.5 - math.hypot(dx, dy)))
            # Three strands of water cut out of the stamp, like a carved character.
            wave = 6 * math.sin((y - 748) / 17)
            if abs(y - 748) < 40 and min(abs(x - 770 - wave - k) for k in (-27, 0, 27)) < 5:
                a = 0.0
            cover[y * SIZE + x] = a
    return cover


def disc():
    cover = blank()
    for y in range(SIZE):
        for x in range(SIZE):
            cover[y * SIZE + x] = min(1.0, max(0.0, 512 - math.hypot(x - 511.5, y - 511.5)))
    return cover


def layer(*parts):
    """[(coverage, colour)] painted over one another, as straight-alpha RGBA."""
    out = bytearray(SIZE * SIZE * 4)
    for cover, colour in parts:
        for i, a in enumerate(cover):
            if a <= 0:
                continue
            j = i * 4
            below = out[j + 3] / 255 * (1 - a)
            total = a + below
            for c in range(3):
                out[j + c] = round((colour[c] * a + out[j + c] * below) / total)
            out[j + 3] = round(total * 255)
    return out


def field(rgba):
    """Distance from the outside, inwards, as grey with the same alpha (chamfer distance transform)."""
    d = [FIELD if rgba[i * 4 + 3] >= 128 else 0.0 for i in range(SIZE * SIZE)]
    for order, steps in ((range(SIZE), ((-1, 0, 1.0), (0, -1, 1.0), (-1, -1, 1.414), (1, -1, 1.414))),
                         (range(SIZE - 1, -1, -1), ((1, 0, 1.0), (0, 1, 1.0), (1, 1, 1.414), (-1, 1, 1.414)))):
        for y in order:
            for x in order:
                i = y * SIZE + x
                if d[i] == 0:
                    continue
                for dx, dy, cost in steps:
                    if 0 <= x + dx < SIZE and 0 <= y + dy < SIZE:
                        d[i] = min(d[i], d[i + dy * SIZE + dx] + cost)
    return bytearray(v for x in d for v in [round(x / FIELD * 255)] * 4)


def save(name, rgba):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    rows = b"".join(b"\x00" + bytes(rgba[y * SIZE * 4:(y + 1) * SIZE * 4]) for y in range(SIZE))
    (RES / name).write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", SIZE, SIZE, 8, 6, 0, 0, 0))
                             + chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b""))


def main():
    paper, ring, mark = disc(), brush_ring(), seal()
    back = layer((paper, PAPER))
    front = layer((ring, INK), (mark, SEAL))
    save("drawable/icon_3d_layer_0.png", back)
    save("drawable/icon_3d_layer_1.png", front)
    save("drawable/icon_3d_sdf_0.png", field(back))
    save("drawable/icon_3d_sdf_1.png", field(front))
    save("mipmap-xxxhdpi/ic_spatial_launcher.png", layer((paper, PAPER), (ring, INK), (mark, SEAL)))


if __name__ == "__main__":
    main()
