# Form design format

An AI reply describes one sculpture and its world as a single JSON object. `DesignParser` reads it and
`FormEngine` builds it. Text around the object is ignored. The reply is untrusted: numbers are clamped, lists
are capped, and unknown kinds and bad entries are skipped. A reply that cannot be used returns a `Reason`,
and the app makes a being from the strokes instead (`LocalDesign`). A reply that was cut off keeps every whole entry before the cut.

Units are metres: x right, y up from the ground, z toward the viewer. The drawing lies in the plane z = 0.
Points are clamped to 14 m from the centre, and y to -0.3 to 14. A point with a missing or non-numeric value
is skipped.

| Field | Values |
|---|---|
| `name`, `story` | Display text, up to 40 and 200 characters |
| `kind` | `creature`, `object`, `landscape`, `abstract` |
| `rest` | Optional. Under water, `true` keeps the subject on the seabed and `false` lets it float. |
| `dist` | Optional viewing distance, 5.6 to 11 |
| `skin` | `pattern` (`none`, `leiwen`, `scales`, `clouds`, `stripes`, `feathers`, `planks`), `tint`, `accent`, `dark` (-0.2 to 0.4) |
| `parts` | Up to 90 solid parts, fused smoothly |
| `details` | Up to 170 crisp separate pieces |
| `nature` | Optional. How a living thing moves and answers a touch. See below. |
| `world` | `setting`, `mood`, `ground`, `ridge`, `light`, `scatter`, `place`, `space`, `landmark` |

Colours are `#rrggbb` or `ink`, `ivory`, `gold`, `red`, `blue`, `green`, `white`. Setting `"m": 1` on any part
or detail adds a copy mirrored to -z. Angles are in degrees.

**Parts.** `b` is the blend radius, 0 to 0.8. Any solid part (`limb`, `ball`, `box`) may carry optional `color` (0xRRGGBB or palette word) and optional `pattern` (`SkinPattern`), painted into the same baked atlas with a soft wash run at blended living-flesh joints and a clean edge at tight/non-living material boundaries. Left out, a part uses `skin.tint` and `skin.pattern`.

- `limb`: `p` is up to 24 nodes of `[x, y, z, radius]`, smoothed along a centripetal Catmull-Rom curve while keeping sharp bends on short articulated legs/arms firm
- `ball`: centre `c`, radii `s`
- `box`: centre `c`, half extents `s`, corner radius `r`, `yaw`; optional `tx`, `tz` (0 to 1, narrowing toward top: 1 to an edge or point) and `sx`, `sz` (-4 to 4 m, shifting top centre) for gables, roofs, hulls, wedges and pyramids. When used, `r` defaults to 0 and `b` to 0.03, and small gaps (up to 0.25 m) between overlapping neighbours close automatically.
- `cut`: an ellipsoid like `ball` that carves a hollow. Cuts apply after every solid part.

**Details.**

- `eye`: centre `c`, radius `r`, look direction `d`, `color`. It is moved onto the surface.
- `spike`: base `a`, tip `e`, radius `r`
- `line`: 2 to 20 points `p`, radius `r`, tapering to the end
- `fan`: root `o`, up to 26 `tips`, blade width `w`, optional `web` (0 to 1, default 0) to fill a double-sided sagging surface between neighbouring tips (closed all round when tips encircle the root), wearing the body's skin pattern and ink outline.
- `curl`: centre `c`, radius `r`, `yaw`, `roll`
- `orb`: centre `c`, radius `r`

**Nature.** Optional, for a living thing (IW-30). Unknown or missing words fall back.

- `temper`: `shy` (flees and calls), `friendly` (comes near), `calm` (only turns), `fierce` (lowers, roars, takes two slow steps never nearer than 3 m, patrols, returns). Default `calm`.
- `voice`: `cat`, `dog`, `bird`, `horse`, `cow`, `roar`, `none`. Default `none`.
- `gait`: `walk`, `hop`, `fly`, `swim`, `none`. A `creature` with no `nature` swims under water and walks
  otherwise; everything else gets `none` and stays where it was placed, as before IW-30.

**World.**

