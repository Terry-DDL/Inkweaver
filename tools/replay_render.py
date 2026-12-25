#!/usr/bin/env python3
"""Offline shaded 5x2 contact-sheet renderer for IW-56 SkinHoldsTest dumps (stdlib only, no numpy/PIL)."""
import math
import os
import struct
import sys
import zlib


def write_png(path, width, height, rgb):
    raw = bytearray()
    row_bytes = width * 3
    for y in range(height):
        raw.append(0)
        start = y * row_bytes
        raw.extend(rgb[start : start + row_bytes])

    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    with open(path, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n")
        f.write(chunk(b"IHDR", ihdr))
        f.write(chunk(b"IDAT", zlib.compress(bytes(raw), 6)))
        f.write(chunk(b"IEND", b""))


def raster_tri(rgb, zbuf, w, h, p0, p1, p2, col):
    x0, y0, z0 = p0
    x1, y1, z1 = p1
    x2, y2, z2 = p2
    minx = max(0, int(math.floor(min(x0, x1, x2))))
    maxx = min(w - 1, int(math.ceil(max(x0, x1, x2))))
    miny = max(0, int(math.floor(min(y0, y1, y2))))
    maxy = min(h - 1, int(math.ceil(max(y0, y1, y2))))
    area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
    if abs(area) < 1e-6:
        return
    inv = 1.0 / area
    r, g, b = col
    for y in range(miny, maxy + 1):
        py = y + 0.5
        row = y * w
        for x in range(minx, maxx + 1):
            px = x + 0.5
            w0 = ((x1 - px) * (y2 - py) - (y1 - py) * (x2 - px)) * inv
            w1 = ((x2 - px) * (y0 - py) - (y2 - py) * (x0 - px)) * inv
            w2 = 1.0 - w0 - w1
            if w0 >= 0.0 and w1 >= 0.0 and w2 >= 0.0:
                z = w0 * z0 + w1 * z1 + w2 * z2
                idx = row + x
                if z > zbuf[idx]:
                    zbuf[idx] = z
                    o = idx * 3
                    rgb[o] = r
                    rgb[o + 1] = g
                    rgb[o + 2] = b


def render_dir(shot_dir, out_png, tile=240):
    idx_path = os.path.join(shot_dir, "mesh.idx")
    if not os.path.exists(idx_path):
        raise SystemExit(f"missing {idx_path}")
    tris = list(map(int, open(idx_path).read().split()))
    sheet_w, sheet_h = tile * 5, tile * 2
    sheet = bytearray([255] * (sheet_w * sheet_h * 3))
    for k in range(10):
        sp = os.path.join(shot_dir, f"shot{k}.txt")
        if not os.path.exists(sp):
            continue
        lines = open(sp).read().strip().split("\n")
        ox, oy, oz, yaw, hz = map(float, lines[0].split()[:5])
        coords = list(map(float, lines[1].split()))
        c, s = math.cos(yaw), math.sin(yaw)
        # Rotate into world-view space and compute auto scale for clean framing.
        n_v = len(coords) // 3
        tx = [0.0] * n_v
        ty = [0.0] * n_v
        tz = [0.0] * n_v
        minx = miny = 1e9
        maxx = maxy = -1e9
        for i in range(n_v):
            x, y, z = coords[i * 3], coords[i * 3 + 1], coords[i * 3 + 2]
            rx = x * c + z * s
            rz = -x * s + z * c
            tx[i] = rx
            ty[i] = y
            tz[i] = rz
            if rx < minx: minx = rx
            if rx > maxx: maxx = rx
            if y < miny: miny = y
            if y > maxy: maxy = y
        span = max(maxx - minx, maxy - miny, 0.5)
        cx = (minx + maxx) * 0.5
        cy = (miny + maxy) * 0.5
        scale = tile * 0.78 / span
        rgb = bytearray([248] * (tile * tile * 3))
        zbuf = [-1e9] * (tile * tile)
        half = tile * 0.5
        for t in range(0, len(tris), 3):
            a, b, d = tris[t], tris[t + 1], tris[t + 2]
            ax, ay, az = tx[a], ty[a], tz[a]
            bx, by, bz = tx[b], ty[b], tz[b]
            dx, dy, dz = tx[d], ty[d], tz[d]
            ux, uy, uz = bx - ax, by - ay, bz - az
            vx, vy, vz = dx - ax, dy - ay, dz - az
            nx = uy * vz - uz * vy
            ny = uz * vx - ux * vz
            nz = ux * vy - uy * vx
            nl = math.sqrt(nx * nx + ny * ny + nz * nz) + 1e-9
            shade = abs((nx * 0.3 + ny * 0.6 + nz * 0.74) / nl)
            g = int(75 + 165 * shade)
            col = (g, int(g * 0.62), int(g * 0.48))
            p0 = (half + (ax - cx) * scale, half - (ay - cy) * scale, az)
            p1 = (half + (bx - cx) * scale, half - (by - cy) * scale, bz)
            p2 = (half + (dx - cx) * scale, half - (dy - cy) * scale, dz)
            raster_tri(rgb, zbuf, tile, tile, p0, p1, p2, col)
        ox_px = (k % 5) * tile
        oy_px = (k // 5) * tile
        for y in range(tile):
            dst = ((oy_px + y) * sheet_w + ox_px) * 3
            src = y * tile * 3
            sheet[dst : dst + tile * 3] = rgb[src : src + tile * 3]
    os.makedirs(os.path.dirname(os.path.abspath(out_png)), exist_ok=True)
    write_png(out_png, sheet_w, sheet_h, sheet)
    print(f"wrote {out_png} ({sheet_w}x{sheet_h})")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit("usage: replay_render.py <shot_dir> <out_png>")
    render_dir(sys.argv[1], sys.argv[2])
