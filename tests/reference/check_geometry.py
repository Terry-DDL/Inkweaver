#!/usr/bin/env python3
"""Independent IW-03 geometry checker.

Written from the contract in Inkweaver_Kotlin_Kickoff.md before any verifier
or implementation code was read. Python 3 standard library only. Nothing is
imported from tools/ or from application code.

Exit codes:
  0  every check passed
  1  a check failed
  2  a format error in a case file or the fixture (no geometry is checked)

Sections, in run order (see design.md "Architecture"):
  loading and schema validation  (this file, task 3.1)
  geometry, comparison and case checks, invalid classification  (task 3.2)
  format self-tests  (task 3.3)
  fixed-seed property sweep  (task 3.4)
  legacy fixture check  (task 3.5)
  mutation check and exit-code rules  (task 3.6)
"""

import argparse
import contextlib
import io
import json
import math
import random
import sys
from pathlib import Path

# ---------------------------------------------------------------------------
# Contract constants (metres)
# ---------------------------------------------------------------------------

D = 2.0
PAPER_WIDTH = 1.0
X_RANGE = (-0.5, 0.5)
E = (0.0, 0.3, 0.0)
L = (0.0, -0.3, 0.0)
TOL = 1e-9
MAX_DEPTH = 0.4

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parents[1]
DEFAULT_VALID = SCRIPT_DIR / "geometry_cases.json"
DEFAULT_INVALID = SCRIPT_DIR / "invalid_cases.json"
DEFAULT_FIXTURE = REPO_ROOT / "fixtures" / "ridges.json"

VALID_FORMAT = "inkweaver.iw03.geometry_cases.v1"
INVALID_FORMAT = "inkweaver.iw03.invalid_cases.v1"

# String markers for nonfinite values. Decoded only in points and depths of
# invalid cases.
MARKERS = {"NaN": float("nan"), "Infinity": float("inf"), "-Infinity": float("-inf")}

# Reason strings produced by classify_stroke (task 3.2).
REASONS = (
    "fewer than 2 points",
    "length mismatch",
    "nonfinite coordinate",
    "nonfinite depth",
    "depth below 0",
    "depth above 0.4",
)

CONTRACT_RULE_SOURCE = "contract (depth range)"
IW01_RULE_PREFIX = "IW-01 input definition ("

IW01_NOTE = (
    "Classification by this checker does not establish Kotlin behavior; "
    "verification belongs to IW-01 review."
)

# Exact top-level constants of geometry_cases.json. Strings that are purely
# descriptive are listed separately and only need to be non-empty strings.
VALID_CONSTANTS = {
    "format": VALID_FORMAT,
    "units": "metres",
    "paper_z": D,
    "paper_width": PAPER_WIDTH,
    "x_range": list(X_RANGE),
    "reference_eye": list(E),
    "second_center": list(L),
    "depth_range": [0.0, MAX_DEPTH],
    "tolerance_m": TOL,
    "tolerance_kind": "absolute per coordinate",
}
VALID_TEXT_KEYS = ("grid_assumption", "front_ridge_form", "observer_form")
VALID_TOP_KEYS = set(VALID_CONSTANTS) | set(VALID_TEXT_KEYS) | {"cases"}
VALID_CASE_KEYS = {"id", "description", "observers", "steps"}
VALID_STEP_KEYS = {"label", "points", "depths", "expected"}
EXPECTED_SIZES = {"ink": 3, "front": 2, "ridge": 2}

INVALID_CONSTANTS = {
    "format": INVALID_FORMAT,
    "units": "metres",
    "markers": ["NaN", "Infinity", "-Infinity"],
}
INVALID_TOP_KEYS = set(INVALID_CONSTANTS) | {"note", "cases"}
INVALID_CASE_KEYS = {
    "id", "description", "points", "depths", "expected", "rule_source", "reason",
}


# ---------------------------------------------------------------------------
# Loading and schema validation
# ---------------------------------------------------------------------------


class FormatError(Exception):
    """Case-file defect. Carries file, case id and field path."""

    def __init__(self, problem, source=None, case_id=None, path=None):
        self.problem = problem
        self.source = source
        self.case_id = case_id
        self.path = path
        super().__init__(str(self))

    def __str__(self):
        parts = ["FORMAT ERROR", self.source or "<unknown file>"]
        if self.case_id is not None:
            parts.append(str(self.case_id))
        if self.path:
            parts.append(self.path)
        return " ".join(parts) + ": " + self.problem


def reject_constant(name):
    """parse_constant hook. Raises FormatError for NaN, Infinity, -Infinity."""
    raise FormatError("nonfinite literal " + name)


def _reject_duplicate_keys(pairs):
    """object_pairs_hook. A repeated key would silently hide the first value."""
    result = {}
    for key, value in pairs:
        if key in result:
            raise FormatError("duplicate key " + json.dumps(key))
        result[key] = value
    return result


def load_json_text(text, source):
    """json.loads with parse_constant=reject_constant; JSONDecodeError -> FormatError."""
    try:
        return json.loads(
            text,
            parse_constant=reject_constant,
            object_pairs_hook=_reject_duplicate_keys,
        )
    except FormatError as err:
        err.source = source
        raise
    except json.JSONDecodeError as err:
        raise FormatError(
            "line %d, column %d, %s" % (err.lineno, err.colno, err.msg), source
        ) from None


def load_json_file(path):
    """Read a file and parse it under the same rules. OSError -> FormatError."""
    source = str(path)
    try:
        text = Path(path).read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        raise FormatError("cannot read", source) from None
    return load_json_text(text, source)


class _Ctx:
    """Error context: file name and current case id."""

    def __init__(self, source):
        self.source = source
        self.case_id = None

    def fail(self, path, problem):
        raise FormatError(problem, self.source, self.case_id, path)


def _type_name(value):
    if value is None:
        return "null"
    if isinstance(value, bool):
        return "boolean"
    if isinstance(value, (int, float)):
        return "number"
    if isinstance(value, str):
        return "string"
    if isinstance(value, list):
        return "list"
    if isinstance(value, dict):
        return "object"
    return type(value).__name__


def _number(ctx, value, path, allow_markers=False):
    """Return a finite float, or a decoded marker when allow_markers is set."""
    if isinstance(value, str):
        if allow_markers:
            if value in MARKERS:
                return MARKERS[value]
            ctx.fail(path, "unknown marker " + json.dumps(value))
        if value in MARKERS:
            ctx.fail(path, "marker " + json.dumps(value) + " not allowed here")
        ctx.fail(path, "expected number, got string " + json.dumps(value))
    # bool is a subclass of int in Python, so it is excluded explicitly.
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        ctx.fail(path, "expected number, got " + _type_name(value))
    result = float(value)
    if not math.isfinite(result):
        # For example 1e999, which json parses as infinity.
        ctx.fail(path, "nonfinite number")
    return result


def _vector(ctx, value, path, size, allow_markers=False):
    if not isinstance(value, list):
        ctx.fail(path, "expected list of %d numbers, got %s" % (size, _type_name(value)))
    if len(value) != size:
        ctx.fail(path, "expected %d numbers, got %d" % (size, len(value)))
    return [
        _number(ctx, v, "%s[%d]" % (path, i), allow_markers) for i, v in enumerate(value)
    ]


def _list(ctx, value, path, non_empty=False):
    if not isinstance(value, list):
        ctx.fail(path, "expected list, got " + _type_name(value))
    if non_empty and not value:
        ctx.fail(path, "empty " + path.rsplit(".", 1)[-1])
    return value


def _object(ctx, value, path, keys):
    """Require an object with exactly the given keys."""
    if not isinstance(value, dict):
        ctx.fail(path, "expected object, got " + _type_name(value))
    for key in sorted(keys):
        if key not in value:
            ctx.fail(_join(path, key), "missing field")
    for key in value:
        if key not in keys:
            ctx.fail(_join(path, key), "unknown key")
    return value


def _string(ctx, value, path, non_empty=False):
    if not isinstance(value, str):
        ctx.fail(path, "expected string, got " + _type_name(value))
    if non_empty and not value.strip():
        ctx.fail(path, "empty string")
    return value


def _join(path, key):
    return key if not path else path + "." + key


def _check_constants(ctx, doc, constants):
    """Top-level constants must equal the contract values exactly."""
    for key, want in constants.items():
        got = doc[key]
        if isinstance(want, str):
            _string(ctx, got, key)
            if got != want:
                ctx.fail(key, "expected " + json.dumps(want))
        elif isinstance(want, list) and all(isinstance(w, str) for w in want):
            _list(ctx, got, key)
            if got != want:
                ctx.fail(key, "expected " + json.dumps(want))
        elif isinstance(want, list):
            values = _vector(ctx, got, key, len(want))
            if values != want:
                ctx.fail(key, "expected " + json.dumps(want))
        else:
            if _number(ctx, got, key) != want:
                ctx.fail(key, "expected " + json.dumps(want))