- `setting`: optional, `land`, `water` (on the surface), `underwater`, `air`. See below.
- `mood`: `dawn`, `noon`, `dusk`, `night`, `storm`, `snow`
- `ground`: `water`, `grass`, `sand`, `snow`, `cloud`
- `ridge`: `peaks`, `hills`, `dunes`, `karst`
- `light`: `sun`, `moon`, `none`
- `scatter`: up to 12 of `{"k": kind, "n": count}`. Counts stop at 22, or 90 for `reed`,
  `lotus` and `sea_grass`, 60 for `small_fish` and 40 for `kelp`.
- `place`: up to 40 of `{"k": kind, "x": 0, "z": -12, "s": 1}`
- Kinds: `pine`, `plum`, `willow`, `bamboo`, `rock`, `reed`, `lotus`, `mountain`, `pavilion`, `house`, `pagoda`,
  `bridge`, `boat`, `lantern`, `cloud`, `crane`, `butterfly`, `peony`, `azalea`, `fern`, `iris`, `young_bamboo`,
  `silver_grass`, `berry_shrub`, `stone_lantern`, `scholar_rock`, `gate`, `hut`, `column`, `jar`,
  and for the desert `poplar`, `tamarisk`, `camel`, `beacon`, `cart`, `banner`
- Kinds that need a setting: `kelp`, `sea_grass`, `coral`, `sea_fan`, `plate_coral`, `starfish`, `small_fish`,
  `striped_fish`, `koi`, `reef_arch`, `giant_clam`, `tube_sponge`, `seaweed`, `jellyfish`, `bubbles`. Without one they are unknown words and are skipped.

**Composed places.** `space` is `peak`, `valley` or `open`, and `landmark` a kind from the list above. Every design that is not a `landscape` is composed: one of the three ways (from the seed when `space` is missing) puts the landmark far off, the ground rises and falls beyond a level middle (`Land`), and the layout adds no `OLD_TREE`. The ring below describes the direct layout, used for a landscape without `space` and for the world around a plain drawing.

The viewer walks between 5.5 and 8.5 m from the centre. The layout moves placed items as little as needed to
clear that ring, the sculpture and each other, and drops an item when no place is free. World meshes must
stay within `WorldKind.reach` times the item scale, or the ring is not really clear.

A placed `mountain` moves outward until its whole foot is clear of the ring and the subject, however small it is.

On `grass` and `snow`, except under water, the layout adds one `OLD_TREE` by itself: beside the subject as seen from
the first viewpoint, leaning toward it, with its crown outside the ring. It comes after the placed items and before the
scattered ones, so it never moves a placed item, and it prefers a spot that hides none. A design cannot ask for it.

**Filling.** After the design's own items, `Filler` makes the world full in every direction. It uses only free places, so
it never moves or drops an item of the design, and it also works for a plain drawing. In this order it adds:

1. A low rock with flowers on each side of the first line of sight, inside the ring and clear of the subject.
2. Set pieces from `SetPieces`: composed groups of 3 to 8 items at 9 to 14 m. Each ground has six or seven, and the first of
   its list gets the best place in the first view. A set piece is a list of kinds with offsets, where +z points to the middle.
   It is placed whole or not at all; in a crowded design it may be smaller. Its items share one `WorldItem.piece` number, may
   touch, and may stand on each other. `GUQIN` is an item of its own, so that it can be played later.
3. Beds of one plant each, not on clouds. Then plants or rocks in every direction that is still empty.
4. Plants at the foot of rocks, trees and buildings, and small animals: birds on lanterns, gates and huts, butterflies,
   dragonflies near water, and schools of striped fish and koi.

`WorldLayout.paths` holds up to three paths that lead from the subject through the ring to a set piece. `WorldLayout.planned`
is the number of items that come from the design and the old tree. Seen from the middle, no gap wider than 25 degrees is left
without something at least 0.5 m high within 7 m of the ring. `WorldKind.height` is the least height of a kind at scale 1.
Parts of set pieces that make no sense alone, such as `LOW_TABLE` or `POND`, cannot be asked for (`WorldKind.askable`).

**Setting.** `Settings.enforce` runs right after parsing and makes the world fit the subject, whatever else the
reply says. A missing or unknown setting changes nothing.

