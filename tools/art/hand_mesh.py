#!/usr/bin/env python3
"""Turn the WebXR generic hand models (right.glb, left.glb) into the app's small hand file.

Usage: hand_mesh.py right.glb left.glb pico/app/src/main/resources/hand/hands.bin

Standard library only. The surface is welded, closed at the wrist and reduced so that the three layers the
app draws (depth, colour, outline) stay under 6,000 triangles. Joints are renumbered to PICO's 26 (0 is the palm).
"""
import json
import math
import struct
import sys

TRIANGLES = 1980
NAMES = ["wrist"] + [f"thumb-{p}" for p in ("metacarpal", "phalanx-proximal", "phalanx-distal", "tip")] + [
    f"{f}-finger-{p}" for f in ("index", "middle", "ring", "pinky")
    for p in ("metacarpal", "phalanx-proximal", "phalanx-intermediate", "phalanx-distal", "tip")]
TIPS = [5, 10, 15, 20, 25]


def add(a, b): return [a[0] + b[0], a[1] + b[1], a[2] + b[2]]
def sub(a, b): return [a[0] - b[0], a[1] - b[1], a[2] - b[2]]
def mul(a, s): return [a[0] * s, a[1] * s, a[2] * s]
def dot(a, b): return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
def cross(a, b): return [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
def length(a): return math.sqrt(dot(a, a))
def unit(a): return mul(a, 1 / (length(a) or 1))


def read(path):
    data = open(path, "rb").read()
    size = struct.unpack("<I", data[12:16])[0]
    gltf = json.loads(data[20:20 + size])
    blob = data[20 + size + 8:]

    def accessor(index):
        a = gltf["accessors"][index]
        view = gltf["bufferViews"][a["bufferView"]]
        code = {5126: "f", 5123: "H", 5121: "B", 5125: "I"}[a["componentType"]]
        count = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4, "MAT4": 16}[a["type"]]
        form = "<" + code * count
        step = view.get("byteStride") or struct.calcsize(form)
        start = view.get("byteOffset", 0) + a.get("byteOffset", 0)
        return [struct.unpack_from(form, blob, start + i * step) for i in range(a["count"])]

    primitive = gltf["meshes"][0]["primitives"][0]
    attributes = primitive["attributes"]
    skin = gltf["skins"][0]
    order = [gltf["nodes"][j]["name"] for j in skin["joints"]]
    pico = [1 + NAMES.index(name) for name in order]

    # The inverse bind matrices are column major and rigid: joint = -R^T t, its axes are the rows of R.
    joints = [[0, 0, 0] for _ in range(26)]
    axes = [[[1, 0, 0], [0, 1, 0], [0, 0, 1]] for _ in range(26)]
    for k, m in enumerate(accessor(skin["inverseBindMatrices"])):
        columns = [unit(list(m[c * 4:c * 4 + 3])) for c in range(3)]
        t = m[12:15]
        rows = [[columns[c][r] for c in range(3)] for r in range(3)]
        joints[pico[k]] = [-sum(m[r * 4 + i] * t[i] for i in range(3)) for r in range(3)]
        axes[pico[k]] = rows
    joints[0] = mul(add(joints[1], joints[12]), 0.5)

    positions, weights, seen, remap = [], [], {}, []
    raw = zip(accessor(attributes["POSITION"]), accessor(attributes["JOINTS_0"]), accessor(attributes["WEIGHTS_0"]))
    for p, j, w in raw:
        key = tuple(round(c, 5) for c in p)
        if key not in seen:
            seen[key] = len(positions)
            positions.append(list(p))
            total = sum(w) or 1
            weights.append({})
            for bone, value in zip(j, w):
                if value > 0:
                    weights[-1][pico[bone]] = weights[-1].get(pico[bone], 0) + value / total
        remap.append(seen[key])
    flat = [remap[i[0]] for i in accessor(primitive["indices"])]
    faces = [flat[i:i + 3] for i in range(0, len(flat), 3)]
    return positions, weights, [f for f in faces if len(set(f)) == 3], joints, axes