def _early_case_id(ctx, case, path):
    """Name the case by its id before the key check when the id is usable.

    Falls back to the positional path when the case is not an object or its
    id is missing or not a non-empty string.
    """
    value = case.get("id") if isinstance(case, dict) else None
    ctx.case_id = value if isinstance(value, str) and value.strip() else path


def _case_id(ctx, case, path, seen):
    # Errors in the id itself name the positional path, so the field is just "id".
    ctx.case_id = path
    value = case["id"]
    if not isinstance(value, str) or not value.strip():
        ctx.fail("id", "expected non-empty string")
    if value in seen:
        ctx.fail("id", "duplicate case id " + json.dumps(value))
    seen.add(value)
    ctx.case_id = value
    return value


def validate_valid_doc(doc, source):
    """Schema check of geometry_cases.json. Raises FormatError on the first defect.

    Returns a normalized copy in which every number is a float.
    """
    ctx = _Ctx(source)
    _object(ctx, doc, "", VALID_TOP_KEYS)
    _check_constants(ctx, doc, VALID_CONSTANTS)
    for key in VALID_TEXT_KEYS:
        _string(ctx, doc[key], key, non_empty=True)
    cases = _list(ctx, doc["cases"], "cases", non_empty=True)

    out = {key: doc[key] for key in VALID_CONSTANTS}
    out.update({key: doc[key] for key in VALID_TEXT_KEYS})
    out["cases"] = []
    seen = set()
    for ci, case in enumerate(cases):
        cpath = "cases[%d]" % ci
        _early_case_id(ctx, case, cpath)
        _object(ctx, case, cpath, VALID_CASE_KEYS)
        case_id = _case_id(ctx, case, cpath, seen)
        description = _string(ctx, case["description"], "description")
        observers = [
            _vector(ctx, o, "observers[%d]" % oi, 3)
            for oi, o in enumerate(_list(ctx, case["observers"], "observers"))
        ]
        steps = _list(ctx, case["steps"], "steps", non_empty=True)
        out_steps = []
        for si, step in enumerate(steps):
            out_steps.append(_valid_step(ctx, step, "steps[%d]" % si, len(observers)))
        out["cases"].append(
            {"id": case_id, "description": description,
             "observers": observers, "steps": out_steps}
        )
    return out


def _valid_step(ctx, step, spath, n_observers):
    _object(ctx, step, spath, VALID_STEP_KEYS)
    label = _string(ctx, step["label"], spath + ".label")
    raw_points = _list(ctx, step["points"], spath + ".points")
    raw_depths = _list(ctx, step["depths"], spath + ".depths")
    raw_expected = _list(ctx, step["expected"], spath + ".expected")
    points = [
        _vector(ctx, p, "%s.points[%d]" % (spath, i), 2) for i, p in enumerate(raw_points)
    ]
    depths = []
    for i, d in enumerate(raw_depths):
        dpath = "%s.depths[%d]" % (spath, i)
        value = _number(ctx, d, dpath)
        if not 0.0 <= value <= MAX_DEPTH:
            ctx.fail(dpath, "depth %r outside [0, %r]" % (value, MAX_DEPTH))
        depths.append(value)
    if len(points) < 2:
        ctx.fail(spath + ".points", "valid stroke needs at least 2 points")
    if not len(points) == len(depths) == len(raw_expected):
        ctx.fail(
            spath,
            "points, depths and expected lengths differ (%d, %d, %d)"
            % (len(points), len(depths), len(raw_expected)),
        )
    keys = set(EXPECTED_SIZES) | ({"observer"} if n_observers else set())
    expected = []
    for i, entry in enumerate(raw_expected):
        epath = "%s.expected[%d]" % (spath, i)
        _object(ctx, entry, epath, keys)
        item = {
            field: _vector(ctx, entry[field], epath + "." + field, size)
            for field, size in EXPECTED_SIZES.items()
        }
        if n_observers:
            opath = epath + ".observer"
            raw_obs = _list(ctx, entry["observer"], opath)
            if len(raw_obs) != n_observers:
                ctx.fail(opath, "expected %d intersections, got %d"
                         % (n_observers, len(raw_obs)))
            item["observer"] = [
                _vector(ctx, o, "%s[%d]" % (opath, k), 3) for k, o in enumerate(raw_obs)
            ]
        expected.append(item)
    return {"label": label, "points": points, "depths": depths, "expected": expected}


def _rule_source(ctx, value, path):
    _string(ctx, value, path)
    if value == CONTRACT_RULE_SOURCE:
        return value
    if (value.startswith(IW01_RULE_PREFIX) and value.endswith(")")
            and len(value) > len(IW01_RULE_PREFIX) + 1):
        return value
    ctx.fail(path, "expected %s or %s...)" % (
        json.dumps(CONTRACT_RULE_SOURCE), json.dumps(IW01_RULE_PREFIX)))


def validate_invalid_doc(doc, source):
    """Schema check of invalid_cases.json; decodes string markers in points/depths only.

    Returns a normalized copy with markers decoded to nonfinite floats. Point
    and depth counts are not checked here, because wrong counts are the
    invalid inputs under test.
    """
    ctx = _Ctx(source)
    _object(ctx, doc, "", INVALID_TOP_KEYS)
    _check_constants(ctx, doc, INVALID_CONSTANTS)
    _string(ctx, doc["note"], "note", non_empty=True)
    cases = _list(ctx, doc["cases"], "cases", non_empty=True)

    out = {key: doc[key] for key in INVALID_CONSTANTS}
    out["note"] = doc["note"]
    out["cases"] = []
    seen = set()
    for ci, case in enumerate(cases):
        cpath = "cases[%d]" % ci
        _early_case_id(ctx, case, cpath)
        _object(ctx, case, cpath, INVALID_CASE_KEYS)
        case_id = _case_id(ctx, case, cpath, seen)
        description = _string(ctx, case["description"], "description")
        points = [
            _vector(ctx, p, "points[%d]" % i, 2, allow_markers=True)
            for i, p in enumerate(_list(ctx, case["points"], "points"))
        ]
        depths = [
            _number(ctx, d, "depths[%d]" % i, allow_markers=True)
            for i, d in enumerate(_list(ctx, case["depths"], "depths"))
        ]
        expected = _string(ctx, case["expected"], "expected")
        if expected != "reject":
            ctx.fail("expected", 'expected "reject"')
        rule_source = _rule_source(ctx, case["rule_source"], "rule_source")
        reason = _string(ctx, case["reason"], "reason")
        if reason not in REASONS:
            ctx.fail("reason", "unknown reason " + json.dumps(reason))
        out["cases"].append(
            {"id": case_id, "description": description, "points": points,
             "depths": depths, "expected": expected,
             "rule_source": rule_source, "reason": reason}
        )
    return out


def load_documents(valid_text, invalid_text, valid_source, invalid_source):
    """Parse and validate both case files. Raises FormatError on the first defect."""
    valid_doc = validate_valid_doc(load_json_text(valid_text, valid_source), valid_source)
    invalid_doc = validate_invalid_doc(
        load_json_text(invalid_text, invalid_source), invalid_source
    )
    return valid_doc, invalid_doc


# ---------------------------------------------------------------------------
# Geometry (contract formulas and ray-plane intersection)
# ---------------------------------------------------------------------------

MANDATORY_FIELDS = ("ink", "front", "ridge")

# Mutation names accepted by compute_point; None is the correct computation.
# mirrored_x (required, design "Mutations") uses -x in place of x.
# run_mutations checks that the frozen cases detect it.
MUTATIONS = ("mirrored_x",)


def ink(x, y, d):
    """Contract ink point: (x*s, 0.3 + (y - 0.3)*s, D - d), s = (D - d)/D."""
    s = (D - d) / D
    return (x * s, E[1] + (y - E[1]) * s, D - d)


def intersect_paper(origin, p):
    """Point where the ray origin->p meets z = D. t = (D - oz)/(pz - oz).

    A ray parallel to the paper has no intersection; the result is then
    nonfinite so that compare_vectors reports it before any tolerance.
    """
    ox, oy, oz = origin
    px, py, pz = p
    dz = pz - oz
    if dz == 0.0:
        nan = float("nan")
        return (nan, nan, nan)
    t = (D - oz) / dz
    return (ox + t * (px - ox), oy + t * (py - oy), oz + t * dz)


