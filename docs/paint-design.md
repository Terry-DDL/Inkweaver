# Painted world kit

`dev.inkweaver.app.paint` turns a built form and its world into coloured triangle batches. It is plain Kotlin: no Android and no PICO imports, no files, no network. Sky, water, textures and bloom are not part of it.

## Use

```kotlin
val built = FormEngine.build(design, seed, PaintLimits.FORM, cancel)
val world = PaintedWorld.of(built, design.skin, seed, cancel = cancel)
```

`PaintedWorld.of(drawing, seed)` does the same for an `InflatedDrawing`, with a default dawn world. Run it off the main thread. The same input and seed give the same arrays. Cancelling throws `CancellationException`.

- `batches`: everything that stands still, already in world space, in metres.
- `movers`: one small mesh per kind for cranes, butterflies and lanterns, around its own origin, plus the `WorldItem` of every copy. Place a copy by scale, then turn by `yaw` around y (`x' = x cos + z sin`, `z' = z cos - x sin`), then move to `x, y, z`. Cranes and butterflies face local +z.

Draw opaque batches first. Draw transparent ones in the order given: the three ridge batches come farthest first.

## What the textures must look like

Vertex colours are linear and never exceed 1. The texture is multiplied by them.

| Texture | Expected content |
| --- | --- |
| GRAIN | Neutral paper grain, average close to white. UVs are metres. The pigment and the 1.12 lit gain are already in the vertex colour. |
| SKIN | The sculpture's own pattern in full colour. The vertex colour holds only light, divided by 1.12, so the texture must carry the 1.12 gain. UVs are metres. |
| NEEDLES, WILLOW, MIST | White shapes with alpha. The pigment is in the vertex colour. UVs run from 0 to 1. A coloured texture would tint twice. |
| SOLID | No texture. Contours use this. |

`inkColors` are for the ink version of the picture. Draw the sculpture without its skin pattern there.

## How it paints

- `Painter` follows the colour maths of the approved web reference: a stepped wash from a fixed light, cool shadows, strokes on slopes, gold on lit crests and mist with distance. It works in display space, as the reference does, and converts to linear at the end. `MoodPalette` holds the paper, sun and tone of each mood.
- The sculpture is painted for the first viewpoint. Items are painted for the middle of the ring that the viewer walks, so they stay right from every side.
- `Contours` makes a slightly larger shell with flipped winding. Normals are averaged over equal positions first, so hard edges do not open. The width grows with distance and varies like a brush line.
- `BatchBuffer.addMetric` projects each triangle along its strongest axis and splits a vertex only where that axis changes.
- `Ridges` paints three ranges of separate, overlapping mountains. Only their feet fade out. Peaks stay low near the sun.

## Budget

A picture has at most 120,000 triangles and 24 batches, movers included. `PaintLimits.FORM` asks the form engine for 18,000 sculpture and 10,000 detail triangles. The ridges use up to 16,000. Every item has four levels of detail. If a picture is over budget, the farthest items lose detail first, then the ridges, then the contours of the details and of the sculpture. No placed item is ever dropped.

## Reuse

Meshes, curves and layout come from the form engine (`MeshBuffer`, `Curve`, `WorldLayout`, `CancelCheck`). There are no new dependencies and no third-party code.

## Previews

The paint tests write coloured OBJ files and a report to `pico/app/build/paint-preview/`. That folder is not committed.
