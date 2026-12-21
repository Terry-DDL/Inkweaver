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
4. Supplementary: observer intersections and the legacy fixture rows. Every
   performed supplementary comparison counts: a mismatch or a reference error
   fails the run. NOT COMPARED is printed, with a reason, only when the check
   cannot run because the reference function is unavailable or no valid case
   defines observers.

Reference functions reused (no other solver is implemented here):
- tools/verify_whale.py   lift(x, y, depth)          -> ink
- tools/verify_lights.py  project(upper, lift(...))  -> front ([:2])
- tools/verify_whale.py   linked_ridge(x, y, depth)  -> ridge
- tools/verify_lights.py  project(observer, lift(...)) -> observer (supplementary)
- tools/verify_lights.py  thread(paper_x, height)    -> legacy (supplementary)

Exit codes: 0 every performed comparison (mandatory and supplementary) passed;
1 any mandatory or supplementary comparison failed, a mandatory comparison was
missing or unsupported, the mandatory total count was zero, the legacy fixture
was unreadable or empty, an import failed or the comparison self-check failed;
otherwise the checker's own nonzero code (2 for a format error). This script
never writes to any file.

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

# Reference functions as imported, kept for the in-memory self-check so that
# its known-good baseline does not depend on later attribute changes.
_IMPORTED_PROJECT = getattr(verify_lights, "project", None)
_IMPORTED_THREAD = getattr(verify_lights, "thread", None)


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

def _field_counts():
    return {"expected": 0, "compared": 0, "failed": 0, "unsupported": 0}


def _new_counts():
    return {f: _field_counts() for f in MANDATORY}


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


# ---------------------------------------------------------------------------
# Supplementary comparisons (a failed comparison fails the run)
# ---------------------------------------------------------------------------
#
# Each returns the same counters as a mandatory field plus:
#   "not_compared": reason string when the check genuinely cannot run
#                   (reference function unavailable, no observers defined),
#                   otherwise None;
#   "errors":       list of reasons the check could not be performed on its
#                   input (these fail the run, they are not NOT COMPARED).
# A comparison that raises any exception counts as compared and failed.

def _supplementary_result():
    result = _field_counts()
    result["not_compared"] = None
    result["errors"] = []
    return result


def _quiet(*_args):
    pass


def supplementary_observer(cases, project=None, report=print):
    result = _supplementary_result()
    if project is None:
        project = getattr(verify_lights, "project", None)
    if not callable(project):
        result["not_compared"] = "reference function verify_lights.project unavailable"
        report("  NOT COMPARED: observer: %s" % result["not_compared"])
        return result
    for case in cases:
        observers = case.get("observers") or []
        if not observers:
            continue
        for si, step in enumerate(case["steps"]):
            for pi, ((x, y), d) in enumerate(zip(step["points"], step["depths"])):
                for oi, o in enumerate(observers):
                    result["expected"] += 1
                    result["compared"] += 1
                    expected = None
                    try:
                        expected = step["expected"][pi]["observer"][oi]
                        observed = list(project(tuple(o), verify_whale.lift(x, y, d)))
                        problem = check_geometry.compare_vectors(observed, expected)
                    except Exception as err:  # any error on an existing point fails
                        observed, problem = "%s: %s" % (type(err).__name__, err), "reference error"
                    if problem is not None:
                        result["failed"] += 1
                        report("  DISAGREE case=%s step=%d point=%d field=observer[%d] "
                               "expected=%r observed=%r (%s)"
                               % (case["id"], si, pi, oi, expected, observed, problem))
    if result["expected"] == 0:
        result["not_compared"] = "no valid case defines observers"
        report("  NOT COMPARED: observer: %s" % result["not_compared"])
        return result
    report("  observer: required=%d compared=%d failed=%d"
           % (result["expected"], result["compared"], result["failed"]))
    return result


def _load_legacy_rows():
    """Legacy fixture rows; raises FormatError, KeyError or TypeError."""
    rows = check_geometry.load_json_file(FIXTURE_PATH)["reference_points"]
    if not isinstance(rows, list):
        raise TypeError("reference_points is not a list")
    return rows


def supplementary_legacy(rows=None, thread=None, report=print):
    result = _supplementary_result()
    if thread is None:
        thread = getattr(verify_lights, "thread", None)
    if not callable(thread):
        result["not_compared"] = "reference function verify_lights.thread unavailable"
        report("  NOT COMPARED: legacy: %s" % result["not_compared"])
        return result
    if rows is None:
        try:
            rows = _load_legacy_rows()
        except (check_geometry.FormatError, KeyError, TypeError) as err:
            result["errors"].append("legacy fixture unreadable: %s" % (err,))
            report("  legacy: FAILED, fixture unreadable: %s" % (err,))
            return result
    for ri, row in enumerate(rows):
        result["expected"] += 1
        result["compared"] += 1
        expected = None
        try:
            expected = row["thread_xyz"]
            observed = list(thread(row["paper_x"], row["height"]))
            problem = check_geometry.compare_vectors(observed, expected)
        except Exception as err:  # any error on an existing row fails
            observed, problem = "%s: %s" % (type(err).__name__, err), "reference error"
        if problem is not None:
            result["failed"] += 1
            report("  DISAGREE legacy row=%d expected=%r observed=%r (%s)"
                   % (ri, expected, observed, problem))
    if result["expected"] == 0:
        result["errors"].append("legacy fixture has no reference_points")
        report("  legacy: FAILED, fixture has no reference_points")
        return result
    report("  legacy: required=%d compared=%d failed=%d"
           % (result["expected"], result["compared"], result["failed"]))
    return result