def compute_point(x, y, d, observers=(), mutation=None):
    """Returns {"ink": [3], "front": [2], "ridge": [2], "observer": [[3], ...],
    "paper_z": [front z, ridge z]}.

    front and ridge come from intersect_paper(E, P) and intersect_paper(L, P).
    Their z must equal D within TOL; callers compare "paper_z" with [D, D].
    The mutation argument selects a deliberate error (see run_mutations);
    None is the correct computation.
    """
    if mutation is not None and mutation not in MUTATIONS:
        raise ValueError("unknown mutation %r" % (mutation,))
    if mutation == "mirrored_x":
        x = -x
    p = ink(x, y, d)
    front = intersect_paper(E, p)
    ridge = intersect_paper(L, p)
    return {
        "ink": list(p),
        "front": [front[0], front[1]],
        "ridge": [ridge[0], ridge[1]],
        "observer": [list(intersect_paper(tuple(o), p)) for o in observers],
        "paper_z": [front[2], ridge[2]],
    }


def compare_vectors(computed, expected):
    """None if equal within TOL; 'nonfinite' if any computed value is not finite
    (checked first); otherwise 'mismatch'."""
    if any(not math.isfinite(c) for c in computed):
        return "nonfinite"
    if len(computed) != len(expected):
        return "mismatch"
    if any(abs(c - e) > TOL for c, e in zip(computed, expected)):
        return "mismatch"
    return None


def classify_stroke(points, depths):
    """Empty list for a valid stroke; otherwise the reasons from REASONS."""
    reasons = []
    if len(points) < 2:
        reasons.append("fewer than 2 points")
    if len(points) != len(depths):
        reasons.append("length mismatch")
    if any(not math.isfinite(v) for p in points for v in p):
        reasons.append("nonfinite coordinate")
    if any(not math.isfinite(d) for d in depths):
        reasons.append("nonfinite depth")
    finite = [d for d in depths if math.isfinite(d)]
    if any(d < 0.0 for d in finite):
        reasons.append("depth below 0")
    if any(d > MAX_DEPTH for d in finite):
        reasons.append("depth above 0.4")
    return reasons


# ---------------------------------------------------------------------------
# Counts
# ---------------------------------------------------------------------------


class Counts:
    """Compared, failed and unsupported counts keyed by case id and field,
    plus named check failures. One instance per section."""

    def __init__(self, section, verbose=True):
        self.section = section
        self.verbose = verbose
        self.fields = {}  # (case id, field) -> [compared, failed, unsupported]
        self.failures = []

    def record(self, case_id, field, ok):
        entry = self.fields.setdefault((case_id, field), [0, 0, 0])
        entry[0] += 1
        if not ok:
            entry[1] += 1

    def fail(self, message):
        self.failures.append(message)
        if self.verbose:
            print("FAIL " + message)

    def compared(self, field=None):
        return sum(v[0] for (c, f), v in self.fields.items() if field in (None, f))

    def failed(self, field=None):
        return sum(v[1] for (c, f), v in self.fields.items() if field in (None, f))

    @property
    def ok(self):
        return not self.failures and self.failed() == 0

    def print_report(self):
        for (case_id, field), (n, bad, unsup) in self.fields.items():
            line = "%s %s compared=%d failed=%d" % (case_id, field, n, bad)
            if unsup:
                line += " unsupported=%d" % unsup
            print(line)
        print("%s totals: compared=%d failed=%d check failures=%d -> %s"
              % (self.section, self.compared(), self.failed(), len(self.failures),
                 "PASS" if self.ok else "FAIL"))


def _fmt(values):
    return "[" + ", ".join(repr(v) for v in values) + "]"


# ---------------------------------------------------------------------------
# Valid cases
# ---------------------------------------------------------------------------


def run_valid_cases(doc, mutation=None, verbose=True):
    """Recompute every valid case, compare with the frozen expectations and
    run the case-specific structural checks."""
    counts = Counts("valid", verbose)
    required = 0  # points times steps, summed over all cases
    for case in doc["cases"]:
        cid = case["id"]
        observers = case["observers"]
        for si, step in enumerate(case["steps"]):
            reasons = classify_stroke(step["points"], step["depths"])
            if reasons:
                counts.fail("%s step %d: stored valid stroke classifies as invalid %s"
                            % (cid, si, reasons))
            required += len(step["points"])
            for pi, ((x, y), d, exp) in enumerate(
                    zip(step["points"], step["depths"], step["expected"])):
                got = compute_point(x, y, d, observers, mutation)
                fields = [(f, got[f], exp[f]) for f in MANDATORY_FIELDS]
                fields.append(("paper_z", got["paper_z"], [D, D]))
                for k, (o_got, o_exp) in enumerate(
                        zip(got["observer"], exp.get("observer", []))):
                    fields.append(("observer[%d]" % k, o_got, o_exp))
                for field, computed, expected in fields:
                    problem = compare_vectors(computed, expected)
                    counts.record(cid, field, problem is None)
                    if problem == "nonfinite":
                        counts.fail("%s step %d point %d %s: nonfinite computed value"
                                    % (cid, si, pi, field))
                    elif problem:
                        delta = max(abs(c - e) for c, e in zip(computed, expected))
                        counts.fail("%s step %d point %d %s: expected %s computed %s "
                                    "max delta %r" % (cid, si, pi, field, _fmt(expected),
                                                      _fmt(computed), delta))
    _check_counts(counts, required)
    _structural_checks(doc, counts, mutation)
    return counts


def _check_counts(counts, required):
    total = counts.compared()
    if total == 0:
        counts.fail("counts: valid compared=0")
    for field in MANDATORY_FIELDS:
        n = counts.compared(field)
        if n < required:
            counts.fail("counts: valid %s compared=%d, required points x steps=%d"
                        % (field, n, required))


def _find_case(doc, counts, case_id):
    for case in doc["cases"]:
        if case["id"] == case_id:
            return case
    counts.fail("%s: case not found" % case_id)
    return None


def _structural_checks(doc, counts, mutation):
    _check_non_grid_peak(doc, counts)
    _check_reset_identity(doc, counts)
    _check_repeated_points(doc, counts, mutation)
    _check_observer_parallax(doc, counts, mutation)
    _check_not_mirror(doc, counts)
    _check_both_limits(doc, counts, mutation)


def _check_non_grid_peak(doc, counts):
    case = _find_case(doc, counts, "non_grid_peak")
    if case is None:
        return
    step = case["steps"][0]
    if len(step["points"]) < 2:
        counts.fail("non_grid_peak: off-grid point 1 missing")
        return
    x, y = step["points"][1]
    scaled = (x + 0.5) * 128
    nearest = -0.5 + round(scaled) / 128
    if (x * 128).is_integer() or scaled.is_integer() or abs(nearest - x) <= TOL:
        counts.fail("non_grid_peak: point 1 x=%r lies on the 129-point grid" % x)
    if step["depths"][1] <= 0.0:
        counts.fail("non_grid_peak: point 1 is not a peak (depth %r)" % step["depths"][1])
    if step["expected"][1]["front"] != [x, y]:
        counts.fail("non_grid_peak: stored front %s is not exactly the input %s"
                    % (_fmt(step["expected"][1]["front"]), _fmt([x, y])))


def _identity(x, y):
    return {"ink": [x, y, D], "front": [x, y], "ridge": [x, y]}


def _check_reset_identity(doc, counts):
    case = _find_case(doc, counts, "pull_pushback_reset")
    if case is None:
        return
    labels = [s["label"] for s in case["steps"]]
    if labels != ["pull", "pushback", "reset"]:
        counts.fail("pull_pushback_reset: step labels %s, expected pull, pushback, reset"
                    % labels)
    steps = [s for s in case["steps"] if s["label"] == "reset"]
    if not steps:
        counts.fail("pull_pushback_reset: no reset step")
        return
    reset = steps[-1]
    if any(d != 0.0 for d in reset["depths"]):
        counts.fail("pull_pushback_reset: reset depths %s are not all 0"
                    % _fmt(reset["depths"]))
    if any(s["points"] != reset["points"] for s in case["steps"]):
        counts.fail("pull_pushback_reset: steps do not share the same points")
    for pi, ((x, y), exp) in enumerate(zip(reset["points"], reset["expected"])):
        want = _identity(x, y)
        for field in MANDATORY_FIELDS:
            if exp[field] != want[field]:
                counts.fail("pull_pushback_reset: reset point %d %s %s is not identity %s"
                            % (pi, field, _fmt(exp[field]), _fmt(want[field])))


