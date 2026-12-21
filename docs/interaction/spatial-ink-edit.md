# Spatial ink depth edit: adapter note (IW-08A)

Scope: feasibility and isolated math for pulling a local portion of an entered ink stroke toward or away from the fixed reference eye. This is not a live interaction. Nothing here has been exercised on an emulator or headset.

`<vault>` is the installed `<PICO_SDK_ROOT>/6.3/agent-vault/spatial`. `<emulator>` is `<PICO_SDK_ROOT>/6.3/emulator`, bundle revision 6.3.1. Signatures were read from the resolved Spatial SDK 6.3.4 AARs.

## Decision

| Need | Source | Status |
| --- | --- | --- |
| Which stroke and sample was hit | Native `Scene.rayCast` or `Scene.convexCast` | Documented, NOT TESTED. No raycaster is added. |
| Signed depth motion | Native `detectSpatialDragGesture`, `dragAmount.z` | Documented, NOT TESTED |
| Bounded local depth edit with front silhouette kept | No existing helper | The one gap. Added as `InkDepthGrab`. |

## Native selection

`CollisionCastResult` carries `entity`, `shapeIndex`, `position`, `distance` and `uv0`. For colliders from `ShapeResource.createStaticMesh`, `uv0` is interpolated at the hit triangle (`<vault>/documentation/spatial-sdk_physics_raycast.md`, `<vault>/api-reference/com.pico.spatial.core.ecs.simulation.md`).

- Add one static mesh shape per stroke, in stroke order, to a `CollisionComponent`. `shapeIndex` then identifies the stroke. Keep the shape-to-stroke-ID list from the same entry snapshot, and skip empty strokes in both. The visible mesh can stay combined.
- `FreeInkMeshBuilder` already writes `u = i / (n - 1)` on tube rings, so the sample index is `round(uv0.x * (n - 1))`. A dot is index 0. `buildInkStrokesMesh(listOf(stroke))` is not a substitute for a per-stroke collider mesh: it would assign the wrong layer depth, because layering depends on index and total.
- `NEAREST` gives the frontmost surface. `convexCast` with a small sphere gives a brush radius in metres.
- The entity also needs an `InteractableComponent`, or gestures never target it.

Limits: a ray that starts inside a collider does not report it. The SDK advises against static mesh colliders for moving objects, so rebuild the collider on release, not per frame. If a live check shows `shapeIndex` or `uv0` is not usable here, a pure spine selector becomes a justified follow-up.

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
- If `dragAmount.z` stays zero, the fallback is an explicit depth control that feeds the same `advance` call. That is a product decision for the PM.

## Frozen interface

`InkDepthGrab(baseline: List<Vec3>, anchorIndex: Int)` is an immutable value for one grab.

| Member | Meaning |
| --- | --- |
| `minLift`, `maxLift` | Reachable signed lift in metres. Positive raises world z, toward the eye. |
| `advance(lift, step)` | Next lift, clamped to the reachable range. A nonfinite step is ignored. |
| `depthOffsets(lift)` | Suggested world-z offset per sample, in sample order. |
| `positions(lift)` | Suggested spine, in sample order. |

Supplied by the renderer: the ordered spine actually drawn, from `FreeInkSpatialMapping.mapStrokeTo3DSpine`, in artwork space at full entry. During the entry transition the artwork group is scaled, so do not grab until it completes. Supplied by input: the anchor index and Z steps in metres.

Rules:

- Lift is axial world z, not distance along the ray. Each moved sample slides along its own ray from `REFERENCE_EYE_WORLD`.
- Falloff follows the existing 2D edit: raised cosine over paper arc length, radius 35 percent of stroke length within 0.10 to 0.24 m, rigid under 0.08 m. Arc length is measured on the front silhouette, so earlier depth edits do not change the footprint. Self-crossing parts far along the stroke stay still.
- Saturation: the lift stops when the first influenced sample reaches `MIN_WORLD_Z` or `MAX_WORLD_Z`. The whole region stops together, so it is never flattened. The anchor can therefore stop short of the bound. Reversal responds at once, because excess motion is not stored.
- Invalid baselines (empty, nonfinite, outside the depth bounds) and anchors throw `IllegalArgumentException`.
- Front projection tolerance is 1e-5 m on the nominal artwork plane.

## Integration plan

1. Add a per-sample depth offset channel to the canonical stroke, default zero. Apply it in `mapStrokeTo3DSpine` before the existing clamp. Store offsets, not absolute z, because layer depth changes with stroke count.
2. On grab, fix the stroke ID and anchor and build one `InkDepthGrab`. On each drag event call `advance`, then preview `positions`. Do not reselect during a grab.
3. On release, add `depthOffsets(lift)` to the stored channel and push one Undo entry. Skip the entry for a no-op. On cancel, discard.
4. Undo restores the previous channel. Reset clears it. Return and re-entry keep it.
5. 2D edits keep the sample count, so the channel survives them. Compaction happens only while drawing, before any channel exists.

Deferred: gesture lifetime, colliders, highlight, state, history, serialization, mesh updates and all live validation. The front silhouette guarantee covers spine centres seen from the reference eye. Tube thickness is constant in metres, so lifted ink looks slightly thicker from the front, as existing layering already does.
