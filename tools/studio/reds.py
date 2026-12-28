#!/usr/bin/env python3
"""Judges the unit tests that have just run: red only for a test that is not in known-red.txt. reds.py PART [again]

Many tests use random bodies, so a newly red one runs a second time ("again") and counts only if it is red twice.
Without "again" the newly red ones are written to /tmp/again for Gradle: --tests *Name.method ...

known-red.txt holds the tests that were red on the trunk when the checks began. It only gets shorter.
"""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RESULTS = ROOT / "pico/app/build/test-results/testDebugUnitTest"
KNOWN = Path(__file__).with_name("known-red.txt")


def say(kind, title, lines):
    print(f"::{kind} title={title}::" + "%0A".join(lines))      # an annotation: can be read without the log


def why():
    """What Gradle said when nothing ran, so that it can be read without the log."""
    log = Path("/tmp/tests.log")
    lines = log.read_text(errors="replace").splitlines() if log.exists() else []
    told = [n for n, s in enumerate(lines) if s.startswith("e: ") or any(w in s for w in ("went wrong", "OutOfMemory", "exit value", "Could not", "No space"))]
    return [lines[m][:300] for n in told[:8] for m in range(n, min(n + 4, len(lines)))] + lines[-12:]


known = {s.strip() for s in KNOWN.read_text().splitlines() if s.strip() and not s.startswith("#")}
ran, red, took = set(), {}, {}
for file in RESULTS.glob("TEST-*.xml"):
    suite = ET.parse(file).getroot()
    took[suite.get("name", "").rsplit(".", 1)[-1]] = float(suite.get("time") or 0)
    for case in suite.iter("testcase"):
        name = f"{case.get('classname').rsplit('.', 1)[-1]}.{case.get('name')}"
        if case.find("skipped") is not None:
            continue
        ran.add(name)
        failure = case.find("failure")
        if failure is not None:
            red[name] = (failure.get("message") or failure.get("type") or "").split("\n")[0][:160]
part, again = f"part {sys.argv[1]}", sys.argv[2:] == ["again"]
if not ran:
    say("error", f"No test ran in {part}", ["The build failed or the tests died:"] + why())
    sys.exit(1)
new = sorted(red.keys() - known)
if again:
    say("error" if new else "notice", f"{len(new)} newly red twice in {part}", [f"{n}: {red[n]}" for n in new] or ["The newly red ones were green the second time: chance."])
    sys.exit(1 if new else 0)
slow = sorted(took.items(), key=lambda x: -x[1])
say("notice", f"Time by class ({part})", [f"{sum(took.values()):.0f} s in {len(took)} classes"] + [f"{t:.0f} s {n}" for n, t in slow[:15]])
if green := sorted((known & ran) - red.keys()):
    say("notice", f"Green this time though in known-red.txt ({part})", green)
if old := sorted(red.keys() & known):
    say("notice", f"Red as before ({part})", [f"{n}: {red[n]}" for n in old])
if new:
    say("warning", f"Red once and not known ({part})", [f"{n}: {red[n]}" for n in new])
Path("/tmp/again").write_text(" ".join(f"--tests *{n}" for n in new))
print(f"{part}: {len(ran)} ran, {len(red)} red, {len(new)} of them new")