def _check_repeated_points(doc, counts, mutation):
    case = _find_case(doc, counts, "repeated_points")
    if case is None:
        return
    pairs = 0
    for si, step in enumerate(case["steps"]):
        pts, deps, exps = step["points"], step["depths"], step["expected"]
        for i in range(len(pts) - 1):
            if pts[i] != pts[i + 1] or deps[i] != deps[i + 1]:
                continue
            pairs += 1
            (x, y), d = pts[i], deps[i]
            a = compute_point(x, y, d, case["observers"], mutation)
            b = compute_point(x, y, d, case["observers"], mutation)
            for field in MANDATORY_FIELDS:
                if exps[i][field] != exps[i + 1][field]:
                    counts.fail("repeated_points step %d points %d,%d: stored %s differ"
                                % (si, i, i + 1, field))
                if a[field] != b[field]:
                    counts.fail("repeated_points step %d points %d,%d: computed %s differ"
                                % (si, i, i + 1, field))
    if pairs == 0:
        counts.fail("repeated_points: no consecutive equal points with equal depths")


def _check_observer_parallax(doc, counts, mutation):
    case = _find_case(doc, counts, "observer_parallax")
    if case is None:
        return
    obs = case["observers"]
    if len(obs) != 2 or obs[0] != [0.0, 0.3, 0.0] or obs[1][1:] != [0.3, 0.0] \
            or not obs[1][0] > 0.0:
        counts.fail("observer_parallax: observers %s, expected (0, 0.3, 0) and "
                    "(ox > 0, 0.3, 0)" % obs)
        return
    lifted = control = 0
    for si, step in enumerate(case["steps"]):
        for pi, ((x, y), d, exp) in enumerate(
                zip(step["points"], step["depths"], step["expected"])):
            where = "observer_parallax step %d point %d" % (si, pi)
            # Observer independence of ink, front and ridge.
            base = compute_point(x, y, d, (), mutation)
            variants = [compute_point(x, y, d, obs, mutation)]
            variants += [compute_point(x, y, d, [o], mutation) for o in obs]
            for v in variants:
                for field in MANDATORY_FIELDS:
                    if v[field] != base[field]:
                        counts.fail("%s: computed %s depends on the observer list"
                                    % (where, field))
            stored = exp["observer"]
            computed = variants[0]["observer"]
            if d > 0.0:
                lifted += 1
                for label, pair in (("stored", stored), ("computed", computed)):
                    shift = pair[0][0] - pair[1][0]  # O1 x minus O2 x
                    if not (shift > 0.0 and abs(shift - 0.05) <= TOL):
                        counts.fail("%s: %s O2 intersection x is not 0.05 smaller "
                                    "than O1 (O1 - O2 = %r)" % (where, label, shift))
            else:
                control += 1
                if stored[0] != stored[1]:
                    counts.fail("%s: stored zero-depth intersections differ %s %s"
                                % (where, _fmt(stored[0]), _fmt(stored[1])))
                if compare_vectors(computed[0], computed[1]) is not None:
                    counts.fail("%s: computed zero-depth intersections differ %s %s"
                                % (where, _fmt(computed[0]), _fmt(computed[1])))
    if lifted == 0:
        counts.fail("observer_parallax: no point with nonzero depth")
    if control == 0:
        counts.fail("observer_parallax: no zero-depth control point")


def _mirror_entry(entry):
    return {
        "ink": [-entry["ink"][0]] + entry["ink"][1:],
        "front": [-entry["front"][0]] + entry["front"][1:],
        "ridge": [-entry["ridge"][0]] + entry["ridge"][1:],
    }


def _same_expectations(a, b):
    if len(a) != len(b):
        return False
    return all(compare_vectors(ea[f], eb[f]) is None
               for ea, eb in zip(a, b) for f in MANDATORY_FIELDS)


def _check_not_mirror(doc, counts):
    left = _find_case(doc, counts, "left_edit")
    right = _find_case(doc, counts, "right_edit")
    if left is None or right is None:
        return
    for si, (ls, rs) in enumerate(zip(left["steps"], right["steps"])):
        mirrored = [_mirror_entry(e) for e in ls["expected"]]
        # A mirror image reverses point order; same order is checked as well.
        for order, candidate in (("reversed", mirrored[::-1]), ("same", mirrored)):
            if _same_expectations(candidate, rs["expected"]):
                counts.fail("left_edit/right_edit step %d: right_edit is the mirror "
                            "image of left_edit (%s order)" % (si, order))


def _check_both_limits(doc, counts, mutation):
    case = _find_case(doc, counts, "both_limits")
    if case is None:
        return
    seen = set()
    for si, step in enumerate(case["steps"]):
        for pi, ((x, y), d, exp) in enumerate(
                zip(step["points"], step["depths"], step["expected"])):
            if abs(x) != 0.5:
                continue
            where = "both_limits step %d point %d" % (si, pi)
            if d != MAX_DEPTH:
                counts.fail("%s: depth %r at x=%r, expected 0.4" % (where, d, x))
                continue
            seen.add(x)
            computed = compute_point(x, y, d, (), mutation)["ridge"]
            for label, ridge in (("stored", exp["ridge"]), ("computed", computed)):
                rise = ridge[1] - y
                if not math.isfinite(rise) or abs(rise - 0.15) > TOL:
                    counts.fail("%s: %s ridge rise %r, expected 0.15" % (where, label, rise))
    for x in (-0.5, 0.5):
        if x not in seen:
            counts.fail("both_limits: no point at x=%r with depth 0.4" % x)


# ---------------------------------------------------------------------------
# Invalid cases
# ---------------------------------------------------------------------------


def run_invalid_cases(doc, verbose=True):
    """Each invalid case must classify as invalid with its recorded reason."""
    counts = Counts("invalid", verbose)
    if verbose:
        print(IW01_NOTE)
    for case in doc["cases"]:
        reasons = classify_stroke(case["points"], case["depths"])
        ok = case["reason"] in reasons
        counts.record(case["id"], "reason", ok)
        if not ok:
            counts.fail("invalid %s: expected reason %s, got %s"
                        % (case["id"], json.dumps(case["reason"]), reasons))
        elif verbose:
            print("invalid %s: rejected (%s; %s)"
                  % (case["id"], "; ".join(reasons), case["rule_source"]))
    if counts.compared() == 0:
        counts.fail("counts: invalid compared=0")
    return counts


# ---------------------------------------------------------------------------
# Format self-tests (design "Self-tests (format)")
# ---------------------------------------------------------------------------

# Placeholder replaced by a raw JSON token (NaN, 1e999) after serialization,
# because json.dumps cannot emit those tokens on its own.
_RAW_TOKEN = "__IW03_RAW_TOKEN__"


def _first_case(doc, pred):
    for case in doc["cases"]:
        if pred(case):
            return case
    raise LookupError("no case matches the self-test target")


def _st_missing_field(v, i):
    del v["cases"][0]["steps"][0]["expected"][0]["ink"]


def _st_string_for_list(v, i):
    v["cases"][0]["steps"][0]["depths"] = "0.4"


def _st_true_for_number(v, i):
    v["cases"][0]["steps"][0]["depths"][0] = True


def _st_unknown_marker(v, i):
    case = _first_case(i, lambda c: c["id"] == "nonfinite_x_nan")
    hits = 0
    for point in case["points"]:
        for k, value in enumerate(point):
            if value == "NaN":
                point[k] = "nan"
                hits += 1
    if hits == 0:
        raise LookupError('nonfinite_x_nan has no "NaN" marker')


def _st_marker_in_valid(v, i):
    v["cases"][0]["steps"][0]["points"][0][0] = "NaN"


def _st_empty_valid(v, i):
    v["cases"] = []


def _st_empty_invalid(v, i):
    i["cases"] = []


def _st_raw_valid(v, i):
    v["cases"][0]["steps"][0]["points"][0][0] = _RAW_TOKEN


def _st_raw_invalid(v, i):
    _first_case(i, lambda c: len(c["depths"]) > 0)["depths"][0] = _RAW_TOKEN