def supplementary_verdict(label, result):
    """List of reasons a supplementary check fails; empty means pass or NOT COMPARED."""
    reasons = ["%s: %s" % (label, e) for e in result["errors"]]
    if result["not_compared"] is not None and result["compared"] == 0 and not reasons:
        return reasons
    if result["compared"] != result["expected"]:
        reasons.append("%s: compared %d of %d required"
                       % (label, result["compared"], result["expected"]))
    if result["failed"]:
        reasons.append("%s: %d of %d failed"
                       % (label, result["failed"], result["compared"]))
    return reasons


def final_reasons(totals, observer, legacy, guard_ok):
    """Single verdict path: mandatory, then supplementary, then self-check."""
    reasons = ["mandatory %s" % r for r in verdict(totals)]
    reasons += ["supplementary %s" % r for r in supplementary_verdict("observer", observer)]
    reasons += ["supplementary %s" % r for r in supplementary_verdict("legacy", legacy)]
    if not guard_ok:
        reasons.append("comparison self-check failed")
    return reasons


# ---------------------------------------------------------------------------
# In-memory self-check of the counting rule and the final verdict
# ---------------------------------------------------------------------------

# Values below are copied from geometry_cases.json (observer_parallax, step 0,
# point 0) and fixtures/ridges.json (reference_points row 1).
_SELF_SIDEWAYS = (0.2, 0.3, 0.0)
_SELF_OBSERVER_CASE = [{"id": "self_check_observer", "observers": [[0.0, 0.3, 0.0], [0.2, 0.3, 0.0]],
                        "steps": [{"points": [[0.25, 0.5]], "depths": [0.4],
                                   "expected": [{"observer": [[0.25, 0.5, 2.0], [0.2, 0.5, 2.0]]}]}]}]
_SELF_LEGACY_ROWS = [{"paper_x": 0.3, "height": 0.3,
                      "thread_xyz": [0.2, 0.1, 1.3333333333333333]}]


def guard_self_check():
    """In-memory proof that the verdict rejects empty, unsupported and mismatched runs.

    Faults are injected through parameters only; no module attribute is changed.
    """
    _, empty_totals, _ = compare_cases([], ADAPTERS)
    one_case = [{"id": "self_check", "steps": [{
        "points": [[0.0, 0.3]], "depths": [0.0],
        "expected": [{"ink": [0.0, 0.3, 2.0], "front": [0.0, 0.3], "ridge": [0.0, 0.3]}],
    }]}]
    _, missing_totals, _ = compare_cases(one_case, {"ink": _ink, "front": _front})
    _, full_totals, _ = compare_cases(one_case, ADAPTERS)

    real_project, real_thread = _IMPORTED_PROJECT, _IMPORTED_THREAD

    def upper_for_sideways(light, point):  # IW03-R1 fault (a)
        if tuple(float(v) for v in light) == _SELF_SIDEWAYS:
            return real_project(verify_lights.upper, point)
        return real_project(light, point)

    def flat_thread(paper_x, _height):  # IW03-R1 fault (b)
        return [paper_x, 0, 2]

    obs_ok = supplementary_observer(_SELF_OBSERVER_CASE, real_project, _quiet)
    obs_bad = supplementary_observer(_SELF_OBSERVER_CASE, upper_for_sideways, _quiet)
    leg_ok = supplementary_legacy(_SELF_LEGACY_ROWS, real_thread, _quiet)
    leg_bad = supplementary_legacy(_SELF_LEGACY_ROWS, flat_thread, _quiet)

    results = [
        ("empty case list fails", bool(verdict(empty_totals))),
        ("missing ridge adapter fails", bool(verdict(missing_totals))),
        ("complete in-memory case passes", not verdict(full_totals)),
        ("clean in-memory run passes final verdict",
         not final_reasons(full_totals, obs_ok, leg_ok, True)),
        ("observer upper-eye substitution fails final verdict",
         obs_bad["failed"] == 1 and bool(final_reasons(full_totals, obs_bad, leg_ok, True))),
        ("legacy [paper_x, 0, 2] thread fails final verdict",
         leg_bad["failed"] == 1 and bool(final_reasons(full_totals, obs_ok, leg_bad, True))),
    ]
    ok = True
    for label, passed in results:
        print("  self-check %s: %s" % (label, "ok" if passed else "FAILED"))
        ok = ok and passed
    return ok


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

    print("Comparison self-check (counting rule and final verdict):")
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
    print("== Supplementary comparison (a failed comparison fails the run) ==")
    observer = supplementary_observer(cases)
    legacy = supplementary_legacy()

    reasons = final_reasons(totals, observer, legacy, guard_ok)
    print()
    print("Summary:")
    print("  mandatory: required=%d compared=%d failed=%d unsupported=%d"
          % (grand["expected"], grand["compared"], grand["failed"], grand["unsupported"]))
    for label, result in (("observer", observer), ("legacy", legacy)):
        if result["not_compared"] is not None:
            print("  supplementary %s: NOT COMPARED: %s" % (label, result["not_compared"]))
        else:
            print("  supplementary %s: required=%d compared=%d failed=%d%s"
                  % (label, result["expected"], result["compared"], result["failed"],
                     "".join("; %s" % e for e in result["errors"])))
    print("  self-check: %s" % ("ok" if guard_ok else "FAILED"))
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
