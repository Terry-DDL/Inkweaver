#!/usr/bin/env python3
"""Film strip of a walk dumped by WalkLawsTest (INKWEAVER_FILM=dir): side view above, top view below.

usage: walk_strip.py walk.txt out.png [start|middle|stop|seconds] [pictures] [strides]
       walk_strip.py sheet out.png walk.txt walk.txt ...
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


class Strip:
    """One walk, and how to draw its pictures: [w] wide, side view above, top view below."""

    def __init__(self, path, where, pictures, strides, w, room=1.0):
        self.name, self.n, self.trunk, self.leg, self.chains, self.t, self.planted, self.p = read(path)
        n, p, leg = self.n, self.p, self.leg
        self.where, self.w = where, w
        self.a, self.b = a, b = window(where, self.t, self.planted, strides)
        self.frames = np.linspace(a, b, pictures).astype(int)
        spine = p[:, n * 3:n * 3 + self.trunk]
        self.spine, self.ahead = spine, spine[:, -1] - spine[:, 0]
        self.middle = p[:, 0:n * 3:3].mean(1)
        f0 = self.ahead[a] * [1, 0, 1]
        if np.hypot(f0[0], f0[2]) < 0.2 * leg:
            f0 = (p[:, -n] - p[:, 2])[a] * [1, 0, 1]
        self.f0 = f0 = f0 / np.linalg.norm(f0)
        self.side = np.array([-f0[2], 0, f0[0]])
        here = p[a:b + 1] - self.middle[a:b + 1, None]
        self.reach = max(np.abs(here @ f0).max(), 0.9 * leg) * 1.1 * room
        self.scale = w / (2 * self.reach)
        self.high = int(p[a:b + 1, :, 1].max() * 1.08 * self.scale) + 26
        self.deep = int(2 * max(np.abs(here @ self.side).max(), 0.5 * leg) * self.scale * 1.15) + 10

    def draw(self, d, k, ox, oy, top=True):
        i, w, n, p, leg, scale = self.frames[k], self.w, self.n, self.p, self.leg, self.scale
        f0, side, mid = self.f0, self.side, self.middle[i]
        hs, ht = self.high, self.deep if top else 0
        cx, cz = mid @ f0, mid @ side

        def S(q):
            return ox + w / 2 + (q @ f0 - cx) * scale, oy + hs - 14 - q[1] * scale

        def T(q):
            return ox + w / 2 + (q @ f0 - cx) * scale, oy + hs + ht / 2 + (q @ side - cz) * scale

        d.rectangle([ox, oy, ox + w - 1, oy + hs + ht], outline=(225, 225, 225))
        d.line([ox, oy + hs - 14, ox + w - 1, oy + hs - 14], fill=(90, 90, 90))
        for m in range(int(np.ceil((cx - self.reach) / (0.5 * leg))), int((cx + self.reach) / (0.5 * leg)) + 1):
            tx = ox + w / 2 + (m * 0.5 * leg - cx) * scale
            d.line([tx, oy + hs - 14, tx, oy + hs - 9], fill=(90, 90, 90))
            if m % 4 == 0:
                d.text((tx - 5, oy + hs - 11), str(m // 2), fill=(90, 90, 90))
        across = np.cross(self.ahead[i], [0, 1, 0])
        if np.hypot(self.ahead[i][0], self.ahead[i][2]) < 0.2 * leg:
            across = side
        for view in (S, T) if top else (S,):
            def line(qs, color, width):
                d.line([view(q) for q in qs], fill=color, width=width)
            for j in sorted(range(n), key=lambda j: p[i, j * 3] @ side):
                hip, knee, ankle = p[i, j * 3:j * 3 + 3]
                color = NEAR if (p[i, j * 3] - mid) @ across >= -1e-6 else FAR
                # The last footprints.
                since = slice(max(0, i - 400), i + 1)
                past = p[since, j * 3 + 2][self.planted[since, j]]
                for q in np.unique(np.round(past / leg, 2), axis=0) * leg:
                    x, y = view(q * [1, 0, 1])
                    if ox < x < ox + w - 4:
                        d.ellipse([x - 3, y - 2, x + 3, y + 2], outline=tuple((np.array(color) + 255) // 2))
                line([hip, knee, ankle, p[i, len(p[i]) - n + j]], color, 3)
                x, y = view(ankle)
                if self.planted[i, j]:
                    d.ellipse([x - 4, y - 4, x + 4, y + 4], fill=color)
                else:
                    d.ellipse([x - 3, y - 3, x + 3, y + 3], outline=color)
            line(list(self.spine[i]) + [p[i, n * 3 + self.trunk]], (30, 30, 30), 5)
            x, y = view(p[i, n * 3 + self.trunk])
            d.ellipse([x - 7, y - 7, x + 7, y + 7], fill=(30, 30, 30))
            at = n * 3 + self.trunk + 1
            for c in self.chains:
                line(p[i, at:at + 2 * c], (110, 110, 110), 2)
                at += 2 * c
        d.text((ox + 4, oy + 3), f"{self.t[i] - self.t[self.a]:.2f}", fill=(120, 120, 120))


def one(path, out, where="middle", pictures=16, strides=2, w=230, cols=8):
    s = Strip(path, where, int(pictures), int(strides), w)
    row = s.high + s.deep + 8
    img = Image.new("RGB", (cols * w, 24 + -(-len(s.frames) // cols) * row), "white")
    d = ImageDraw.Draw(img)
    d.text((6, 6), f"{s.name}   {where}   {s.t[s.a]:.2f} s to {s.t[s.b]:.2f} s", fill=(0, 0, 0))
    for k in range(len(s.frames)):
        s.draw(d, k, (k % cols) * w, 24 + (k // cols) * row)
    img.save(out)


def sheet(out, paths, w=190, pictures=9):
    """Several beings, one row each, over one stride, from the side."""
    strips = [Strip(path, "middle", pictures, 1, w) for path in paths]
    img = Image.new("RGB", (pictures * w, sum(s.high + 22 for s in strips)), "white")
    d = ImageDraw.Draw(img)
    oy = 0
    for s in strips:
        d.text((6, oy + 4), s.name, fill=(0, 0, 0))
        for k in range(pictures):
            s.draw(d, k, k * w, oy + 18, top=False)
        oy += s.high + 22
    img.save(out)


if __name__ == "__main__":
    if sys.argv[1] == "sheet":
        sheet(sys.argv[2], sys.argv[3:])
    else:
        one(*sys.argv[1:])
