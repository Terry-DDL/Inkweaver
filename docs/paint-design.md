# Painted world kit

`dev.inkweaver.app.paint` turns a built form and its world into coloured triangle batches. It is plain Kotlin: no Android and no PICO imports, no files, no network. Sky, water, textures and bloom are not part of it.

## Use

```kotlin
val built = FormEngine.build(design, seed, PaintLimits.FORM, cancel)
val world = PaintedWorld.of(built, design.skin, seed, cancel = cancel)
```

`PaintedWorld.of(drawing, seed)` does the same for an `InflatedDrawing`, with a default dawn world. An optional `setting` gives it a quiet world of that kind instead, and lifts it off the seabed or the clouds. Run it off the main thread. The same input and seed give the same arrays. Cancelling throws `CancellationException`.

- `batches`: everything that stands still, already in world space, in metres.
- `movers`: one small mesh per kind for cranes, butterflies, dragonflies, songbirds, lanterns, fish and jellyfish, around its own origin, plus the `WorldItem` of every copy. Place a copy by scale, then turn by `yaw` around y (`x' = x cos + z sin`, `z' = z cos - x sin`), then move to `x, y, z`. Animals face local +z.

- `fields`: grass, flowers, reeds, weeds, stones and snow heaps, on every ground except clouds, and on the seabed. See below.
- `shadows`, `patches`, `petals`: see below. Each may be null.

Draw opaque batches first, then the fields, then the transparent batches in the order given (the ridge batches come farthest first, with bands of mist between them), then `shadows`.

## What the textures must look like

Vertex colours are linear and never exceed 1. The texture is multiplied by them.

| Texture | Expected content |
| --- | --- |
| GRAIN | Neutral paper grain, average close to white. UVs are metres. The pigment and the 1.12 lit gain are already in the vertex colour. |
| SKIN | The sculpture's own pattern in full colour. The vertex colour holds only light, divided by 1.12, so the texture must carry the 1.12 gain. UVs are metres. |
| NEEDLES, WILLOW, MIST | White shapes with alpha. The pigment is in the vertex colour. UVs run from 0 to 1. A coloured texture would tint twice. |
| SOLID | No texture. Contours use this. |

`inkColors` are for the ink version of the picture. Draw the sculpture without its skin pattern there.

## Meadow

**`fields`.** A `PaintedField` is one small opaque, two-sided GRAIN batch and a `FloatArray` with `x, y, z, yaw, scale` for every copy (`PaintedField.STRIDE` = 5). Place a copy exactly like a mover: scale, turn by `yaw`, move. Draw a field with one instanced call: `MeshInstancesResource` with one transform per copy, set as `ModelComponent.meshInstances`. A mover fits the same path. Copies carry no colour of their own, because the SDK's standard material ignores per-copy data. That is why grass comes in a sunny, a shaded and a distant field, and weeds in fields for three distances. Everything stands on y = 0 and plants bend from there, so later sway or a touch can move vertices by height. Stones, shells and ripples never move.

**`patches`.** A `GroundLight`, on grass, snow and sand. Plants choose their colours by `sun(x, z)`. The renderer must show the same patches on the ground: multiply the sRGB colour of the ground picture by `tint(x, z)`, or by `ink(x, z)` in ink, before it fades into the paper colour. `tint` already holds the tone of the mood. Without it the plants change colour where the ground does not, and a night meadow stands on noon grass.

**`shadows`.** Soft stains 12 mm above y = 0 under the sculpture, trees, rocks and houses, as one transparent batch that nothing else uses. Leave it out if `GroundShadowComponent` works with these materials.

**`paintGround()`.** The ground within 16 m of the middle as a `GroundPicture`: 2048 by 2048 pixels over 32 by 32 m, 1.6 cm each, once in colour and once in ink. It is not part of `of`, because it takes up to a second and 32 MB. Call it once in the background with a `CancelCheck`, upload it, and drop the arrays. The app does this in `NearGroundPicture` after the scene is built, and `NearGround` lays it 8 mm above the large ground, where it spreads with the bloom. A picture that comes late fades in, so the world never waits for it. It stays on the GPU for the next Enter with the same drawing (`NearGroundKey`).

