#!/usr/bin/env python3
"""Compare the frozen IW-03 geometry cases with the existing reference functions.

Run from the repository root:

    python3 tests/reference/compare_reference.py

Order:
1. Run the independent checker (check_geometry.main([])), which includes the
   format self-tests, invalid classification, property sweep, legacy check and
   the required mirrored-x mutation. A nonzero result ends the run with that code.
2. Load geometry_cases.json through the checker's strict loader and validator.
3. For every point of every step of every valid case, compare ink, front and
   ridge from the reference functions in tools/ with the frozen expectations.
4. Supplementary: observer intersections and the legacy fixture rows.

Reference functions reused (no other solver is implemented here):
- tools/verify_whale.py   lift(x, y, depth)          -> ink
- tools/verify_lights.py  project(upper, lift(...))  -> front ([:2])
- tools/verify_whale.py   linked_ridge(x, y, depth)  -> ridge
- tools/verify_lights.py  project(observer, lift(...)) -> observer (supplementary)
- tools/verify_lights.py  thread(paper_x, height)    -> legacy (supplementary)

Exit codes: 0 all mandatory comparisons passed; 1 a comparison failed, a
mandatory comparison was missing or unsupported, the total count was zero, an
import failed or the comparison self-check failed; otherwise the checker's own
nonzero code (2 for a format error). This script never writes to any file.

Coordinate evidence only: no emulator, input, rendering, stereo, persistence
or performance behavior is covered.
"""

import sys
from pathlib import Path

sys.dont_write_bytecode = True

REPO_ROOT = Path(__file__).resolve().parents[2]
TOOLS_DIR = REPO_ROOT / "tools"
REFERENCE_DIR = REPO_ROOT / "tests" / "reference"
CASES_PATH = REFERENCE_DIR / "geometry_cases.json"
FIXTURE_PATH = REPO_ROOT / "fixtures" / "ridges.json"

MANDATORY = ("ink", "front", "ridge")

for _path in (TOOLS_DIR, REFERENCE_DIR):
    if str(_path) not in sys.path:
        sys.path.insert(0, str(_path))


def _import(name, path):
    try:
        return __import__(name)
    except Exception as err:  # import must fail loudly, never silently pass
        print("IMPORT ERROR: cannot import %s from %s: %s: %s"
              % (name, path, type(err).__name__, err))
        print("RESULT: FAIL")
        sys.exit(1)


verify_lights = _import("verify_lights", TOOLS_DIR / "verify_lights.py")
verify_whale = _import("verify_whale", TOOLS_DIR / "verify_whale.py")
check_geometry = _import("check_geometry", REFERENCE_DIR / "check_geometry.py")


# ---------------------------------------------------------------------------
# Shape-only adapters: convert tuples to lists and slice. No geometry here.
# ---------------------------------------------------------------------------

def _ink(x, y, d):
    return list(verify_whale.lift(x, y, d))


def _front(x, y, d):
    return list(verify_lights.project(verify_lights.upper, verify_whale.lift(x, y, d))[:2])


def _ridge(x, y, d):
    return list(verify_whale.linked_ridge(x, y, d))


ADAPTERS = {"ink": _ink, "front": _front, "ridge": _ridge}

REFERENCE_ERRORS = (ValueError, ArithmeticError, TypeError)


# ---------------------------------------------------------------------------
# Mandatory comparison and counting rule
# ---------------------------------------------------------------------------

def _new_counts():
    return {f: {"expected": 0, "compared": 0, "failed": 0, "unsupported": 0}
            for f in MANDATORY}


def compare_cases(cases, adapters):
    """Compare every mandatory field of every point of every step.

    Returns (per_case, totals, disagreements). per_case maps case id to counts
    per field. "expected" is the number of comparisons the field requires
    (points x steps); "compared" includes failed ones.
    """
    per_case = {}
    totals = _new_counts()
    disagreements = []
    for case in cases:
        counts = _new_counts()
        per_case[case["id"]] = counts
        for si, step in enumerate(case["steps"]):
            for pi, ((x, y), d) in enumerate(zip(step["points"], step["depths"])):
                frozen = step["expected"][pi]
                for field in MANDATORY:
                    counts[field]["expected"] += 1
                    adapter = adapters.get(field)
                    if adapter is None:
                        counts[field]["unsupported"] += 1
                        continue
                    counts[field]["compared"] += 1
                    try:
                        observed = adapter(x, y, d)
                        problem = check_geometry.compare_vectors(observed, frozen[field])
                    except REFERENCE_ERRORS as err:
                        observed = "%s: %s" % (type(err).__name__, err)
                        problem = "reference error"
                    if problem is not None:
                        counts[field]["failed"] += 1
                        disagreements.append(
                            (case["id"], si, pi, field, frozen[field], observed, problem))
        for field in MANDATORY:
            for key in totals[field]:
                totals[field][key] += counts[field][key]
    return per_case, totals, disagreements


def verdict(totals):
    """List of reasons the mandatory comparison fails; empty means pass."""
    reasons = []
    grand = sum(totals[f]["compared"] for f in MANDATORY)
    if grand == 0:
        reasons.append("zero total comparisons")
    for f in MANDATORY:
        c = totals[f]
        if c["unsupported"]:
            reasons.append("%s: %d unsupported" % (f, c["unsupported"]))
        if c["compared"] != c["expected"]:
            reasons.append("%s: compared %d of %d required"
                           % (f, c["compared"], c["expected"]))
        if c["failed"]:
            reasons.append("%s: %d failed" % (f, c["failed"]))
    return reasons


