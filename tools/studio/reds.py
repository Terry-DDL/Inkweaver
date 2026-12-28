#!/usr/bin/env python3
"""Judges the unit tests that have just run: red only for a test that is not in known-red.txt. reds.py [PART]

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


known = {s.strip() for s in KNOWN.read_text().splitlines() if s.strip() and not s.startswith("#")}
ran, red = set(), {}
for file in RESULTS.glob("TEST-*.xml"):
    for case in ET.parse(file).getroot().iter("testcase"):
        name = f"{case.get('classname').rsplit('.', 1)[-1]}.{case.get('name')}"
        if case.find("skipped") is not None:
            continue
        ran.add(name)
        failure = case.find("failure")
        if failure is not None:
            red[name] = (failure.get("message") or failure.get("type") or "").split("\n")[0][:160]
part = f"part {sys.argv[1]}" if len(sys.argv) > 1 else "all"
if not ran:
    say("error", f"No test ran, {part}", ["The build failed or the tests died, see the step before."])
    sys.exit(1)
new = sorted(red.keys() - known)
print(f"{part}: {len(ran)} ran, {len(red)} red, {len(new)} of them new")
if green := sorted((known & ran) - red.keys()):
    say("notice", f"Green now, take out of known-red.txt, {part}", green)
if old := sorted(red.keys() & known):
    say("notice", f"Red as before, {part}", [f"{n}: {red[n]}" for n in old])
if new:
    say("error", f"{len(new)} newly red, {part}", [f"{n}: {red[n]}" for n in new])
    sys.exit(1)