- Pixels are sRGB `0xAARRGGBB` with straight alpha. The first pixel is at x = z = -16 m, x grows along a row and z from row to row.
- Lay it flat just above the ground, below `shadows` (12 mm) and the fields, and blend it by alpha. It fades out between about 12 and 15 m into the large ground picture, whose colours it matches. Use mipmaps and anisotropic filtering, because it is seen at a low angle.
- It already contains `patches` and the tone of the mood, and under water the haze. Do not multiply it by `tint` or `ink` again. Moving caustics still go on top.
- On water and clouds only the marks are painted: ripples, pads and petals, or curled clouds. The rest is clear, so the water stays visible.
- `GroundPainting` paints what the world contains: grass strokes and clover, moss, wind lines in sand, drifts and bird tracks in snow, petals under the blossom trees, stains at the roots of the fields, and trodden earth along `WorldLayout.paths`. `GroundCanvas` holds the brush.

**New movers.** `MoverAnimator` lets `DRAGONFLY` hover and `SONGBIRD` turn a little where it sits. `SMALL_FISH`, `STRIPED_FISH` and `KOI` swim slow circles, a school together. A renderer that does not know a kind must still draw it at rest.

**`petals`.** Only data for the SDK's `ParticleComponent`, where the old tree stands: a petal mesh for `ParticleType.MESH`, its colours, and the centre and size of the emitter box, which lies outside the ring. The kit does not simulate anything.

**Where things grow.**

- Grass: low fans almost everywhere, tufts, tall clumps in drifts, bare places. Flowers of five kinds (daisy, spike, cup, star, ear) grow in drifts ruled by one species, with seed heads and fallen petals. Farther than about 13 m, fewer and larger marks take over and thin out toward 46 m.
- Snow: dry stems, soft heaps, snow caps on rocks, roofs, the old tree and plums. Sand: see below. Water: reed beds and lotus groups at the foot of whatever stands in the water, sheets of lotus between them, and `water lilies` that drift across the ring.
- Paths: `flat stones` lie along every path on grass, sand and snow, and nothing tall grows on it.
- In the viewer's ring nothing is higher than `Meadow.ANKLE`, 12 cm. Between the ring and the subject a plant may be 0.25 m high per metre of distance from the feet, so the feet stay visible.
- Sand (`DesertSand`): a painted desert, mostly calm. One wind (`Wind`) combs the fields and the painted ground into long lines. Straw, `thorn`, `gravel` and `dry stems` gather only at the foot of something broad, and flowers and reeds only at the spring. The edges of the `ripples` use the colour of the ground picture, in sun and in shade, so they need the same `patches`, and `GroundLight` turns the orange picture into warm white.
- The desert has its own palettes, `MoodPalette.DESERT_*`, with a sky that is darker than the sand. `FarDunes` replaces `Ridges` there, whatever `ridge` the design names. Build the sky from `world.palette`, and do not cache it by mood alone.
- The old tree is a normal item that the layout adds; see `form-design.md`. It is the last item to lose detail.

| File | Job |
| --- | --- |
| `Meadow`, `DesertSand`, `Seabed` | What grows where on grass, snow and water, on sand, and under water |
| `Sowing` | Drifts, what is in the way, height limits and thinning, shared by these three |
| `Foliage`, `Grasses`, `Flowers`, `ShorePlants`, `SeaPlants`, `Stones`, `Snow`, `Blossoms` | Shapes |
| `OldTree` | The foreground tree |
| `Shrubs`, `Garden`, `Homestead`, `Ponds`, `Reef`, `Fishes`, `Desert`, `DesertPlants`, `Caravan` | Shapes for set pieces and the plants between them |
| `GroundPainting`, `GroundPicture` | The near ground, and the brush that paints it |
| `Ridges`, `FarDunes` | The horizon: mountains, or the dunes of the desert |
| `GroundLight`, `ContactShadows`, `Footprint`, `HillMist`, `PetalFall` | One effect each |
| `DetailBudget`, `Placer` | Level of detail; placing items into batches |

## Under water

`PaintedWorld.setting` is null when the design named none. For `UNDERWATER`, `palette.water` holds the water colours overhead, at eye level and toward the seabed, and `palette.inkWater` the same for the ink version. Both are null everywhere else. `ground` is `SAND` and `light` is `NONE`. The renderer must draw:

