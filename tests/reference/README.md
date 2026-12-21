# IW-03 independent geometry cases

Frozen, hand-derived geometry cases and an independent checker. They exist to catch a plausible but wrong projection before it reaches the renderer.

## Files

| File | Content |
| --- | --- |
| `geometry_cases.json` | Constants, the grid assumption and the valid stroke cases with expected `ink`, `front`, `ridge` and, where observers are named, `observer` values. |
| `invalid_cases.json` | Invalid stroke inputs, each with `expected: "reject"`, its rule source and its reason. |
| `check_geometry.py` | Independent checker. Python 3 standard library only. It imports nothing from `tools/` or application code. |
| `compare_reference.py` | Post-freeze comparison of the frozen cases with the existing reference functions under `tools/`. Written after commit 1. |
| `README.md` | This file. |

## Units and constants

All values are in metres. The paper plane is z = D = 2, width 1, x in [-0.5, 0.5], y up. The reference eye is E = (0, 0.3, 0) and the second projection center is L = (0, -0.3, 0). Axial depth d is in [0, 0.4].

For a point (x, y) at depth d, with s = (D - d)/D:

- ink P = (x·s, 0.3 + (y - 0.3)·s, D - d)
- front = (x, y), where the ray E→P meets z = D
- ridge = (x, y + 0.6·d/(D - d)), where the ray L→P meets z = D
- observer: for a test-only observer O = (ox, 0.3, 0), the ray O→P meets z = D at (x - ox·d/(D - d), y, D). The sign matters: for ox > 0 and d > 0 the intersection has a smaller x. At d = 0 it equals (x, y, D) for every observer.

`front` and `ridge` are stored as [x, y] on the paper plane. `observer` entries are stored as [x, y, z].

Tolerance is 1e-9 m absolute per coordinate. A nonfinite computed value fails before the tolerance is applied.

The 129-point grid x_i = -0.5 + i/128, i = 0..128, is a test assumption, because the whale sampler was not read. Case `non_grid_peak` uses x = 0.1234, which is off that grid (0.1234·128 = 15.7952).

## Running

From the repository root:

```
python3 tests/reference/check_geometry.py
```

| Exit code | Meaning |
| --- | --- |
| 0 | All checks passed. |
| 1 | A check failed: geometry, structural case check, invalid-case classification, self-test, property sweep, legacy check or the required mutation. |
| 2 | Format error in a case file or fixture. The run stops before any geometry check. |

Options `--valid PATH`, `--invalid PATH` and `--fixture PATH` point the checker at other copies, for example a hand-broken copy outside the repository, to observe exit 2.

## Worked example

Case `worked_example`, point 0: (0.25, 0.5) at d = 0.4, inside the two-point stroke [(0.25, 0.5), (-0.25, 0.1)] with depths [0.4, 0.2].

1. s = (2 - 0.4)/2 = 0.8.
2. Ink = (0.25·0.8, 0.3 + (0.5 - 0.3)·0.8, 2 - 0.4) = (0.2, 0.46, 1.6).
3. Ray E→P meets z = 2 at parameter t = 2/1.6 = 1.25. x = 1.25·0.2 = 0.25. y = 0.3 + 1.25·(0.46 - 0.3) = 0.5. z = 1.25·1.6 = 2. Front = (0.25, 0.5).
4. Ray L→P with the same t: x = 1.25·0.2 = 0.25. y = -0.3 + 1.25·(0.46 + 0.3) = -0.3 + 0.95 = 0.65. z = 2. Ridge = (0.25, 0.65).
5. Ridge rise = 0.65 - 0.5 = 0.15 = 0.6·0.4/1.6, as the contract states.
6. Each computed coordinate must be within 1e-9 m absolute of the stored value.

The same point appears in `observer_parallax`. For O = (0.2, 0.3, 0) the intersection is (0.25 - 0.2·0.4/1.6, 0.5, 2) = (0.2, 0.5, 2), 0.05 toward smaller x than for O = (0, 0.3, 0).

## Deliberate error

The checker applies the `mirrored_x` mutation (x replaced by -x) to its own computation only and must see at least one frozen valid case fail. If the mutation is not detected, the checker exits 1. A negative control on an in-memory document with all x = 0 must report "not detected".

