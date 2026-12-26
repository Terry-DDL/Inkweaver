#!/usr/bin/env python3
"""Checks docs/third-party.md against a build. See that page for the commands."""
import re
import sys
import zipfile
from fnmatch import fnmatch
from pathlib import Path

PAGE = Path(__file__).resolve().parents[1] / "docs/third-party.md"
CACHE = Path.home() / ".gradle/caches/modules-2/files-2.1"
LINE = re.compile(r"--- ([\w.-]+):([\w.-]+)(?::(?:\{strictly )?([\w.-]+)\}?)?(?: -> ([\w.-]+))?(?: \(.\))?\s*$")


def rows(title):
    section = PAGE.read_text(encoding="utf-8").split("## %s\n" % title, 1)[1].split("\n## ", 1)[0]
    cells = [[c.strip() for c in line.strip("|").split("|")] for line in section.splitlines() if line.startswith("| `")]
    return [(c[0], c[-1]) for c in cells]


def libraries(report):
    """(group, name, version) of every module in a `gradlew dependencies` report."""
    found = {}
    for line in Path(report).read_text(encoding="utf-8").splitlines():
        m = LINE.search(line)
        if m:
            found[(m[1], m[2])] = m[4] or m[3] or found.get((m[1], m[2]))
    return [(g, n, v) for (g, n), v in sorted(found.items())]


def main(report, apk):
    faults = []
    table = []
    for first, licence in rows("Libraries"):
        pattern = first.split("`")[1]
        version = re.search(r"versions? (\d+)", first)
        table.append((pattern, version and version[1], licence))
    modules = libraries(report)
    if not modules:
        faults.append("no library found in %s" % report)
    for group, name, version in modules:
        match = [lic for pattern, major, lic in table
                 if fnmatch(group, pattern) and (not major or (version or "").split(".")[0] == major)]
        if not match:
            faults.append("not listed: %s:%s:%s" % (group, name, version))
            continue
        for pom in CACHE.glob("%s/%s/%s/*/*.pom" % (group, name, version)):
            for stated in re.findall(r"<license>.*?<name>(.*?)</name>", pom.read_text(encoding="utf-8"), re.S):
                if ("Apache" in stated) != match[0].startswith("Apache"):
                    faults.append("%s:%s states %r, the page says %r" % (group, name, stated, match[0]))
    files = [first.split("`")[1] for first, _ in rows("Files in the app")]
    with zipfile.ZipFile(apk) as z:
        for entry in z.namelist():
            if entry.startswith(("assets/", "lib/", "res/font")) and not any(fnmatch(entry, p) for p in files):
                faults.append("not listed: " + entry)
    print("\n".join(faults) or "%d libraries and the files of the APK are all listed" % len(modules))
    return 1 if faults else 0


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    sys.exit(main(*sys.argv[1:]))