| Setting | Ground | Light | Subject |
|---|---|---|---|
| `land` | `water` and `cloud` become `grass`, or `snow` in the snow mood | as asked | as asked |
| `water` | `water` | as asked | as asked |
| `underwater` | `sand` | `none` | A `creature` floats: middle at 1.6 m, or higher so that 0.6 m stays free below. Everything else rests on the seabed and is lowered if it hovers. `rest` overrides both. |
| `air` | `cloud` | as asked | At least 1.2 m stays free below |

The subject moves as one piece: parts, cuts, details and eyes by the same distance, and never past the limits for
points, so a very tall one moves less. Kinds that do not belong are swapped or left out:

| Setting | Swapped | Left out |
|---|---|---|
| `underwater` | `pine`, `plum`, `willow`, `bamboo` to `kelp`; `reed`, `lotus` to `sea_grass`; `mountain` to a `rock` of the same width, at most 12 in scale; `crane`, `butterfly` to `small_fish`; `lantern` to `jellyfish`; flowers and shrubs to `seaweed`; `poplar` to `kelp`; `tamarisk` to `seaweed`; `scholar_rock` to `rock` | `pavilion`, `house`, `pagoda`, `bridge`, `boat`, `cloud`, `stone_lantern`, `gate`, `hut`, `camel`, `beacon`, `cart`, `banner` |
| `land` | `lotus`, `sea_grass` to `reed`; `kelp` to `bamboo`; corals to `rock`; `small_fish` to `butterfly`; `jellyfish` to `lantern` | `boat`, `starfish`, `bubbles` |
| `water` | `kelp`, `sea_grass` to `reed`; corals to `rock`; `small_fish` to `crane`; `jellyfish` to `lantern` | `starfish`, `bubbles`, `camel`, `beacon`, `cart` |
| `air` | `kelp` to `bamboo`; corals to `rock`; `small_fish` to `crane`; `jellyfish` to `lantern` | `lotus`, `reed`, `sea_grass`, `bridge`, `boat`, `starfish`, `bubbles`, `camel`, `beacon`, `cart` |

On `land`, on `water` and in the `air`, `seaweed` becomes `fern`, `reef_arch` and `tube_sponge` become `rock`, `striped_fish` and
`koi` follow `small_fish`, and `giant_clam` is left out. In the `air` nothing with its own `place` is left out: a sea thing that would be becomes a `rock`.

Optional top-level `legs` (`0..40`) declares the intended leg count; `LegGuard` caps mirrored legs to it without any animal-word list (or splits doubled pairs when omitted).

Optional `life.motion` drives one parametric motor for every `kind` (`creature`, `object`, `landscape`, `abstract`):
- `carry`: `ground`, `float`, or `roll`
- `wave` (`0..1`), `wave_axis` (`side`|`up`), `wave_len` (`0.25..4.0`)
- `spring` (`0..1`), `stride` (`0.05..2.5`), `tempo` (`0.2..3.0`), `lift` (`0..1.5`)
- `order`: `alternate`, `ripple`, `together`, or `pairs`
- `lean` (`0..1`), `squash` (`0..1`), `heading` (`-180..180` degrees)

Optional `life.material` (`soft`, `wood`, `metal`, `stone`, `paper`, `shell`, `water`, `air`) shapes motion and contact sounds through the neutral foley table (`MotionSoundMap`, IW-40). Defaults derive from `kind`, `skin.pattern`, and `world.setting`.

Unreadable `abstract` drawings default to an ink spirit that hovers (`float`), breathes, comes closer, shies back, calls, and ripples ink.

Under water, plants, corals and rocks grow in nine clumps around the ring with open water between them, and low
ones also between the subject and the ring. Small fish swim in schools of four or more with one heading.

```json
{"name": "Moon Gate", "kind": "object",
 "skin": {"pattern": "clouds", "tint": "#d8cbb0", "accent": "#2b5f8c"},
 "parts": [{"k": "ball", "b": 0.1, "c": [0, 1.6, 0], "s": [1.5, 1.6, 0.4]},
           {"k": "cut", "c": [0, 1.5, 0], "s": [0.9, 1.1, 1]}],
 "details": [{"k": "orb", "c": [0, 3.3, 0], "r": 0.12, "color": "gold"}],
 "world": {"mood": "night", "ground": "water", "light": "moon", "scatter": [{"k": "lotus", "n": 20}]}}
```

