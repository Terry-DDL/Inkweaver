#!/usr/bin/env python3
"""Offline coloured shaded contact-sheet renderer for IW-58 r2 dumps (stdlib only, no numpy/PIL)."""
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


def render_r2(dump_dir, name, out_png, tile=260, cols=6):
    m_path = os.path.join(dump_dir, f"m_{name}.txt")
    p_path = os.path.join(dump_dir, f"p_{name}.txt")
    meshes = []
    for line in open(m_path):
        parts = line.split()
        col = int(parts[0])
        idx = list(map(int, parts[1:]))
        meshes.append((col, idx))
    rows_txt = [l for l in open(p_path).read().strip().split("\n") if l]
    rows = (len(rows_txt) + cols - 1) // cols
    sheet_w, sheet_h = cols * tile, rows * tile
    sheet = bytearray([255] * (sheet_w * sheet_h * 3))
    for k, line in enumerate(rows_txt):
        lab, tr, ps = line.split("|")
        ox, oy, oz, yaw, pit, rol, sc, hz = map(float, tr.split())
        c, s = math.cos(yaw), math.sin(yaw)
        rgb = bytearray([250] * (tile * tile * 3))
        zbuf = [-1e9] * (tile * tile)
        scale = 48.0 * (tile / 300.0)
        cx_px = tile * 0.5
        cy_px = tile * 0.78
        for (col_int, idx), p_str in zip(meshes, ps.split(";")):
            coords = list(map(float, p_str.split()))
            n_v = len(coords) // 3
            vx = [0.0] * n_v
            vy = [0.0] * n_v
            vz = [0.0] * n_v
            for i in range(n_v):
                px = coords[i * 3] * sc
                py = coords[i * 3 + 1] * sc
                pz = coords[i * 3 + 2] * sc
                vx[i] = px * c + pz * s + ox
                vy[i] = py + oy
                vz[i] = -px * s + pz * c + oz
            cr, cg, cb = (col_int >> 16) & 255, (col_int >> 8) & 255, col_int & 255
            for t in range(0, len(idx), 3):
                a, b, d = idx[t], idx[t + 1], idx[t + 2]
                ax, ay, az = vx[a], vy[a], vz[a]
                bx, by, bz = vx[b], vy[b], vz[b]
                dx, dy, dz = vx[d], vy[d], vz[d]
                ux, uy, uz = bx - ax, by - ay, bz - az
                wx, wy, wz = dx - ax, dy - ay, dz - az
                nx = uy * wz - uz * wy
                ny = uz * wx - ux * wz
                nz = ux * wy - uy * wx
                nl = math.sqrt(nx * nx + ny * ny + nz * nz) + 1e-9
                sh = 0.45 + 0.55 * abs((nx * 0.3 + ny * 0.6 + nz * 0.74) / nl)
                col = (min(255, int(cr * sh)), min(255, int(cg * sh)), min(255, int(cb * sh)))
                raster_tri(
                    rgb, zbuf, tile, tile,
                    (cx_px + ax * scale, cy_px - ay * scale, az),
                    (cx_px + bx * scale, cy_px - by * scale, bz),
                    (cx_px + dx * scale, cy_px - dy * scale, dz),
                    col,
                )
        px0 = (k % cols) * tile
        py0 = (k // cols) * tile
        for y in range(tile):
            dst = ((py0 + y) * sheet_w + px0) * 3
            src = y * tile * 3
            sheet[dst : dst + tile * 3] = rgb[src : src + tile * 3]
    os.makedirs(os.path.dirname(os.path.abspath(out_png)), exist_ok=True)
    write_png(out_png, sheet_w, sheet_h, sheet)
    print(f"wrote {out_png} ({sheet_w}x{sheet_h}, {len(rows_txt)} frames)")


if __name__ == "__main__":
    if len(sys.argv) != 4:
        raise SystemExit("usage: replay_render.py <dump_dir> <name> <out_png>")
    render_r2(sys.argv[1], sys.argv[2], sys.argv[3])