# (name, target file, mutation, raw token or None, expected problem text,
#  expected case id or None)
SELF_TESTS = (
    ("missing field ink", "valid", _st_missing_field, None,
     "missing field", "worked_example"),
    ("string for list (depths)", "valid", _st_string_for_list, None,
     "expected list, got string", "worked_example"),
    ("true for number (depth)", "valid", _st_true_for_number, None,
     "expected number, got boolean", "worked_example"),
    ('unknown marker "nan"', "invalid", _st_unknown_marker, None,
     'unknown marker "nan"', "nonfinite_x_nan"),
    ("marker inside a valid case", "valid", _st_marker_in_valid, None,
     'marker "NaN" not allowed here', "worked_example"),
    ("empty case list (valid file)", "valid", _st_empty_valid, None,
     "empty cases", None),
    ("empty case list (invalid file)", "invalid", _st_empty_invalid, None,
     "empty cases", None),
    ("bare NaN literal (valid file)", "valid", _st_raw_valid, "NaN",
     "nonfinite literal NaN", None),
    ("bare NaN literal (invalid file)", "invalid", _st_raw_invalid, "NaN",
     "nonfinite literal NaN", None),
    ("1e999 literal", "valid", _st_raw_valid, "1e999",
     "nonfinite number", "worked_example"),
)


def _broken_texts(valid_text, invalid_text, target, mutate, raw):
    """Mutated in-memory copies of both documents. The files are not touched."""
    docs = {"valid": json.loads(valid_text), "invalid": json.loads(invalid_text)}
    mutate(docs["valid"], docs["invalid"])
    texts = {"valid": valid_text, "invalid": invalid_text}
    text = json.dumps(docs[target], indent=2)
    if raw is not None:
        marker = json.dumps(_RAW_TOKEN)
        if text.count(marker) != 1:
            raise LookupError("raw token placeholder not placed exactly once")
        text = text.replace(marker, raw)
    texts[target] = text
    return texts["valid"], texts["invalid"]


def run_self_tests(valid_text, invalid_text, valid_source, invalid_source,
                   fixture_path, verbose=True):
    """Each in-memory broken document must raise FormatError from the loader
    and make run_from_texts return 2. Anything else is a check failure."""
    counts = Counts("self-tests", verbose)
    sources = {"valid": valid_source, "invalid": invalid_source}
    try:
        # Baseline: the unmodified texts must load, otherwise a self-test
        # could pass on a defect it did not introduce.
        load_documents(valid_text, invalid_text, valid_source, invalid_source)
    except FormatError as err:
        counts.fail("self-test baseline: unmodified case files do not load (%s)" % err)
        return counts
    for name, target, mutate, raw, problem, case_id in SELF_TESTS:
        try:
            v_text, i_text = _broken_texts(valid_text, invalid_text, target, mutate, raw)
        except (LookupError, KeyError, IndexError, TypeError) as err:
            counts.fail("self-test %s: cannot build broken document (%s)" % (name, err))
            counts.record("self-test", name, False)
            continue
        error = None
        try:
            load_documents(v_text, i_text, valid_source, invalid_source)
        except FormatError as err:
            error = err
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            code = run_from_texts(v_text, i_text, valid_source, invalid_source,
                                  fixture_path, self_tests=False)
        ok = True
        if error is None:
            counts.fail("self-test %s: no format error" % name)
            ok = False
        else:
            if error.source != sources[target] or problem not in error.problem:
                counts.fail("self-test %s: wrong format error (%s), expected %s in %s"
                            % (name, error, json.dumps(problem), sources[target]))
                ok = False
            if case_id is not None and error.case_id != case_id:
                counts.fail("self-test %s: error names case %r, expected %r"
                            % (name, error.case_id, case_id))
                ok = False
            if str(error) not in output.getvalue():
                counts.fail("self-test %s: entry point did not report %s"
                            % (name, error))
                ok = False
        if code != 2:
            counts.fail("self-test %s: exit code %r, expected 2" % (name, code))
            ok = False
        counts.record("self-test", name, ok)
        if ok and verbose:
            print("self-test %s: exit 2, %s" % (name, error))
    return counts


# ---------------------------------------------------------------------------
# Fixed-seed property sweep (design "Correctness Properties")
# ---------------------------------------------------------------------------

SWEEP_SEED = 3
SWEEP_ITERATIONS = 200

# Forced boundary values, used by the first iterations of each property.
FORCED_XD = ((-0.5, 0.0), (0.5, 0.0), (-0.5, MAX_DEPTH), (0.5, MAX_DEPTH))
NONFINITE = (float("nan"), float("inf"), float("-inf"))


def _draw_xyd(rng, k):
    """Point and depth: forced boundary pairs first, then x in [-0.5, 0.5],
    y in [-1, 1], d in [0, 0.4]."""
    y = rng.uniform(-1.0, 1.0)
    if k < len(FORCED_XD):
        x, d = FORCED_XD[k]
    else:
        x, d = rng.uniform(*X_RANGE), rng.uniform(0.0, MAX_DEPTH)
    return x, y, d


def _iteration(counts, n, seed, k, inputs, problems):
    """Record one property iteration; print number, seed, iteration and inputs
    on failure so it can be replayed."""
    counts.record("property %d" % n, "iterations", not problems)
    for problem in problems:
        counts.fail("property %d seed %d iteration %d inputs %s: %s"
                    % (n, seed, k, inputs, problem))


def _close(problems, label, computed, expected):
    problem = compare_vectors(computed, expected)
    if problem:
        problems.append("%s %s: computed %s expected %s"
                        % (label, problem, _fmt(computed), _fmt(expected)))


# Feature: iw-03-geometry-cases, Property 1: Ray intersections reproduce the contract projections
def property_1_ray_intersections(counts, seed, iterations):
    rng = random.Random(seed)
    for k in range(iterations):
        x, y, d = _draw_xyd(rng, k)
        got = compute_point(x, y, d)
        problems = []
        _close(problems, "front", got["front"], [x, y])
        _close(problems, "ridge", got["ridge"], [x, y + 0.6 * d / (D - d)])
        _close(problems, "paper_z", got["paper_z"], [D, D])
        _iteration(counts, 1, seed, k, "x=%r y=%r d=%r" % (x, y, d), problems)


# Feature: iw-03-geometry-cases, Property 2: Zero depth is the identity, so reset equals zero pull
def property_2_zero_depth_identity(counts, seed, iterations):
    rng = random.Random(seed)
    for k in range(iterations):
        x, y, _ = _draw_xyd(rng, k)
        got = compute_point(x, y, 0.0)
        problems = []
        _close(problems, "ink", got["ink"], [x, y, D])
        _close(problems, "front", got["front"], [x, y])
        _close(problems, "ridge", got["ridge"], [x, y])
        _iteration(counts, 2, seed, k, "x=%r y=%r d=0.0" % (x, y), problems)


# Feature: iw-03-geometry-cases, Property 3: Observer parallax is signed and observer-independent elsewhere
def property_3_observer_parallax(counts, seed, iterations):
    rng = random.Random(seed)
    for k in range(iterations):
        x, y, d = _draw_xyd(rng, k)
        # Forced iterations use the sideways observer of the frozen case.
        ox = 0.2 if k < len(FORCED_XD) else rng.uniform(*X_RANGE)
        o = (ox, E[1], 0.0)
        problems = []
        got = compute_point(x, y, d, [o])
        hit = got["observer"][0]
        _close(problems, "observer", hit, [x - ox * d / (D - d), y, D])
        if ox > 0.0 and d > 0.0 and math.isfinite(hit[0]) and not hit[0] < x:
            problems.append("observer x %r is not strictly less than x" % hit[0])
        if d == 0.0 and compare_vectors([hit[0]], [x]) is not None:
            problems.append("observer x %r differs from x at zero depth" % hit[0])
        base = compute_point(x, y, d)
        for observers in ([o], [E, o], [o, (-ox, E[1], 0.0)]):
            other = compute_point(x, y, d, observers)
            for field in MANDATORY_FIELDS:
                if other[field] != base[field]:
                    problems.append("%s depends on observers %s" % (field, observers))
        _iteration(counts, 3, seed, k, "x=%r y=%r d=%r ox=%r" % (x, y, d, ox), problems)


# Feature: iw-03-geometry-cases, Property 4: Identical inputs give identical outputs
def property_4_deterministic(counts, seed, iterations):
    rng = random.Random(seed)
    for k in range(iterations):
        x, y, d = _draw_xyd(rng, k)
        o = (rng.uniform(*X_RANGE), E[1], 0.0)
        a = compute_point(x, y, d, [o])
        b = compute_point(x, y, d, [o])
        problems = ["%s differs between calls" % f for f in a if a[f] != b[f]]
        _iteration(counts, 4, seed, k, "x=%r y=%r d=%r ox=%r" % (x, y, d, o[0]),
                   problems)


