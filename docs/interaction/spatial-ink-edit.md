# Spatial ink depth edit: adapter note (IW-08A)

Scope: feasibility and isolated math for pulling a local portion of an entered ink stroke toward or away from the fixed reference eye. This is not a live interaction. Nothing here has been exercised on an emulator or headset.

`<vault>` is the installed `<PICO_SDK_ROOT>/6.3/agent-vault/spatial`. `<emulator>` is `<PICO_SDK_ROOT>/6.3/emulator`, bundle revision 6.3.1. Signatures were read from the resolved Spatial SDK 6.3.4 AARs.

## Decision

| Need | Source | Status |
| --- | --- | --- |
| Which stroke was grabbed | Native `SpatialDragValue.targetEntity` with one collider entity per stroke | Documented, NOT TESTED |
| Which sample was grabbed | No documented source. See the candidates below. | UNPROVEN, live gate |
| Signed depth motion | Native `detectSpatialDragGesture`, `dragAmount.z` | Documented, NOT TESTED |
| Bounded local depth edit with front silhouette kept | No existing helper | The one gap. Added as `InkDepthGrab`. |

## Selection: documented, inferred and unproven

No custom raycaster is added, and no selection chain has been verified. Gate G1 must pass before integration.

Documented:

- `targetEntity` is the entity being dragged, if it has an `InteractableComponent` and a `CollisionComponent` (`<vault>/api-reference/com.pico.spatial.ui.foundation.gesture.md`).
- `Scene.rayCast` and `Scene.convexCast` take a caller-supplied origin and direction. They return `entity`, `shapeIndex`, `position`, `distance` and `uv0` (`<vault>/documentation/spatial-sdk_physics_raycast.md`). `uv0` is interpolated from the mesh given to `ShapeResource.createStaticMesh`, not from the visible mesh.

Inferred only:

- The first `onDragStart` argument is an unlabelled `Offset3D`. The 6.3.4 bytecode passes the pointer position at drag start. No document calls it a surface hit point.

Not established:

- `SpatialDragValue` exposes no pointer ray. `inputDevicePose` is documented as the device position and orientation, not the ray. Do not treat it, or gaze, as the ray. The cast APIs are therefore unusable for selection until a real ray source is confirmed.

### Stroke identity

Build one collision-only entity per nonempty stroke, with no `ModelComponent`, from the exact entry snapshot being drawn. Keep an entity-to-stroke-ID map that belongs to that snapshot. Discard and rebuild both together whenever the snapshot changes. Never reuse a map or a `shapeIndex` list from another snapshot. The visible mesh can stay combined.

Each collider must follow the spine as drawn. `buildInkStrokesMesh(listOf(stroke))` is not a substitute, because it recomputes the layer from index 0 of 1.

### Sample identity

Never derive a sample from the visible tube UV. It is a material property and may use arc length or repeat.

1. Primary candidate: convert the drag-start position from view space to scene metres with `SpatialCoordinateSpaceConverter.convertPosition`. Take the closest point on the segments of the drawn spine of the stroke already identified, then the nearer segment end. Reject it beyond a tolerance a little over the 0.030 m maximum tube radius. This is valid only if G1 shows the position is on or near the ink. It is ambiguous where a stroke crosses itself at similar depth.
2. Alternative, only with a confirmed ray: give the collider mesh its own `uv0`, with u = i / (n - 1) on ring i. The sample is `round(uv0.x * (n - 1))`, and a dot is index 0. This encoding is private to the collider and independent of materials.

Neither mapping is implemented here. Fix the stroke and sample for the whole grab.

Collider limits: a cast that starts inside a collider does not report it. The SDK advises against static mesh colliders for moving objects, so rebuild on release, not per frame.

## Native depth input

`PointerInputScope.detectSpatialDragGesture(context, targetedToEntity, onDragStart(Offset3D, SpatialDragValue), onDragEnd, onDragCancel, onDrag(SpatialDragValue))` in `com.pico.spatial.ui.foundation.gesture`. References: `<vault>/documentation/spatial-sdk_interaction_spatial-gesture.md`, `<vault>/api-reference/com.pico.spatial.ui.foundation.gesture.md`, and "Object movement" in `<vault>/documentation/spatial-sdk_interaction_implement-basic-interactions-for-3d-objects.md`.

- `dragAmount` is an increment in view pixels, +X right, +Y down, +Z toward the viewer. Convert Z to metres with `LocalPhysicalLengthConverter`; its sign already matches world +Z.
- World space is right-handed metres, +X right, +Y up, -Z forward. The `Stage` origin is on the floor.
- Use only Z. Discard X and Y so that an upward drag never changes depth. The paper canvas keeps its own 2D input.