def guard_self_check():
    """In-memory proof that the counting rule rejects empty and unsupported runs."""
    _, empty_totals, _ = compare_cases([], ADAPTERS)
    one_case = [{"id": "self_check", "steps": [{
        "points": [[0.0, 0.3]], "depths": [0.0],
        "expected": [{"ink": [0.0, 0.3, 2.0], "front": [0.0, 0.3], "ridge": [0.0, 0.3]}],
    }]}]
    _, missing_totals, _ = compare_cases(one_case, {"ink": _ink, "front": _front})
    _, full_totals, _ = compare_cases(one_case, ADAPTERS)
    results = [
        ("empty case list fails", bool(verdict(empty_totals))),
        ("missing ridge adapter fails", bool(verdict(missing_totals))),
        ("complete in-memory case passes", not verdict(full_totals)),
    ]
    ok = True
    for label, passed in results:
        print("  self-check %s: %s" % (label, "ok" if passed else "FAILED"))
        ok = ok and passed
    return ok


# ---------------------------------------------------------------------------
# Supplementary comparisons (never change the exit code)
# ---------------------------------------------------------------------------

def supplementary_observer(cases):
    compared = failed = 0
    for case in cases:
        observers = case["observers"]
        if not observers:
            continue
        for si, step in enumerate(case["steps"]):
            for pi, ((x, y), d) in enumerate(zip(step["points"], step["depths"])):
                for oi, o in enumerate(observers):
                    expected = step["expected"][pi]["observer"][oi]
                    compared += 1
                    try:
                        observed = list(verify_lights.project(tuple(o), verify_whale.lift(x, y, d)))
                        problem = check_geometry.compare_vectors(observed, expected)
                    except REFERENCE_ERRORS as err:
                        observed, problem = "%s: %s" % (type(err).__name__, err), "reference error"
                    if problem is not None:
                        failed += 1
                        print("  DISAGREE case=%s step=%d point=%d field=observer[%d] "
                              "expected=%r observed=%r (%s)"
                              % (case["id"], si, pi, oi, expected, observed, problem))
    if compared == 0:
        print("  NOT COMPARED: no valid case defines observers")
        return
    print("  observer: compared=%d failed=%d" % (compared, failed))


def supplementary_legacy():
    try:
        fixture = check_geometry.load_json_file(FIXTURE_PATH)
        rows = fixture["reference_points"]
    except (check_geometry.FormatError, KeyError, TypeError) as err:
        print("  NOT COMPARED: legacy fixture unreadable: %s" % (err,))
        return
    compared = failed = 0
    for ri, row in enumerate(rows):
        compared += 1
        try:
            observed = list(verify_lights.thread(row["paper_x"], row["height"]))
            problem = check_geometry.compare_vectors(observed, row["thread_xyz"])
        except (KeyError,) + REFERENCE_ERRORS as err:
            observed, problem = "%s: %s" % (type(err).__name__, err), "reference error"
        if problem is not None:
            failed += 1
            print("  DISAGREE legacy row=%d expected=%r observed=%r (%s)"
                  % (ri, row.get("thread_xyz"), observed, problem))
    if compared == 0:
        print("  NOT COMPARED: fixture has no reference_points")
        return
    print("  legacy: compared=%d failed=%d" % (compared, failed))


# ---------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------

def _print_counts(label, counts):
    parts = ["%s compared=%d failed=%d unsupported=%d"
             % (f, counts[f]["compared"], counts[f]["failed"], counts[f]["unsupported"])
             for f in MANDATORY]
    print("  %s: %s" % (label, "; ".join(parts)))


def main():
    print("== Independent checker (check_geometry.main) ==")
    code = check_geometry.main([])
    if code != 0:
        print("checker exit code %d; reference comparison not run" % code)
        print("RESULT: FAIL")
        return code

    print()
    print("== Reference comparison (tools/verify_whale.py, tools/verify_lights.py) ==")
    try:
        doc = check_geometry.validate_valid_doc(
            check_geometry.load_json_file(CASES_PATH), str(CASES_PATH))
    except check_geometry.FormatError as err:
        print(err)
        print("RESULT: FORMAT ERROR")
        return 2
    cases = doc["cases"]

    print("Counting-rule self-check:")
    guard_ok = guard_self_check()

    per_case, totals, disagreements = compare_cases(cases, ADAPTERS)
    print("Per case:")
    for case_id, counts in per_case.items():
        _print_counts(case_id, counts)
    print("Per field totals:")
    for f in MANDATORY:
        c = totals[f]
        print("  %s: required=%d compared=%d failed=%d unsupported=%d"
              % (f, c["expected"], c["compared"], c["failed"], c["unsupported"]))
    grand = {k: sum(totals[f][k] for f in MANDATORY)
             for k in ("expected", "compared", "failed", "unsupported")}
    print("Total: required=%d compared=%d failed=%d unsupported=%d"
          % (grand["expected"], grand["compared"], grand["failed"], grand["unsupported"]))

    if disagreements:
        print("Disagreements:")
        for case_id, si, pi, field, expected, observed, problem in disagreements:
            print("  case=%s step=%d point=%d field=%s expected=%r observed=%r (%s)"
                  % (case_id, si, pi, field, expected, observed, problem))

    print()
    print("== Supplementary (does not change the exit code) ==")
    supplementary_observer(cases)
    supplementary_legacy()

    reasons = verdict(totals)
    if not guard_ok:
        reasons.append("counting-rule self-check failed")
    print()
    print("Note: coordinate evidence only. No emulator, input, rendering, stereo, "
          "persistence or performance behavior is covered.")
    if reasons:
        for r in reasons:
            print("FAIL: %s" % r)
        print("RESULT: FAIL")
        return 1
    print("RESULT: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
