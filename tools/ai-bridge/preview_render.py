#!/usr/bin/env python3
"""Offline 3-view (front, side, three-quarters) preview renderer for Inkweaver design JSONs (IW-65).

Pure Python stdlib (no numpy/PIL). Reuses the PNG encoder and painter's/Z-buffer software rasterizer
pattern from tools/replay_render.py so the AI bridge can render a design's first answer in <0.4 s
before sending the visual critique pass.
"""
import json
import math
import struct
import sys
import zlib
from pathlib import Path

PALETTE = {
    "ink": 0x1B1714,
    "ivory": 0xE9DFC6,
    "gold": 0xB98A35,
    "red": 0xA8341F,
    "blue": 0x2B5F8C,
    "green": 0x2F7F63,
    "white": 0xF2EEE2,
}
BG_RGB = (236, 229, 212)
LIGHT_DIR = (0.36, 0.72, 0.59)


def parse_color(val, default=0x7A4A30):
    if isinstance(val, int):
        return val & 0xFFFFFF
    if isinstance(val, str):
        s = val.strip().lower()
        if s in PALETTE:
            return PALETTE[s]
        if s.startswith("#") and len(s) == 7:
            try:
                return int(s[1:], 16)
            except ValueError:
                return default
    return default


def hex_to_rgb(c):
    return ((c >> 16) & 255, (c >> 8) & 255, c & 255)


def write_png_bytes(width, height, rgb):
    raw = bytearray()
    row_bytes = width * 3
    for y in range(height):
        raw.append(0)
        start = y * row_bytes
        raw.extend(rgb[start : start + row_bytes])

    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(bytes(raw), 6)) + chunk(b"IEND", b"")


def _norm3(x, y, z):
    l = math.sqrt(x * x + y * y + z * z)
    return (x / l, y / l, z / l) if l > 1e-6 else (0.0, 1.0, 0.0)


def _cross(a, b):
    return (a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])


def _basis(axis):
    tx, ty, tz = _norm3(*axis)
    ref = (0.0, 1.0, 0.0) if abs(ty) < 0.85 else (1.0, 0.0, 0.0)
    ux, uy, uz = _norm3(*_cross(ref, (tx, ty, tz)))
    vx, vy, vz = _cross((tx, ty, tz), (ux, uy, uz))
    return (tx, ty, tz), (ux, uy, uz), (vx, vy, vz)


def _add_ellipsoid(tris, cx, cy, cz, rx, ry, rz, rgb, seg_u=10, seg_v=7):
    rings = []
    for iv in range(seg_v + 1):
        th = math.pi * iv / seg_v
        st, ct = math.sin(th), math.cos(th)
        ring = []
        for iu in range(seg_u):
            ph = 2.0 * math.pi * iu / seg_u
            ring.append((cx + rx * st * math.cos(ph), cy + ry * ct, cz + rz * st * math.sin(ph)))
        rings.append(ring)
    for iv in range(seg_v):
        r0, r1 = rings[iv], rings[iv + 1]
        for iu in range(seg_u):
            iu2 = (iu + 1) % seg_u
            if iv > 0:
                tris.append((r0[iu], r1[iu], r1[iu2], rgb))
            if iv < seg_v - 1:
                tris.append((r0[iu], r1[iu2], r0[iu2], rgb))