## Legacy fixture check

The checker reads `fixtures/ridges.json` read-only and reports it in a separate `legacy` section. Heights h = 0, 0.3 and 0.6 map to axial depths d = h·D/(0.6 + h) = 0, 2/3 and 1. Ink at (`paper_x`, 0) is compared with `thread_xyz` at 1e-9. Depth 0 lies inside the [0, 0.4] stroke domain. Only depths 2/3 and 1 exceed the 0.4 stroke limit, on purpose. This is a separate legacy check: these rows are not stroke cases, and no depth is clamped or the limit relaxed.

## Invalid inputs

Nonfinite values are stored as the strings `"NaN"`, `"Infinity"` and `"-Infinity"`, and only inside `points` and `depths` of invalid cases. Any other string there, such as `"nan"`, and any string in a valid case is a format error (exit 2). Bare `NaN`, `Infinity` or `-Infinity` literals and numbers that overflow to infinity, such as `1e999`, are also format errors.

Classification by this checker does not establish Kotlin behavior; verification belongs to IW-01 review.

## Comparison with existing reference functions

From the repository root:

```
python3 tests/reference/compare_reference.py
```

The script first runs `check_geometry.py`. If the checker does not exit 0, the script stops and returns the checker's code, so a format error still exits 2. It then runs an in-memory comparison self-check and compares `ink`, `front` and `ridge` for every point of every step of every valid case against existing reference functions, at 1e-9 m absolute. Last, it runs the supplementary `observer` and legacy comparisons. Every performed supplementary comparison counts: a mismatch or a reference error fails the run.

| Exit code | Meaning |
| --- | --- |
| 0 | Every mandatory comparison was made and agreed, every performed supplementary comparison (`observer`, legacy) agreed, and the self-check passed. |
| 1 | A mandatory or supplementary comparison failed, a mandatory comparison was missing or unsupported, zero mandatory comparisons were made, an import failed, the legacy fixture was unreadable or had no rows, or the self-check failed. |
| checker's code | The checker exited nonzero; its code propagates first (2 for a format error). |

The self-check confirms that an empty case list and a missing `ridge` adapter fail, that a complete case passes, and that two regressions fail the final verdict: substituting the upper eye for the sideways observer during projection, and a legacy `thread` that returns [paper_x, 0, 2].

Reference functions reused, with shape-only adapters (tuple to list, slicing):

| Field | Function |
| --- | --- |
| `ink` | `tools/verify_whale.py` `lift(x, y, depth)` |
| `front` | `tools/verify_lights.py` `project(light, point)` with `light = upper`, applied to `lift(x, y, depth)` |
| `ridge` | `tools/verify_whale.py` `linked_ridge(x, y, depth)` |
| `observer` (supplementary) | `tools/verify_lights.py` `project(light, point)` with the observer as origin, applied to `lift(x, y, depth)` |
| legacy (supplementary) | `tools/verify_lights.py` `thread(x, h)` compared with `thread_xyz` |

No new solver is written. `tools/preflight.py` is not imported. A supplementary check prints `NOT COMPARED: <reason>` only when it genuinely cannot run: the reference function is unavailable, or no valid case defines observers. NOT COMPARED never masks a mismatch, and mandatory checks may never use it. The script never writes to any file.

The two existing suites run separately from the repository root:

```
python3 tools/verify_lights.py
python3 tools/verify_whale.py
```

## Evidence scope

These checks and the comparison are coordinate evidence only. They cover no emulator, input, rendering, stereo, persistence or performance behavior.

## Freeze statement

The predictions in `geometry_cases.json` and `invalid_cases.json` were derived by hand from the contract in `Inkweaver_Kotlin_Kickoff.md`, `docs/tasks/IW-03.md` and `fixtures/ridges.json`. They and `check_geometry.py` were written before any content under `tools/` or any implementation code was read, and were committed in commit 1 `9f1395e7561f4c6277d437fa12b4420653ae00c8`. Both JSON files and the predictions are unchanged since that commit. In Rework R1 only the legacy note text in `check_geometry.py` was corrected, with no logic change. `compare_reference.py` was written after commit 1, once `tools/` had been inspected, and was corrected in Rework R1.