# Feature: iw-03-geometry-cases, Property 5: Comparison rejects nonfinite values before applying tolerance
def property_5_compare_vectors(counts, seed, iterations):
    rng = random.Random(seed)
    for k in range(iterations):
        size = rng.choice((2, 3))
        expected = [rng.uniform(-2.0, 2.0) for _ in range(size)]
        if k < len(FORCED_XD):
            x, d = FORCED_XD[k]
            expected[0], expected[-1] = x, D - d
        index = rng.randrange(size)
        problems = []
        near = [e + rng.uniform(-5e-10, 5e-10) for e in expected]
        if compare_vectors(near, expected) is not None:
            problems.append("perturbation <= 5e-10 rejected: %s" % _fmt(near))
        far = list(expected)
        far[index] += rng.choice((-1e-8, 1e-8))
        if compare_vectors(far, expected) != "mismatch":
            problems.append("perturbation 1e-8 at %d not a mismatch: %s"
                            % (index, _fmt(far)))
        bad_value = NONFINITE[k % len(NONFINITE)]
        bad = list(expected)
        bad[index] = bad_value
        # The expected value at that index may be the same nonfinite value;
        # inf - inf is nan, which a tolerance test alone would accept.
        for exp in (expected, bad):
            if compare_vectors(bad, exp) != "nonfinite":
                problems.append("computed %s vs expected %s not nonfinite"
                                % (_fmt(bad), _fmt(exp)))
        _iteration(counts, 5, seed, k, "expected=%s index=%d nonfinite=%r"
                   % (_fmt(expected), index, bad_value), problems)


_DEFECTS = (
    ("truncate to 0 points", "fewer than 2 points"),
    ("truncate to 1 point", "fewer than 2 points"),
    ("drop one depth", "length mismatch"),
    ("nonfinite coordinate", "nonfinite coordinate"),
    ("nonfinite depth", "nonfinite depth"),
    ("depth below 0", "depth below 0"),
    ("depth above 0.4", "depth above 0.4"),
)


def _apply_defect(rng, k, kind, points, depths):
    points = [list(p) for p in points]
    depths = list(depths)
    i = rng.randrange(len(points))
    # The first round of each defect uses the smallest step outside the range.
    first = k < len(_DEFECTS)
    if kind == "truncate to 0 points":
        return [], []
    if kind == "truncate to 1 point":
        return points[:1], depths[:1]
    if kind == "drop one depth":
        del depths[i]
    elif kind == "nonfinite coordinate":
        points[i][rng.randrange(2)] = rng.choice(NONFINITE)
    elif kind == "nonfinite depth":
        depths[i] = rng.choice(NONFINITE)
    elif kind == "depth below 0":
        depths[i] = math.nextafter(0.0, -1.0) if first else -rng.uniform(1e-6, 1.0)
    elif kind == "depth above 0.4":
        depths[i] = (math.nextafter(MAX_DEPTH, 1.0) if first
                     else MAX_DEPTH + rng.uniform(1e-6, 1.0))
    return points, depths


# Feature: iw-03-geometry-cases, Property 6: Stroke classification matches the validity definition
def property_6_classification(counts, seed, iterations, valid_doc, invalid_doc):
    rng = random.Random(seed)
    for k in range(iterations):
        n = rng.randint(2, 8)
        points, depths = [], []
        for j in range(n):
            # Point 0 of the first iterations takes the forced boundary pairs.
            x, y, d = _draw_xyd(rng, k if j == 0 else len(FORCED_XD))
            points.append([x, y])
            depths.append(d)
        kind, reason = _DEFECTS[k % len(_DEFECTS)]
        bad_points, bad_depths = _apply_defect(rng, k, kind, points, depths)
        problems = []
        got = classify_stroke(points, depths)
        if got:
            problems.append("valid stroke classified as %s" % got)
        bad = classify_stroke(bad_points, bad_depths)
        if bad != [reason]:
            problems.append("defect %r classified as %s, expected [%r]" % (kind, bad, reason))
        _iteration(counts, 6, seed, k, "points=%s depths=%s defect=%r -> points=%s "
                   "depths=%s" % (points, depths, kind, bad_points, bad_depths), problems)
    # Stored cases, once.
    for case in valid_doc["cases"]:
        for si, step in enumerate(case["steps"]):
            got = classify_stroke(step["points"], step["depths"])
            counts.record("property 6", "stored valid", not got)
            if got:
                counts.fail("property 6 stored valid %s step %d classified as %s"
                            % (case["id"], si, got))
    for case in invalid_doc["cases"]:
        got = classify_stroke(case["points"], case["depths"])
        ok = case["reason"] in got
        counts.record("property 6", "stored invalid", ok)
        if not ok:
            counts.fail("property 6 stored invalid %s classified as %s, expected %r"
                        % (case["id"], got, case["reason"]))


# Feature: iw-03-geometry-cases, Property 7: Mirrored x is detected
def property_7_mirrored_x(counts, seed, iterations, valid_doc):
    rng = random.Random(seed)
    for k in range(iterations):
        x, y, d = _draw_xyd(rng, k)
        while abs(x) <= 1e-6:
            x = rng.uniform(*X_RANGE)
        right = compute_point(x, y, d)["front"][0]
        wrong = compute_point(x, y, d, mutation="mirrored_x")["front"][0]
        problems = []
        if not abs(wrong - right) > TOL:
            problems.append("mirrored front x %r not distinguishable from %r"
                            % (wrong, right))
        _iteration(counts, 7, seed, k, "x=%r y=%r d=%r" % (x, y, d), problems)
    mutated = run_valid_cases(valid_doc, mutation="mirrored_x", verbose=False)
    failing = sorted({cid for (cid, _), (_, bad, _) in mutated.fields.items() if bad})
    counts.record("property 7", "frozen cases", bool(failing))
    if failing:
        if counts.verbose:
            print("property 7: mirrored_x fails frozen cases %s" % ", ".join(failing))
    else:
        counts.fail("property 7: mirrored_x makes no frozen valid case fail")


def _field_paths(doc, file_label):
    """Mutable field paths with the case id and field path the loader must name.

    Top-level keys are used as a whole; inside cases every object value and
    list element is a target.
    """
    out = []
    for key in doc:
        out.append(((key,), None, key))
        if key != "cases":
            continue
        for ci, case in enumerate(doc["cases"]):
            out.append((("cases", ci), "cases[%d]" % ci, "cases[%d]" % ci))

            def walk(value, path, label):
                items = (value.items() if isinstance(value, dict)
                         else enumerate(value) if isinstance(value, list) else ())
                for child_key, child in items:
                    if isinstance(value, dict):
                        child_label = _join(label, child_key)
                    else:
                        child_label = "%s[%d]" % (label, child_key)
                    child_path = path + (child_key,)
                    case_id = ("cases[%d]" % ci if child_path[2:] == ("id",)
                               else case["id"])
                    out.append((child_path, case_id, child_label))
                    walk(child, child_path, child_label)

            walk(case, ("cases", ci), "")
    return [(file_label,) + entry for entry in out]


def _wrong_values(value):
    """Values of the wrong type for a field (design Property 8)."""
    if isinstance(value, bool):
        return ["0.4", 1.0]
    if isinstance(value, (int, float)):
        return ["0.4", True]
    if isinstance(value, str):
        return [1.0]
    return [1.0, "0.4"]  # list or object


# Feature: iw-03-geometry-cases, Property 8: Malformed case data is a format error
def property_8_format_errors(counts, seed, iterations, texts, fixture_path):
    valid_text, invalid_text, valid_source, invalid_source = texts
    raw = {"valid": json.loads(valid_text), "invalid": json.loads(invalid_text)}
    sources = {"valid": valid_source, "invalid": invalid_source}
    targets = _field_paths(raw["valid"], "valid") + _field_paths(raw["invalid"], "invalid")
    rng = random.Random(seed)
    for k in range(iterations):
        target, path, case_id, label = rng.choice(targets)
        docs = {"valid": json.loads(valid_text), "invalid": json.loads(invalid_text)}
        parent = docs[target]
        for step in path[:-1]:
            parent = parent[step]
        current = parent[path[-1]]
        ops = [("replace", v) for v in _wrong_values(current)]
        if isinstance(parent, dict):
            ops.append(("delete", None))
        op, value = rng.choice(ops)
        if op == "delete":
            del parent[path[-1]]
        else:
            parent[path[-1]] = value
        new = {"valid": valid_text, "invalid": invalid_text}
        new[target] = json.dumps(docs[target], indent=2)
        inputs = "file=%s case=%s field=%s op=%s value=%r" % (
            target, case_id, label, op, value)
        problems = []
        error = None
        try:
            load_documents(new["valid"], new["invalid"], valid_source, invalid_source)
        except FormatError as err:
            error = err
        if error is None:
            problems.append("no format error")
        else:
            if error.source != sources[target] or error.case_id != case_id:
                problems.append("error %s names %s case %r, expected %s case %r"
                                % (error, error.source, error.case_id,
                                   sources[target], case_id))
            if not (error.path or "").endswith(label):
                problems.append("error %s does not name field %s" % (error, label))
            # Only reached when the loader rejects the data, so the entry
            # point cannot recurse into another property sweep.
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                code = run_from_texts(new["valid"], new["invalid"], valid_source,
                                      invalid_source, fixture_path, self_tests=False)
            if code != 2:
                problems.append("entry point exit code %r, expected 2" % code)
        _iteration(counts, 8, seed, k, inputs, problems)