def _add_capsule(tris, a, ra, b, rb, rgb, sides=8):
    ax, ay, az = a
    bx, by, bz = b
    dx, dy, dz = bx - ax, by - ay, bz - az
    if dx * dx + dy * dy + dz * dz < 1e-6:
        _add_ellipsoid(tris, ax, ay, az, ra, ra, ra, rgb, seg_u=sides, seg_v=5)
        return
    t, u, v = _basis((dx, dy, dz))
    r0, r1 = [], []
    for s in range(sides):
        ph = 2.0 * math.pi * s / sides
        cp, sp = math.cos(ph), math.sin(ph)
        nx = u[0] * cp + v[0] * sp
        ny = u[1] * cp + v[1] * sp
        nz = u[2] * cp + v[2] * sp
        r0.append((ax + nx * ra, ay + ny * ra, az + nz * ra))
        r1.append((bx + nx * rb, by + ny * rb, bz + nz * rb))
    ca = (ax - t[0] * ra * 0.7, ay - t[1] * ra * 0.7, az - t[2] * ra * 0.7)
    cb = (bx + t[0] * rb * 0.7, by + t[1] * rb * 0.7, bz + t[2] * rb * 0.7)
    for s in range(sides):
        s2 = (s + 1) % sides
        tris.append((r0[s], r1[s], r1[s2], rgb))
        tris.append((r0[s], r1[s2], r0[s2], rgb))
        tris.append((ca, r0[s2], r0[s], rgb))
        tris.append((cb, r1[s], r1[s2], rgb))


def _add_box(tris, c, h, yaw_deg, tx, tz, sx, sz, rgb):
    cx, cy, cz = c
    hx, hy, hz = h
    rad = math.radians(yaw_deg)
    co, si = math.cos(rad), math.sin(rad)

    def pt(lx, ly, lz):
        return (cx + lx * co + lz * si, cy + ly, cz - lx * si + lz * co)

    thx, thz = hx * (1.0 - tx), hz * (1.0 - tz)
    b0 = pt(-hx, -hy, -hz)
    b1 = pt(hx, -hy, -hz)
    b2 = pt(hx, -hy, hz)
    b3 = pt(-hx, -hy, hz)
    t0 = pt(sx - thx, hy, sz - thz)
    t1 = pt(sx + thx, hy, sz - thz)
    t2 = pt(sx + thx, hy, sz + thz)
    t3 = pt(sx - thx, hy, sz + thz)
    quads = (
        (b0, b3, b2, b1),
        (t0, t1, t2, t3),
        (b0, b1, t1, t0),
        (b1, b2, t2, t1),
        (b2, b3, t3, t2),
        (b3, b0, t0, t3),
    )
    for a, b, d, e in quads:
        tris.append((a, b, d, rgb))
        tris.append((a, d, e, rgb))


def _add_fan(tris, root, tips, width, web, rgb):
    rx, ry, rz = root
    for tip in tips:
        tx, ty, tz = tip
        dx, dy, dz = tx - rx, ty - ry, tz - rz
        if dx * dx + dy * dy + dz * dz < 1e-6:
            continue
        _, u, _ = _basis((dx, dy, dz))
        hw = width * 0.45
        mx, my, mz = (rx + tx) * 0.5, (ry + ty) * 0.5, (rz + tz) * 0.5
        p1 = (mx + u[0] * hw, my + u[1] * hw, mz + u[2] * hw)
        p2 = (mx - u[0] * hw, my - u[1] * hw, mz - u[2] * hw)
        tris.append((root, p1, tip, rgb))
        tris.append((root, tip, p2, rgb))
    if web and float(web) > 0.01 and len(tips) >= 2:
        for i in range(len(tips) - 1):
            tris.append((root, tips[i], tips[i + 1], rgb))


def _add_curl(tris, c, radius, yaw_deg, roll_deg, rgb):
    cx, cy, cz = c
    cyw, syw = math.cos(math.radians(yaw_deg)), math.sin(math.radians(yaw_deg))
    cr, sr = math.cos(math.radians(roll_deg)), math.sin(math.radians(roll_deg))
    pts = []
    for i in range(11):
        u = i / 10.0
        r = radius * (1.0 - 0.8 * u)
        px, py, pz = math.cos(u * 10.5) * r, math.sin(u * 10.5) * r, u * radius * 0.2
        x = px * cr - py * sr
        pts.append((cx + x * cyw + pz * syw, cy + px * sr + py * cr, cz - x * syw + pz * cyw))
    tr = max(0.015, radius * 0.16)
    for i in range(len(pts) - 1):
        _add_capsule(tris, pts[i], tr, pts[i + 1], tr * 0.9, rgb, sides=5)