def close_holes(positions, weights, faces):
    edges = {(f[i], f[(i + 1) % 3]) for f in faces for i in range(3)}
    onward = {a: b for a, b in edges if (b, a) not in edges}
    while onward:
        loop = [next(iter(onward))]
        while onward[loop[-1]] != loop[0]:
            loop.append(onward[loop[-1]])
        for a in loop:
            del onward[a]
        middle = len(positions)
        positions.append(mul([sum(positions[i][k] for i in loop) for k in range(3)], 1 / len(loop)))
        blend = {}
        for i in loop:
            for bone, value in weights[i].items():
                blend[bone] = blend.get(bone, 0) + value / len(loop)
        weights.append(blend)
        faces.extend([loop[(k + 1) % len(loop)], loop[k], middle] for k in range(len(loop)))


def reduce(positions, faces, target):
    """Collapses the edges that show least, never one that would pinch or fold the surface."""
    faces = {i: list(f) for i, f in enumerate(faces)}
    around = {}
    for i, f in faces.items():
        for v in f:
            around.setdefault(v, set()).add(i)

    def normal(f, moved=None, to=None):
        p = [to if v == moved else positions[v] for v in f]
        return unit(cross(sub(p[1], p[0]), sub(p[2], p[0])))

    def neighbours(v):
        return {u for i in around[v] for u in faces[i]} - {v}

    while len(faces) > target:
        normals = {v: unit([sum(normal(faces[i])[k] for i in around[v]) for k in range(3)]) for v in around}
        ranked = sorted(
            ((length(sub(positions[a], positions[b])) * (1.05 - dot(normals[a], normals[b])), a, b)
             for a in around for b in neighbours(a) if a < b))
        touched, done = set(), 0
        for _, a, b in ranked:
            if len(faces) <= target or done >= 40:
                break
            if a in touched or b in touched or len(neighbours(a) & neighbours(b)) != 2:
                continue
            middle = mul(add(positions[a], positions[b]), 0.5)
            shared = around[a] & around[b]
            if any(dot(normal(faces[i]), normal([a if v == b else v for v in faces[i]], a, middle)) < 0.5
                   for i in (around[a] | around[b]) - shared):
                continue
            touched |= neighbours(a) | neighbours(b)
            positions[a] = middle
            for i in shared:
                for v in faces[i]:
                    if v != b:
                        around[v].discard(i)
                del faces[i]
            for i in around.pop(b) - shared:
                faces[i] = [a if v == b else v for v in faces[i]]
                around[a].add(i)
            done += 1
        if not done:
            break
    kept = sorted(around)
    new = {v: i for i, v in enumerate(kept)}
    return kept, [[new[v] for v in faces[i]] for i in sorted(faces)]


def hand(path):
    positions, weights, faces, joints, axes = read(path)
    close_holes(positions, weights, faces)
    kept, faces = reduce(positions, faces, TRIANGLES)
    positions = [positions[v] for v in kept]
    weights = [weights[v] for v in kept]
    # A tip joint lies where the skin ends, so that the finger is exactly where the pose says.
    for tip in TIPS:
        along = unit(sub(joints[tip], joints[tip - 1]))
        reach = max(dot(sub(p, joints[tip - 1]), along) for p, w in zip(positions, weights)
                    if w.get(tip, 0) + w.get(tip - 1, 0) > 0.5)
        joints[tip] = add(joints[tip - 1], mul(along, reach))

    out = struct.pack(">ii", len(positions), len(faces))
    out += b"".join(struct.pack(">3f", *p) for p in positions)
    for w in weights:
        best = sorted(w.items(), key=lambda item: -item[1])[:4]
        total = sum(value for _, value in best)
        best += [(1, 0)] * (4 - len(best))
        out += struct.pack(">4b4f", *[bone for bone, _ in best], *[value / total for _, value in best])
    out += b"".join(struct.pack(">3h", *f) for f in faces)
    out += b"".join(struct.pack(">3f", *p) for p in joints)
    out += b"".join(struct.pack(">9f", *[c for axis in a for c in axis]) for a in axes)
    print(f"{path}: {len(positions)} vertices, {len(faces)} triangles")
    return out


if __name__ == "__main__":
    right, left, target = sys.argv[1:]
    with open(target, "wb") as file:
        file.write(hand(right) + hand(left))