def run_property_sweep(valid_doc, invalid_doc, texts, fixture_path,
                       seed=SWEEP_SEED, iterations=SWEEP_ITERATIONS, verbose=True):
    """Properties 1 to 8, each with its own random.Random(seed)."""
    counts = Counts("property sweep", verbose)
    property_1_ray_intersections(counts, seed, iterations)
    property_2_zero_depth_identity(counts, seed, iterations)
    property_3_observer_parallax(counts, seed, iterations)
    property_4_deterministic(counts, seed, iterations)
    property_5_compare_vectors(counts, seed, iterations)
    property_6_classification(counts, seed, iterations, valid_doc, invalid_doc)
    property_7_mirrored_x(counts, seed, iterations, valid_doc)
    property_8_format_errors(counts, seed, iterations, texts, fixture_path)
    for n in range(1, 9):
        ran = counts.fields.get(("property %d" % n, "iterations"), [0])[0]
        if ran != iterations:
            counts.fail("property %d: ran %d of %d iterations" % (n, ran, iterations))
    return counts


# ---------------------------------------------------------------------------
# Legacy fixture check (design "Legacy fixture check", R6.6)
# ---------------------------------------------------------------------------

FIXTURE_FORMAT = "inkweaver.ridges.v1"
# Fixture keys this check reads. Other keys (profiles, water_y, ...) belong to
# other consumers and are ignored here.
FIXTURE_CONSTANTS = {
    "format": FIXTURE_FORMAT,
    "units": "metres",
    "paper_z": D,
    "upper_light": list(E),
    "lower_light": list(L),
}
FIXTURE_POINT_KEYS = {"paper_x", "height", "thread_xyz"}
LEGACY_HEIGHT_SCALE = 0.6  # d = h*D/(0.6 + h)
LEGACY_HEIGHTS = (0.0, 0.3, 0.6)
LEGACY_DEPTHS = (0.0, 2.0 / 3.0, 1.0)

LEGACY_NOTE = (
    "Legacy heights 0, 0.3 and 0.6 map to depths 0, 2/3 and 1. Only 2/3 and 1 "
    "exceed the 0.4 stroke limit; depth 0 lies inside the domain [0, 0.4]. "
    "The fixture points are a separate legacy check: they are not stroke cases "
    "and are not counted among the valid cases. The 0.4 limit is neither "
    "clamped nor relaxed."
)


def validate_fixture_doc(doc, source):
    """Schema check of the fields of fixtures/ridges.json that the legacy check
    reads. Raises FormatError on the first defect; returns the reference points
    as a list of {"paper_x", "height", "thread_xyz"} with float values."""
    ctx = _Ctx(source)
    if not isinstance(doc, dict):
        ctx.fail("", "expected object, got " + _type_name(doc))
    for key in sorted(set(FIXTURE_CONSTANTS) | {"reference_points"}):
        if key not in doc:
            ctx.fail(key, "missing field")
    _check_constants(ctx, doc, FIXTURE_CONSTANTS)
    raw = _list(ctx, doc["reference_points"], "reference_points", non_empty=True)
    points = []
    for k, entry in enumerate(raw):
        path = "reference_points[%d]" % k
        if not isinstance(entry, dict):
            ctx.fail(path, "expected object, got " + _type_name(entry))
        for key in sorted(FIXTURE_POINT_KEYS):
            if key not in entry:
                ctx.fail(_join(path, key), "missing field")
        points.append({
            "paper_x": _number(ctx, entry["paper_x"], path + ".paper_x"),
            "height": _number(ctx, entry["height"], path + ".height"),
            "thread_xyz": _vector(ctx, entry["thread_xyz"], path + ".thread_xyz", 3),
        })
    return points


def load_fixture(path):
    """Read and validate the fixture. OSError and schema defects -> FormatError."""
    return validate_fixture_doc(load_json_file(path), str(path))


def legacy_depth(h):
    """Axial depth d = h*D/(0.6 + h). Unclamped; nonfinite when undefined."""
    denominator = LEGACY_HEIGHT_SCALE + h
    if denominator == 0.0:
        return float("nan")
    return h * D / denominator


def run_legacy(points, verbose=True):
    """Compare unclamped ink at (paper_x, 0) with thread_xyz for each fixture
    reference point. Does not call classify_stroke and does not apply the 0.4
    stroke limit."""
    counts = Counts("legacy", verbose)
    if verbose:
        print(LEGACY_NOTE)
    heights = tuple(p["height"] for p in points)
    if heights != LEGACY_HEIGHTS:
        counts.fail("legacy: fixture heights %s, expected %s"
                    % (_fmt(heights), _fmt(LEGACY_HEIGHTS)))
    for k, point in enumerate(points):
        x, h, expected = point["paper_x"], point["height"], point["thread_xyz"]
        d = legacy_depth(h)
        where = "legacy point %d (paper_x=%r, height=%r)" % (k, x, h)
        depth_ok = True
        if k < len(LEGACY_DEPTHS):
            depth_ok = compare_vectors([d], [LEGACY_DEPTHS[k]]) is None
            counts.record("legacy point %d" % k, "depth", depth_ok)
            if not depth_ok:
                counts.fail("%s: depth %r, expected %r" % (where, d, LEGACY_DEPTHS[k]))
        computed = list(ink(x, 0.0, d)) if math.isfinite(d) else [d, d, d]
        problem = compare_vectors(computed, expected)
        counts.record("legacy point %d" % k, "ink", problem is None)
        if problem == "nonfinite":
            counts.fail("%s ink: nonfinite computed value %s" % (where, _fmt(computed)))
        elif problem:
            delta = max(abs(c - e) for c, e in zip(computed, expected))
            counts.fail("%s ink: expected %s computed %s max delta %r"
                        % (where, _fmt(expected), _fmt(computed), delta))
        elif verbose and depth_ok:
            print("%s: d=%r ink %s matches thread_xyz" % (where, d, _fmt(computed)))
    if counts.compared("ink") == 0:
        counts.fail("counts: legacy compared=0")
    return counts


# ---------------------------------------------------------------------------
# Mutation check (design "Mutations" and "Mutation check", R8)
# ---------------------------------------------------------------------------

REQUIRED_MUTATION = "mirrored_x"


def _coordinate_mismatches(doc, mutation):
    """Yield (case id, step, point, field, expected, computed) for every stored
    coordinate the given computation does not reproduce within TOL.

    Only coordinate comparisons are used, so the detector does not depend on
    the case-specific structural checks or on named cases being present.
    """
    for case in doc["cases"]:
        observers = case["observers"]
        for si, step in enumerate(case["steps"]):
            for pi, ((x, y), d, exp) in enumerate(
                    zip(step["points"], step["depths"], step["expected"])):
                got = compute_point(x, y, d, observers, mutation)
                fields = [(f, got[f], exp[f]) for f in MANDATORY_FIELDS]
                for k, (o_got, o_exp) in enumerate(
                        zip(got["observer"], exp.get("observer", []))):
                    fields.append(("observer[%d]" % k, o_got, o_exp))
                for field, computed, expected in fields:
                    if compare_vectors(computed, expected) is not None:
                        yield case["id"], si, pi, field, expected, computed


def detect_mutation(doc, mutation):
    """Run the frozen cases quietly under a mutation.

    Returns (baseline mismatches, failing case ids in document order, first
    mutated mismatch or None). The mutation counts as detected only when the
    correct computation reproduces every stored coordinate (baseline empty)
    and the mutated computation fails at least one case.
    """
    baseline = list(_coordinate_mismatches(doc, None))
    failing, example = [], None
    for item in _coordinate_mismatches(doc, mutation):
        if example is None:
            example = item
        if item[0] not in failing:
            failing.append(item[0])
    return baseline, failing, example