### Simulator recipe for the integrator (NOT RUN)

`<emulator>/skills/emulator-test-server-client/references/hand-tracking.md` documents `inject_hand_trajectory` with type `push_pull`, `nearDepthMeters`, `farDepthMeters` (0.05 to 2.0 m) and a pinch gesture, plus independent `set_gaze`.

1. With emulator ownership, check that `spatial_hand_input_v1` and `gaze_input_v1` are supported, then set interaction mode `eye_hand`.
2. Enter a drawing with one long stroke. Capture the front view.
3. Submit `inject_hand_sequence` with `gaze` fixed on the stroke and one pinch track at constant x and y, depth 0.60 to 0.40 m, then release.
4. Log every `dragAmount.z` and `interactionKind` in the app. Pass only if the sum is clearly positive. Repeat 0.40 to 0.60 m and expect a negative sum. A host `completed` state does not prove that the app received anything.
5. Capture the front view again, then an oblique view.

Risks to settle first:

- `<vault>/documentation/spatial-toolkit_pico-emulator_known-issues.md` says the eye-hand hand model has no Z movement. The bundled synthetic-hand protocol documents depth. Step 4 resolves this conflict.
- `pico-cli emulator input drag` and `inject_guest_drag` accept only viewport x and y. They are not evidence of depth input.
- If `dragAmount.z` stays zero, an explicit depth control could feed the same `advance` call. The PM decides before it is built.

## Frozen interface (unchanged in R1)

`InkDepthGrab(baseline: List<Vec3>, anchorIndex: Int)` is an immutable value for one grab.

| Member | Meaning |
| --- | --- |
| `minLift`, `maxLift` | Reachable signed lift in metres. Positive raises world z, toward the eye. |
| `advance(lift, step)` | Next lift, clamped to the reachable range. A nonfinite step is ignored. |
| `depthOffsets(lift)` | World-z change per sample relative to `baseline`. Not a value to add to stored depth; see the commit rule. |
| `positions(lift)` | Suggested spine, in sample order. |

Supplied by the renderer: the ordered spine actually drawn, including stored depth and the clamp, in artwork space at full entry. During the entry transition the artwork group is scaled, so do not grab until it completes. Supplied by input: the anchor index and Z steps in metres.

Rules:

- Lift is axial world z, not distance along the ray. Each moved sample slides along its own ray from `REFERENCE_EYE_WORLD`.
- Falloff follows the existing 2D edit: raised cosine over paper arc length, radius 35 percent of stroke length within 0.10 to 0.24 m, rigid under 0.08 m. Arc length is measured on the front silhouette, so earlier depth edits do not change the footprint. Self-crossing parts far along the stroke stay still.
- Saturation: the lift stops when the first influenced sample reaches `MIN_WORLD_Z` or `MAX_WORLD_Z`. The whole region stops together, so it is never flattened. The anchor can therefore stop short of the bound. Reversal responds at once, because excess motion is not stored.
- Invalid baselines (empty, nonfinite, outside the depth bounds) and anchors throw `IllegalArgumentException`.
- Front projection tolerance is 1e-5 m on the nominal artwork plane, for spine centres only.

## Integration contract

### Definitions

For one revision of the canonical stroke list, with its order and count:

- `base[i]`: world z from `mapStrokeTo3DSpine` with no authored depth. The current mapping keeps it between -2.49 and -1.925, so it is never clamped.
- `stored[i]`: authored depth offset on the canonical stroke, default zero. Use an offset, not absolute z, because the layer depends on stroke index and count.
- `drawn[i] = clamp(base[i] + stored[i], MIN_WORLD_Z, MAX_WORLD_Z)`, then the existing eye-ray mapping for x and y.

### Commit rule

1. At grab start, capture one snapshot: stroke list, order, count, `base`, `drawn` and stroke ID. Build `InkDepthGrab(drawn, anchor)`. Block stroke-list changes until release or cancel.
2. Preview `final = positions(lift)`.
3. On release, using the same snapshot, set `stored[i] = final[i].z - base[i]` for every sample of the grabbed stroke. This replaces the old value.
4. Never commit `stored += depthOffsets(lift)`. `depthOffsets` is relative to `drawn`, while `stored` may hold a value that the clamp was hiding.

Since `final` is inside the bounds, the redraw clamp does nothing and release equals preview within 1e-5 m.