def front_angle(design):
    """Estimates the front viewing angle (radians in XZ) matching BodyFront.angle."""
    lx, lz, count = 0.0, 0.0, 0
    for d in design.get("details") or ():
        if d.get("k") == "eye":
            look = d.get("d") or (0, 0, 1)
            m = bool(d.get("m"))
            lx += float(look[0]) * (2 if m else 1)
            if not m:
                lz += float(look[2])
            count += 2 if m else 1
    if count > 0 and (lx * lx + lz * lz) > 1e-4:
        return math.atan2(lz, lx)
    return math.pi * 0.5


def build_triangles(design):
    """Builds a lightweight shaded triangle list from a parsed design dict."""
    skin = design.get("skin") or {}
    body_rgb = hex_to_rgb(parse_color(skin.get("tint"), 0x7A4A30))
    accent_rgb = hex_to_rgb(parse_color(skin.get("accent"), 0xD8A83C))
    tris = []

    def mirror_signs(entry):
        return (1.0, -1.0) if entry.get("m") else (1.0,)

    for p in design.get("parts") or ():
        k = p.get("k")
        if k == "cut":
            continue
        for s in mirror_signs(p):
            if k == "ball":
                c = p.get("c") or (0, 1, 0)
                sz = p.get("s") or (0.3, 0.3, 0.3)
                _add_ellipsoid(tris, float(c[0]), float(c[1]), float(c[2]) * s,
                               max(0.02, float(sz[0])), max(0.02, float(sz[1])), max(0.02, float(sz[2])), body_rgb)
            elif k == "limb":
                nodes = p.get("p") or ()
                if len(nodes) == 1:
                    n0 = nodes[0]
                    r = max(0.02, float(n0[3]))
                    _add_ellipsoid(tris, float(n0[0]), float(n0[1]), float(n0[2]) * s, r, r, r, body_rgb, 8, 5)
                for i in range(len(nodes) - 1):
                    a, b = nodes[i], nodes[i + 1]
                    _add_capsule(
                        tris,
                        (float(a[0]), float(a[1]), float(a[2]) * s), max(0.02, float(a[3])),
                        (float(b[0]), float(b[1]), float(b[2]) * s), max(0.02, float(b[3])),
                        body_rgb,
                    )
            elif k == "box":
                c = p.get("c") or (0, 1, 0)
                h = p.get("s") or (0.3, 0.3, 0.3)
                _add_box(
                    tris,
                    (float(c[0]), float(c[1]), float(c[2]) * s),
                    (max(0.02, float(h[0])), max(0.02, float(h[1])), max(0.02, float(h[2]))),
                    float(p.get("yaw") or 0) * s,
                    float(p.get("tx") or 0), float(p.get("tz") or 0),
                    float(p.get("sx") or 0), float(p.get("sz") or 0) * s,
                    body_rgb,
                )

    for d in design.get("details") or ():
        k = d.get("k")
        rgb = hex_to_rgb(parse_color(d.get("color"), parse_color(skin.get("accent"), 0xB98A35)))
        for s in mirror_signs(d):
            if k == "eye":
                c = d.get("c") or (0, 1, 0)
                r = max(0.02, float(d.get("r") or 0.08) * 1.4)
                look = d.get("d") or (0, 0, 1)
                lx, ly, lz = _norm3(float(look[0]), float(look[1]), float(look[2]) * s)
                cx, cy, cz = float(c[0]), float(c[1]), float(c[2]) * s
                _add_ellipsoid(tris, cx, cy, cz, r, r, r, rgb, 8, 6)
                _add_ellipsoid(tris, cx + lx * r * 0.72, cy + ly * r * 0.72, cz + lz * r * 0.72,
                               r * 0.42, r * 0.42, r * 0.42, (20, 18, 22), 6, 4)
            elif k == "orb":
                c = d.get("c") or (0, 1, 0)
                r = max(0.02, float(d.get("r") or 0.06))
                _add_ellipsoid(tris, float(c[0]), float(c[1]), float(c[2]) * s, r, r, r, rgb, 7, 5)
            elif k == "spike":
                a = d.get("a") or (0, 1, 0)
                e = d.get("e") or (0, 1.2, 0)
                r = max(0.015, float(d.get("r") or 0.04))
                _add_capsule(tris, (float(a[0]), float(a[1]), float(a[2]) * s), r,
                             (float(e[0]), float(e[1]), float(e[2]) * s), r * 0.15, rgb, sides=5)
            elif k == "line":
                pts = d.get("p") or ()
                r = max(0.015, float(d.get("r") or 0.03))
                for i in range(len(pts) - 1):
                    a, b = pts[i], pts[i + 1]
                    _add_capsule(tris, (float(a[0]), float(a[1]), float(a[2]) * s), r,
                                 (float(b[0]), float(b[1]), float(b[2]) * s), r * 0.85, rgb, sides=5)
            elif k == "fan":
                o = d.get("o") or (0, 1, 0)
                tips = [(float(t[0]), float(t[1]), float(t[2]) * s) for t in (d.get("tips") or ())]
                _add_fan(tris, (float(o[0]), float(o[1]), float(o[2]) * s), tips,
                         float(d.get("w") or 0.16), d.get("web") or 0, rgb)
            elif k == "curl":
                c = d.get("c") or (0, 1, 0)
                _add_curl(tris, (float(c[0]), float(c[1]), float(c[2]) * s),
                          float(d.get("r") or 0.15), float(d.get("yaw") or 0) * s, float(d.get("roll") or 0) * s,
                          rgb if rgb else accent_rgb)
    return tris


