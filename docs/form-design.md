# Form design format

An AI reply describes one sculpture and its world as a single JSON object. `DesignParser` reads it and
`FormEngine` builds it. Text around the object is ignored. The reply is untrusted: numbers are clamped, lists
are capped, and unknown kinds and bad entries are skipped. A reply that cannot be used returns a `Reason`,
and the inflated drawing stays on screen.

Units are metres: x right, y up from the ground, z toward the viewer. The drawing lies in the plane z = 0.
Points are clamped to 14 m from the centre, and y to -0.3 to 14. A point with a missing or non-numeric value
is skipped.

| Field | Values |
|---|---|
| `name`, `story` | Display text, up to 40 and 200 characters |
| `kind` | `creature`, `object`, `landscape`, `abstract` |
| `dist` | Optional viewing distance, 5.6 to 11 |
| `skin` | `pattern` (`none`, `leiwen`, `scales`, `clouds`, `stripes`, `feathers`, `planks`), `tint`, `accent`, `dark` (-0.2 to 0.4) |
| `parts` | Up to 90 solid parts, fused smoothly |
| `details` | Up to 170 crisp separate pieces |
| `world` | `mood`, `ground`, `ridge`, `light`, `scatter`, `place` |

Colours are `#rrggbb` or `ink`, `ivory`, `gold`, `red`, `blue`, `green`, `white`. Setting `"m": 1` on any part
or detail adds a copy mirrored to -z. Angles are in degrees.

**Parts.** `b` is the blend radius, 0 to 0.8.

- `limb`: `p` is up to 24 nodes of `[x, y, z, radius]`
- `ball`: centre `c`, radii `s`
- `box`: centre `c`, half extents `s`, corner radius `r`, `yaw`
- `cut`: an ellipsoid like `ball` that carves a hollow. Cuts apply after every solid part.

**Details.**

- `eye`: centre `c`, radius `r`, look direction `d`, `color`. It is moved onto the surface.
- `spike`: base `a`, tip `e`, radius `r`
- `line`: 2 to 20 points `p`, radius `r`, tapering to the end
- `fan`: root `o`, up to 26 `tips`, blade width `w`
- `curl`: centre `c`, radius `r`, `yaw`, `roll`
- `orb`: centre `c`, radius `r`

**World.**

- `mood`: `dawn`, `noon`, `dusk`, `night`, `storm`, `snow`
- `ground`: `water`, `grass`, `sand`, `snow`, `cloud`
- `ridge`: `peaks`, `hills`, `dunes`, `karst`
- `light`: `sun`, `moon`, `none`
- `scatter`: up to 12 of `{"k": kind, "n": count}`. Counts stop at 22, or 90 for `reed` and `lotus`.
- `place`: up to 40 of `{"k": kind, "x": 0, "z": -12, "s": 1}`
- Kinds: `pine`, `plum`, `willow`, `bamboo`, `rock`, `reed`, `lotus`, `mountain`, `pavilion`, `house`, `pagoda`,
  `bridge`, `boat`, `lantern`, `cloud`, `crane`, `butterfly`

The viewer walks between 5.5 and 8.5 m from the centre. The layout moves placed items as little as needed to
clear that ring, the sculpture and each other, and drops an item when no place is free. World meshes must
stay within `WorldKind.reach` times the item scale, or the ring is not really clear.

```json
{"name": "Moon Gate", "kind": "object",
 "skin": {"pattern": "clouds", "tint": "#d8cbb0", "accent": "#2b5f8c"},
 "parts": [{"k": "ball", "b": 0.1, "c": [0, 1.6, 0], "s": [1.5, 1.6, 0.4]},
           {"k": "cut", "c": [0, 1.5, 0], "s": [0.9, 1.1, 1]}],
 "details": [{"k": "orb", "c": [0, 3.3, 0], "r": 0.12, "color": "gold"}],
 "world": {"mood": "night", "ground": "water", "light": "moon", "scatter": [{"k": "lotus", "n": 20}]}}
```

## Which drawn shapes become solid

The inflated drawing fills a single stroke whose ends nearly meet, and an outline made of two to six strokes.
`Outlines` looks for rings of strokes before the grid exists, in metres, so the grid step and the number of points
do not matter. In a ring every stroke runs nearly from end to end. One more stroke may be a base that both ends
rest on, like the body under an ear or the side of a cup under its handle.

The longest gap allowed is 22 % of the ring's extent for a tiny shape, falling to half of that at 5 m, because a
hand slips by much the same distance whatever it draws. It is also at most 80 % of the ring's mean width, which
keeps the space between two parallel lines open. Three or more strokes on a solid base must also end where they
meet, so that two legs and a ground line do not close the space under a body.