def _control_doc(valid_doc):
    """In-memory negative-control document: the real top-level constants with
    one case whose x values are all 0. Expected values are written by hand
    (d = 0.4: s = 0.8, ridge rise 0.15; d = 0.2: s = 0.9, ridge rise 1/15)."""
    doc = {key: valid_doc[key] for key in VALID_CONSTANTS}
    doc.update({key: valid_doc[key] for key in VALID_TEXT_KEYS})
    doc["cases"] = [{
        "id": "control_all_x_zero",
        "description": "Negative control: every x is 0, so mirroring x changes nothing.",
        "observers": [],
        "steps": [{
            "label": "pull",
            "points": [[0.0, 0.5], [0.0, 0.1], [0.0, 0.5]],
            "depths": [0.4, 0.2, 0.0],
            "expected": [
                {"ink": [0.0, 0.46, 1.6], "front": [0.0, 0.5], "ridge": [0.0, 0.65]},
                {"ink": [0.0, 0.12, 1.8], "front": [0.0, 0.1],
                 "ridge": [0.0, 0.1666666666666667]},
                {"ink": [0.0, 0.5, 2.0], "front": [0.0, 0.5], "ridge": [0.0, 0.5]},
            ],
        }],
    }]
    return validate_valid_doc(doc, "<negative control>")


def run_mutations(doc, verbose=True):
    """Required mutation mirrored_x must make at least one frozen valid case
    fail. The negative control (all x = 0) must report "not detected"."""
    counts = Counts("mutation", verbose)

    baseline, failing, example = detect_mutation(doc, REQUIRED_MUTATION)
    detected = not baseline and bool(failing)
    counts.record(REQUIRED_MUTATION, "detected", detected)
    if baseline:
        cid, si, pi, field, expected, computed = baseline[0]
        counts.fail("mutation %s: baseline does not reproduce the frozen cases "
                    "(%d mismatches, first %s step %d point %d %s expected %s "
                    "computed %s)" % (REQUIRED_MUTATION, len(baseline), cid, si, pi,
                                      field, _fmt(expected), _fmt(computed)))
    elif not failing:
        counts.fail("mutation %s: not detected" % REQUIRED_MUTATION)
    elif verbose:
        cid, si, pi, field, expected, computed = example
        print("mutation %s: detected; %d of %d frozen valid cases fail: %s"
              % (REQUIRED_MUTATION, len(failing), len(doc["cases"]), ", ".join(failing)))
        print("  example: case %s step %d point %d field %s expected %s mutated %s"
              % (cid, si, pi, field, _fmt(expected), _fmt(computed)))

    try:
        control = _control_doc(doc)
    except FormatError as err:
        counts.record("negative control", "not detected", False)
        counts.fail("mutation negative control: cannot build document (%s)" % err)
        return counts
    c_baseline, c_failing, c_example = detect_mutation(control, REQUIRED_MUTATION)
    control_ok = not c_baseline and not c_failing
    counts.record("negative control", "not detected", control_ok)
    if c_baseline:
        cid, si, pi, field, expected, computed = c_baseline[0]
        counts.fail("mutation negative control: baseline mismatch %s step %d point %d "
                    "%s expected %s computed %s"
                    % (cid, si, pi, field, _fmt(expected), _fmt(computed)))
    elif c_failing:
        cid, si, pi, field, expected, computed = c_example
        counts.fail("mutation negative control: detected on all-x-zero document "
                    "(%s step %d point %d %s expected %s mutated %s); the detector "
                    "cannot fail" % (cid, si, pi, field, _fmt(expected), _fmt(computed)))
    elif verbose:
        print("mutation negative control (all x = 0): %s not detected, as expected"
              % REQUIRED_MUTATION)
    return counts


# ---------------------------------------------------------------------------
# Run all checks
# ---------------------------------------------------------------------------


def run_checks(valid_doc, invalid_doc, fixture_path, self_test_counts=None, texts=None,
               fixture_points=None):
    """Run every check on validated documents. Returns 0 (pass) or 1 (fail).

    self_test_counts is the result of run_self_tests, which runs before the
    case files are loaded; None means the self-tests were not run. texts is
    (valid_text, invalid_text, valid_source, invalid_source) for property 8;
    None means the property sweep cannot run. fixture_points is the result of
    load_fixture; None means the legacy check cannot run.
    """
    print("loaded %d valid cases and %d invalid cases"
          % (len(valid_doc["cases"]), len(invalid_doc["cases"])))
    # Section name -> Counts, or None when the section could not run. A
    # section that did not run never counts as passed.
    sections = [("self-tests", self_test_counts)]

    print("\n== valid cases ==")
    valid = run_valid_cases(valid_doc)
    valid.print_report()
    sections.append(("valid", valid))

    print("\n== invalid cases ==")
    invalid = run_invalid_cases(invalid_doc)
    invalid.print_report()
    print(IW01_NOTE)
    sections.append(("invalid", invalid))

    print("\n== property sweep (seed %d, %d iterations per property) =="
          % (SWEEP_SEED, SWEEP_ITERATIONS))
    if texts is None:
        print("NOT RUN property sweep: case file texts not supplied")
        sections.append(("property sweep", None))
    else:
        sweep = run_property_sweep(valid_doc, invalid_doc, texts, fixture_path)
        sweep.print_report()
        sections.append(("property sweep", sweep))

    print("\n== legacy ==")
    if fixture_points is None:
        print("NOT RUN legacy: fixture not loaded")
        sections.append(("legacy", None))
    else:
        legacy = run_legacy(fixture_points)
        legacy.print_report()
        sections.append(("legacy", legacy))

    print("\n== mutation ==")
    mutation = run_mutations(valid_doc)
    mutation.print_report()
    sections.append(("mutation", mutation))

    print("\n== totals ==")
    passed = True
    compared = failed = failures = 0
    for name, counts in sections:
        if counts is None:
            print("%-15s NOT RUN" % name)
            passed = False
            continue
        compared += counts.compared()
        failed += counts.failed()
        failures += len(counts.failures)
        passed = passed and counts.ok
        print("%-15s compared=%d failed=%d check failures=%d -> %s"
              % (name, counts.compared(), counts.failed(), len(counts.failures),
                 "PASS" if counts.ok else "FAIL"))
    print("%-15s compared=%d failed=%d check failures=%d"
          % ("all", compared, failed, failures))

    print("\nRESULT: %s" % ("PASS" if passed else "FAIL"))
    return 0 if passed else 1


# ---------------------------------------------------------------------------
# Entry points
# ---------------------------------------------------------------------------


def run_from_texts(valid_text, invalid_text, valid_source, invalid_source, fixture_path,
                   self_tests=True):
    """Internal entry point. Returns 2 on any format error, before any geometry.

    Format self-tests run first (design "Architecture"). They call this
    function on broken copies with self_tests=False, so they never recurse.
    """
    self_test_counts = None
    if self_tests:
        print("== format self-tests ==")
        self_test_counts = run_self_tests(valid_text, invalid_text, valid_source,
                                          invalid_source, fixture_path)
        self_test_counts.print_report()
        print()
    try:
        valid_doc, invalid_doc = load_documents(
            valid_text, invalid_text, valid_source, invalid_source
        )
        # The fixture is parsed under the same JSON rules and the fields the
        # legacy section reads are schema-checked here, before any geometry.
        fixture_points = load_fixture(fixture_path)
    except FormatError as err:
        print(err)
        print("RESULT: FORMAT ERROR")
        return 2
    return run_checks(valid_doc, invalid_doc, fixture_path, self_test_counts,
                      (valid_text, invalid_text, valid_source, invalid_source),
                      fixture_points)


def _read_text(path):
    try:
        return Path(path).read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        raise FormatError("cannot read", str(path)) from None


def parse_args(argv):
    parser = argparse.ArgumentParser(
        description="Independent IW-03 geometry checker (Python standard library only)."
    )
    parser.add_argument("--valid", type=Path, default=DEFAULT_VALID,
                        help="valid case file (default: %(default)s)")
    parser.add_argument("--invalid", type=Path, default=DEFAULT_INVALID,
                        help="invalid case file (default: %(default)s)")
    parser.add_argument("--fixture", type=Path, default=DEFAULT_FIXTURE,
                        help="legacy fixture (default: %(default)s)")
    return parser.parse_args(argv)


def main(argv=None):
    args = parse_args(sys.argv[1:] if argv is None else argv)
    try:
        valid_text = _read_text(args.valid)
        invalid_text = _read_text(args.invalid)
    except FormatError as err:
        print(err)
        print("RESULT: FORMAT ERROR")
        return 2
    return run_from_texts(valid_text, invalid_text, str(args.valid),
                          str(args.invalid), args.fixture)


if __name__ == "__main__":
    sys.exit(main())