def _render_view_rgb(tris, fa, yaw_deg, pitch_deg, w, h):
    rgb = bytearray(BG_RGB * (w * h))
    if not tris:
        return rgb
    min_x = min_y = min_z = 1e9
    max_x = max_y = max_z = -1e9
    for a, b, c, _ in tris:
        for p in (a, b, c):
            if p[0] < min_x: min_x = p[0]
            if p[0] > max_x: max_x = p[0]
            if p[1] < min_y: min_y = p[1]
            if p[1] > max_y: max_y = p[1]
            if p[2] < min_z: min_z = p[2]
            if p[2] > max_z: max_z = p[2]
    cx, cy, cz = (min_x + max_x) * 0.5, (min_y + max_y) * 0.5, (min_z + max_z) * 0.5
    radius = max(0.35, math.sqrt((max_x - min_x) ** 2 + (max_y - min_y) ** 2 + (max_z - min_z) ** 2) * 0.5)

    ang = fa + math.radians(yaw_deg)
    elev = math.radians(pitch_deg)
    dist = radius * 2.85
    cam_x = cx + math.cos(ang) * math.cos(elev) * dist
    cam_y = cy + math.sin(elev) * dist
    cam_z = cz + math.sin(ang) * math.cos(elev) * dist

    fx, fy, fz = _norm3(cx - cam_x, cy - cam_y, cz - cam_z)
    rx, ry, rz = _norm3(-fz, 0.0, fx)
    ux, uy, uz = _cross((rx, ry, rz), (fx, fy, fz))
    focal = w * 1.22
    hw, hh = w * 0.5, h * 0.5
    zbuf = [1e9] * (w * h)
    lx, ly, lz = LIGHT_DIR

    def proj(p):
        dx, dy, dz = p[0] - cam_x, p[1] - cam_y, p[2] - cam_z
        vz = dx * fx + dy * fy + dz * fz
        if vz <= 0.05:
            return None
        inv = focal / vz
        return (hw + (dx * rx + dy * ry + dz * rz) * inv, hh - (dx * ux + dy * uy + dz * uz) * inv, vz)

    for a, b, c, col in tris:
        p0, p1, p2 = proj(a), proj(b), proj(c)
        if not (p0 and p1 and p2):
            continue
        x0, y0, z0 = p0
        x1, y1, z1 = p1
        x2, y2, z2 = p2
        area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
        if abs(area) < 1e-4:
            continue
        ex1, ey1, ez1 = b[0] - a[0], b[1] - a[1], b[2] - a[2]
        ex2, ey2, ez2 = c[0] - a[0], c[1] - a[1], c[2] - a[2]
        nx, ny, nz = _norm3(ey1 * ez2 - ez1 * ey2, ez1 * ex2 - ex1 * ez2, ex1 * ey2 - ey1 * ex2)
        ndotl = abs(nx * lx + ny * ly + nz * lz)
        shade = 0.44 + 0.62 * ndotl
        r = min(255, int(col[0] * shade))
        g = min(255, int(col[1] * shade))
        bl = min(255, int(col[2] * shade))
        inv = 1.0 / area
        minx = max(0, int(math.floor(min(x0, x1, x2))))
        maxx = min(w - 1, int(math.ceil(max(x0, x1, x2))))
        miny = max(0, int(math.floor(min(y0, y1, y2))))
        maxy = min(h - 1, int(math.ceil(max(y0, y1, y2))))
        for py in range(miny, maxy + 1):
            cyf = py + 0.5
            row = py * w
            for px in range(minx, maxx + 1):
                cxf = px + 0.5
                w0 = ((x1 - cxf) * (y2 - cyf) - (y1 - cyf) * (x2 - cxf)) * inv
                w1 = ((x2 - cxf) * (y0 - cyf) - (y2 - cyf) * (x0 - cxf)) * inv
                if w0 >= 0.0 and w1 >= 0.0 and (w0 + w1) <= 1.0:
                    z = w0 * z0 + w1 * z1 + (1.0 - w0 - w1) * z2
                    cell = row + px
                    if z < zbuf[cell]:
                        zbuf[cell] = z
                        o = cell * 3
                        rgb[o], rgb[o + 1], rgb[o + 2] = r, g, bl
    return rgb


