#!/usr/bin/env python3
"""Film strip of a walk dumped by WalkLawsTest (INKWEAVER_FILM=dir): side view above, top view below.

usage: walk_strip.py walk.txt out.png [start|middle|stop|seconds] [pictures] [strides]
Ticks on the ground stand still in the world. A filled foot is planted; rings are the last footprints.
"""
import sys
import numpy as np
from PIL import Image, ImageDraw

NEAR, FAR = (200, 70, 40), (120, 150, 190)


def read(path):
    with open(path) as f:
        name = f.readline().strip()
        legs, trunk, leg = f.readline().split()
        chains = [int(v) for v in f.readline().split()]
        rows = [line.split() for line in f]
    t = np.array([float(r[0]) for r in rows])
    planted = np.array([[c == "1" for c in r[2]] for r in rows])
    points = np.array([[float(v) for v in r[3:]] for r in rows]).reshape(len(rows), -1, 3)
    return name, int(legs), int(trunk), float(leg), chains, t, planted, points


def window(where, t, planted, strides):
    """From one lift of the foot that steps most to its lift some strides later."""
    foot = int(np.argmax((planted[:-1] & ~planted[1:]).sum(0)))
    lifts = np.where(planted[:-1, foot] & ~planted[1:, foot])[0]
    any_lift = np.where((planted[:-1] & ~planted[1:]).any(1))[0]
    if len(lifts) < strides + 1:
        return (any_lift[0], any_lift[-1] + 20) if len(any_lift) else (0, len(t) - 1)
    span = lifts[len(lifts) // 2]
    if where == "start":
        first = max(0, any_lift[0] - 12)
        return first, lifts[strides]
    if where == "stop":
        return lifts[-strides - 1], min(len(t) - 1, np.where((~planted).any(1))[0][-1] + 25)
    if where != "middle":
        span = lifts[lifts >= np.searchsorted(t, float(where))][0]
    k = min(int(np.searchsorted(lifts, span)), len(lifts) - 1 - strides)
    return lifts[k], lifts[k + strides]


def main():
    path, out = sys.argv[1:3]
    where = sys.argv[3] if len(sys.argv) > 3 else "middle"
    pictures = int(sys.argv[4]) if len(sys.argv) > 4 else 16
    strides = int(sys.argv[5]) if len(sys.argv) > 5 else 2
    name, n, trunk, leg, chains, t, planted, p = read(path)
    a, b = window(where, t, planted, strides)
    frames = np.linspace(a, b, pictures).astype(int)
    spine = p[:, n * 3:n * 3 + trunk]
    ahead = spine[:, -1] - spine[:, 0]
    middle = p[:, 0:n * 3:3].mean(1)
    f0 = ahead[frames[0]] * [1, 0, 1]
    if np.hypot(f0[0], f0[2]) < 0.2 * leg:
        f0 = (p[:, -n] - p[:, 2])[frames[0]] * [1, 0, 1]
    f0 = f0 / np.linalg.norm(f0)
    side = np.array([-f0[2], 0, f0[0]])
    here = p[a:b + 1] - middle[a:b + 1, None]
    reach = max(np.abs(here @ f0).max(), 0.9 * leg) * 1.1
    top = p[a:b + 1, :, 1].max() * 1.08
    w = 230
    scale = w / (2 * reach)
    hs, ht = int(top * scale) + 26, int(2 * max(np.abs(here @ side).max(), 0.5 * leg) * scale * 1.15) + 10
    cols = 8
    img = Image.new("RGB", (cols * w, 24 + -(-pictures // cols) * (hs + ht + 8)), "white")
    d = ImageDraw.Draw(img)
    d.text((6, 6), f"{name}   {where}   {t[a]:.2f} s to {t[b]:.2f} s", fill=(0, 0, 0))
    for k, i in enumerate(frames):
        ox, oy = (k % cols) * w, 24 + (k // cols) * (hs + ht + 8)
        cx, cz = middle[i] @ f0, middle[i] @ side

        def S(q):
            return ox + w / 2 + (q @ f0 - cx) * scale, oy + hs - 14 - q[1] * scale

        def T(q):
            return ox + w / 2 + (q @ f0 - cx) * scale, oy + hs + ht / 2 + (q @ side - cz) * scale

        d.rectangle([ox, oy, ox + w - 1, oy + hs + ht], outline=(225, 225, 225))
        d.line([S(middle[i] * [1, 0, 1] - f0 * reach), S(middle[i] * [1, 0, 1] + f0 * reach)], fill=(90, 90, 90))
        for m in range(int(np.ceil((cx - reach) / (0.5 * leg))), int((cx + reach) / (0.5 * leg)) + 1):
            tx = ox + w / 2 + (m * 0.5 * leg - cx) * scale
            d.line([tx, oy + hs - 14, tx, oy + hs - 9], fill=(90, 90, 90))
            if m % 4 == 0:
                d.text((tx - 5, oy + hs - 11), str(m // 2), fill=(90, 90, 90))
        for view in (S, T):
            def line(qs, color, width):
                d.line([view(q) for q in qs], fill=color, width=width)
            order = sorted(range(n), key=lambda j: p[i, j * 3 + 2] @ side - cz)
            body = False
            for j in order:
                hip, knee, ankle = p[i, j * 3:j * 3 + 3]
                near = (p[i, j * 3] - middle[i]) @ (np.cross(ahead[i], [0, 1, 0]) if np.hypot(ahead[i][0], ahead[i][2]) > .2 * leg else side) >= -1e-6
                color = NEAR if near else FAR
                # The ghost of the last footprints.
                past = p[max(0, i - 400):i + 1, j * 3 + 2][planted[max(0, i - 400):i + 1, j]]
                for q in np.unique(np.round(past, 3), axis=0):
                    x, y = view(q * [1, 0, 1])
                    if ox < x < ox + w - 4:
                        d.ellipse([x - 3, y - 2, x + 3, y + 2], outline=tuple((np.array(color) + 255) // 2))
                line([hip, knee, ankle, p[i, len(p[i]) - n + j]], color, 3)
                x, y = view(ankle)
                if planted[i, j]:
                    d.ellipse([x - 4, y - 4, x + 4, y + 4], fill=color)
                else:
                    d.ellipse([x - 3, y - 3, x + 3, y + 3], outline=color)
            line(list(spine[i]) + [p[i, n * 3 + trunk]], (30, 30, 30), 5)
            x, y = view(p[i, n * 3 + trunk])
            d.ellipse([x - 7, y - 7, x + 7, y + 7], fill=(30, 30, 30))
            at = n * 3 + trunk + 1
            for c in chains:
                line(p[i, at:at + 2 * c], (110, 110, 110), 2)
                at += 2 * c
        d.text((ox + 4, oy + 3), f"{t[i] - t[a]:.2f}", fill=(120, 120, 120))
    img.save(out)


if __name__ == "__main__":
    main()