If later changes to stroke count or XY geometry move `base`, `stored` is kept and `drawn` may clamp. That clamp affects display only: removing the added strokes brings the depth back. The next real depth commit on that stroke replaces the hidden excess with what the user saw. Other strokes are not rewritten. Pinning layers per stroke was not chosen, because it changes the accepted layering for all artwork.

### No-op, Undo and lifecycle

- No-op: compare `final[i].z` with `drawn[i]` at grab start. If no sample differs by more than the chosen epsilon (1 mm suggested), leave `stored` unchanged and push no Undo entry. Do not compare with raw `stored`: a hidden excess would look like an edit.
- `FreeInkState.hasMeaningfulGeometryChange` compares XY only, so it would drop every depth edit. The history check must compare the depth channel as well as XY.
- Undo currently restores a list of `InkStroke`. The channel must be part of that immutable stroke data, so one Undo restores XY and depth together, including the exact raw `stored` values. One release makes one entry. Cancel discards the preview and changes nothing.
- Reset clears strokes, channels, history, entry snapshot and colliders.
- `FreeInkEntrySnapshot` is captured only on entry, and `applyEnteredArtwork` skips a revision it has already drawn. A depth commit must raise the revision and refresh the entry snapshot from the canonical list. Otherwise the release is not drawn, or Return followed by re-entry loses it.
- 2D edits keep the sample count, so the channel stays aligned. They can change `base` through the bow, so redraw from the new `base`. Compaction happens only while drawing, before a channel exists.

### Worked check

Short mark, three samples equally spaced over 0.04 paper metres, index 0, so all weights are 1. Values are world z in metres for samples 0, 1 and 2. The bow at sample 1 is 0.085 * 0.04 / 0.06 = 0.0567.

| Step | base | stored | drawn |
| --- | --- | --- | --- |
| One stroke, push -5 | -2.2500, -2.1933, -2.2500 | -0.5500, -0.5500, -0.5500 | -2.8000, -2.7433, -2.8000 |
| Add eight strokes, layer -0.24 | -2.4900, -2.4333, -2.4900 | unchanged | -2.8000, -2.8000, -2.8000 |

| Grab in the nine-stroke state | Preview, all samples | New stored | Release, all samples |
| --- | --- | --- | --- |
| +0.10 | -2.7000 | -0.2100, -0.2667, -0.2100 | -2.7000 |
| +0.10 again | -2.6000 | -0.1100, -0.1667, -0.1100 | -2.6000 |
| -0.10, unclamped reverse | -2.7000 | -0.2100, -0.2667, -0.2100 | -2.7000 |

The rejected additive rule stores -0.45 after the first +0.10 and releases at -2.8000 for all samples. After the second it stores -0.35 and releases at -2.8000, -2.7833, -2.8000. Both previews showed -2.7000.

No-op from the nine-stroke state: a zero lift gives `final` = `drawn` = -2.8000. `stored` stays -0.5500 and no history is added. Removing the eight strokes then returns -2.8000, -2.7433, -2.8000.

The integrator should turn these tables into JVM tests against the real channel, plus one long stroke with partial weights, checking x, y and z at every sample.

## Known limitations

- L1, saturation: any sample with nonzero weight can stop the region, however small its weight. After a pull to a bound, grabbing a nearby sample can give zero lift toward that bound, although the new anchor is not at it. Motion away still works. Show a limit cue; do not present this as a missed grab.
- L2, front appearance: only spine centres keep their front projection. Tube radius is constant in metres, so front width scales with 1 / distance. From the artwork plane it is about 1.36 times wider at the near bound and 0.80 times at the far bound. The tube builder also switches its reference axis at tangent z 0.9. A 0.60 m lift over the smallest 0.10 paper metre radius can reach about 0.98, so a visible twist is possible.
- L3, state: today Undo comparison covers XY only, and the entry snapshot has no depth. Both must be extended as described above.

## Runtime gates (all NOT RUN)

| Gate | Pass condition |
| --- | --- |
| G1 target | Before integration, log `targetEntity`, the drag-start position, `interactionKind` and the mapped stroke and sample. They match the intended target at both ends, the middle, a crossing of two strokes and a self-crossing. |
| G2 depth | Before integration, summed `dragAmount.z` has the correct sign in both directions, using the recipe above. |
| G3 release | No snap-back between preview and release, including after adding strokes to a stroke at its limit. |
| G4 lifecycle | Undo, Reset, cancel, Return and re-entry behave as specified. |
| G5 legibility | Depth reads clearly from an oblique view. Front width change and any twist are acceptable. |

If G2 fails in the simulator, stop. The PM chooses a fallback before anyone builds one.

Deferred: gesture lifetime, colliders, highlight, state, history, serialization, mesh updates and all live validation.