def render_three_views(design, tile=280):
    """Renders (front, side, three_quarters) PNG byte strings for one parsed design dict."""
    tris = build_triangles(design)
    fa = front_angle(design)
    views = (
        (0.0, 8.0),    # front
        (90.0, 8.0),   # side
        (38.0, 14.0),  # three-quarters
    )
    return tuple(write_png_bytes(tile, tile, _render_view_rgb(tris, fa, y, p, tile, tile)) for y, p in views)


def render_contact_sheet(design, tile=280, gap=6):
    """Renders front | side | three-quarters into one compact side-by-side PNG byte string."""
    tris = build_triangles(design)
    fa = front_angle(design)
    panels = [
        _render_view_rgb(tris, fa, 0.0, 8.0, tile, tile),
        _render_view_rgb(tris, fa, 90.0, 8.0, tile, tile),
        _render_view_rgb(tris, fa, 38.0, 14.0, tile, tile),
    ]
    total_w = tile * 3 + gap * 2
    out = bytearray([195] * (total_w * tile * 3))
    for y in range(tile):
        for idx, panel in enumerate(panels):
            src = y * tile * 3
            dst = (y * total_w + idx * (tile + gap)) * 3
            out[dst : dst + tile * 3] = panel[src : src + tile * 3]
    return write_png_bytes(total_w, tile, out)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit("usage: preview_render.py <design.json> <out.png>")
    design_data = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
    png_bytes = render_contact_sheet(design_data)
    Path(sys.argv[2]).parent.mkdir(parents=True, exist_ok=True)
    Path(sys.argv[2]).write_bytes(png_bytes)
    print("wrote %s (%d bytes)" % (sys.argv[2], len(png_bytes)))