## Rules: how a person plays with the drawing (IW-43)

A part or detail may carry a short `tag`. `life.rules` (at most 12) says "when this, then that": `on` (`touch`, `again`, `near`, `away`, `time`, `after`), `part` (what is touched), `at` (what acts) and `do` (`turn`, `slide`, `bend`, `swell`, `shake`, `light`, `color`, `drops`, `dust` or any life step), with optional `amount`, `speed`, `secs`, `delay`, `after`, `stay`, `axis`, `hinge` and `color`. A rule that makes no sense is dropped alone. Without rules and without touch steps the answer comes from the shape. `world.place` and `world.scatter` entries may carry `rules` of their own; other scenery and plants answer by their shape.

A standing item moves by rewriting its own vertex range inside the merged batch: no extra draw calls or triangles, and one position upload per touched batch in each frame while it moves. At most 4 lit or coloured parts and 3 lamps add one draw call each.

## A living body (IW-45)

One body with inertia travels where its nose points (plus `motion.heading`), so it turns in curves. Eyes and head turn first; the body follows only past a wide angle. `life.temper` (`fear`, `curiosity`, `anger`, `play`, 0 to 1; derived from `mood`, `size`, `near` and `touch` when absent) says how strongly what the person does raises those values, and they choose between watching, coming, following, keeping away, fleeing, threatening, hiding, playing and a signature move. `life.bond` (IW-63) is the relationship the AI writes for one drawing: `space` (`keep`, `give`, `follow`, `side`, `dare`), a law of distance that always runs, and `when` (up to 8 entries of a situation and up to 4 words with `strength` and `secs`). Without it one is derived from `temper` and `size`. Trust grows with gentle nearness and falls with rushing; close contact (`nuzzle`, `rub`, `lean`) is only for someone trusted who holds still, comes nearer than 1.5 m beside them and low, and never into the lens. A long chain of joined limbs follows its own head; fish, birds and butterflies flee and burst as a group. What is not alive never turns as a whole. A body with legs stands on the ground under water and in the air too.

## A life of its own (IW-73)

`life.own` is up to 6 entries `{"at": place, "do": [word, ..]}` with one to three words. Places are `water`, `tree`, `flower`, `rock`, `shade`, `light`, `open`, `high`, `flyer`, `person` and `home`; the words are those of `OwnWord`. Without it the entries come from `temper`. `life.motion.pulse` (0 to 1) makes a hanging body beat, and `life.front` says the drawing was made from the front.

## Several subjects (IW-43)

A top-level `subjects` list adds up to 3 subjects to the first one. Each has its own `parts`, `details`, `life`, `nature`, `legs`, `kind` and optional `skin`, and `at: [x, z]` (each at most 4 m from the middle). Its x and z are about its own middle. All share the triangle budget by how much they are made of. A further subject is painted in its `skin.tint` without the skin pattern, carries its own shadow, rig and rules, and the others walk round it. Without `subjects` the picture is the same as before.

## Which drawn shapes become solid

The inflated drawing fills a single stroke whose ends nearly meet, and an outline made of two to six strokes.
`Outlines` looks for rings of strokes before the grid exists, in metres, so the grid step and the number of points
do not matter. In a ring every stroke runs nearly from end to end. One more stroke may be a base that both ends
rest on, like the body under an ear or the side of a cup under its handle.

The longest gap allowed is 22 % of the ring's extent for a tiny shape, falling to half of that at 5 m, because a
hand slips by much the same distance whatever it draws. It is also at most 80 % of the ring's mean width, which
keeps the space between two parallel lines open. Three or more strokes on a solid base must also end where they
meet, so that two legs and a ground line do not close the space under a body.

## Forms (IW-50)

The drawing is the first pose. A living body can also stretch, coil, rear, lie flat and spread, and may fly or dive. `life.can` gives how much (0 to 1: `fly`, `dive`, `gallop`, `creep`, `leap`, `rear`, `coil`, `flat`, `spread`); without it the numbers come from the parts. `life.trick` is a step list shown rarely.