- **Background.** Fill every direction with `palette.water.at(up)`, or `inkWater.at(up)` in ink, where `up` is the height of the unit view direction. Items and contours fade into exactly this colour between 5 and 46 m, so another background shows them as cut-outs. The ridges use the eye-level colour. There is no sun, moon or sky.
- **Seabed.** Sand that takes the water colours: tinted by `above` near the viewer and gone in `at(up)` by about 46 m, without a visible horizon line.
- **Surface overhead, light shafts and moving caustics.** None of these are in the batches; `SeaLight` draws them in four transparent layers. The vertex colours hold only soft, still light from above. Caustics should fall on surfaces that face up, and fade with depth and distance.
- **Sway.** Kelp and sea grass bend toward +x, give or take 0.55 radians. Move vertices with height, not at the foot. They have batches of their own, marked `sways`, without rocks and corals. `Current` slants these batches by height.
- **Fields.** Draw them through the same path as the meadow. There are up to 16, opaque and two-sided, with the water already mixed into their colours: `NEAR_HAZE` within 13.5 m, more in the fields named `farther` and `distant`. `patches` and `shadows` are null.
  - *Sway.* Not drawn yet: the SDK drops the slant from instanced copies, so all fields stand still. Fields whose name contains `weed`, `lawn` or `feather` bend toward +x and turn by at most `Seabed.SWAY`, 0.55 radians, so they follow the current of the kelp. Move their vertices along world +x by height, not at the foot; the offset must be turned back by the `yaw` of the copy if it is applied in the local mesh. Everything else, corals, anemones, pebbles and shells, stands still.
  - *Height.* In the viewer's ring every copy is scaled to at most `Meadow.ANKLE`. The two `lawn` fields, `anemones`, `pebbles` and `shells` are made for that height; larger weeds and corals only stand there as small copies of at least half their size. Between the ring and the subject nothing is higher than `Seabed.CEILING`, 0.35 m, because a floating subject hangs at least 0.6 m above the seabed. A resting subject also keeps the rule for the feet.
- **Small fish, striped fish and koi.** All fish of one kind with the same `yaw` are one school. Turn the school around the y axis: keep each radius and height, and turn position and yaw by the same angle. That never enters the viewer's ring or the subject. With a position angle `a = atan2(z, x)`, let `a` grow when `x cos(yaw) - z sin(yaw)` is positive for the school's average position, and shrink otherwise; yaw changes by the opposite amount.
- **Jellyfish.** Drift up and down by up to 0.3 m, in place.
- **Bubbles.** A mover whose mesh is one clear pearl, with the alpha in the vertex colours. Its copies are strung to columns, and `BubbleColumn.climb` lets them rise and start again unseen.

## How it paints

- `Painter` follows the colour maths of the approved web reference: a stepped wash from a fixed light, cool shadows, strokes on slopes, gold on lit crests and mist with distance. It works in display space, as the reference does, and converts to linear at the end. `MoodPalette` holds the paper, sun and tone of each mood.
- The sculpture is painted for the first viewpoint. Items are painted for the middle of the ring that the viewer walks, so they stay right from every side.
- `Contours` makes a slightly larger shell with flipped winding. Normals are averaged over equal positions first, so hard edges do not open. The width grows with distance and varies like a brush line.
- `BatchBuffer.addMetric` projects each triangle along its strongest axis and splits a vertex only where that axis changes.
- `Ridges` paints three ranges of separate, overlapping mountains. Only their feet fade out. Peaks stay low near the sun.

## Budget

A picture on grass, snow or sand, or under water, has at most 185,000 triangles: 125,000 for everything except the fields, and 60,000 for all copies of all fields. A picture on water has at most 185,000 too, of which 35,000 are kept for reeds, lotus and lilies. Among clouds the limit is 120,000. Movers are included. Every picture has at most 16 fields and 30 batches with movers and shadows. When fields need more than their share, grass is thinned evenly before flowers. `PaintLimits` holds these numbers. `PaintLimits.FORM` asks the form engine for 18,000 sculpture and 10,000 detail triangles. The ridges use up to 16,000. Every item has four levels of detail, and underwater kinds step down sooner because water hides them. If a picture is over budget, the farthest items lose detail first, then the ridges, then the contours of the details and of the sculpture. No placed item is ever dropped.

## Reuse

Meshes, curves and layout come from the form engine (`MeshBuffer`, `Curve`, `WorldLayout`, `CancelCheck`). There are no new dependencies and no third-party code.

## Previews

The paint tests write coloured OBJ files and a report to `pico/app/build/paint-preview/`. That folder is not committed. `INKWEAVER_PREVIEW=1` also writes the meadow scenes, which take several hundred megabytes, with a report of triangles and times.

**Bloom peak.** A layer is drawn twice, in ink and in colour, while it changes, so the bloom costs more than the finished picture. The headset holds 350,000 triangles and 90 draw calls. The near layer therefore ends its change before the middle layer begins (`MeadowMount.bloomWindowFor`), and `BloomPeakTest` checks the sum for every ground.
