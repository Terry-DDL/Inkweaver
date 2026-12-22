#!/usr/bin/env python3
"""Checks the design bridge without the AI. A small script stands in for the Antigravity CLI."""
import contextlib
import http.client
import io
import json
import os
import sys
import tempfile
import threading
import time
from pathlib import Path

sys.dont_write_bytecode = True
from bridge import FIXTURE, MAX_PICTURE, PNG, Bridge
from designer import CliDesigner, FakeDesigner

SECRET = "someone@example.com"
STUB = """#!%s
import json, os, sys, time
from pathlib import Path
mode = Path(%r, "mode").read_text()
prompt = sys.argv[sys.argv.index("-p") + 1]
picture = Path(next(w for w in prompt.split() if w.endswith("drawing.png")))
agent = Path(".agents/agents/inkweaver-designer.md").read_text()
assert picture.is_absolute() and picture.read_bytes().startswith(b"\\x89PNG") and "excludeDefaultComponents: true" in agent
Path(%r, "pid").write_text(str(os.getpid()))
if mode == "slow": time.sleep(30)
if mode == "crash": print("no quota for %s", file=sys.stderr); sys.exit(3)
if mode == "noise": print("sign in as %s"); sys.exit(0)
text = "I would rather not." if mode == "refuse" else '{"parts":[]}'
print(json.dumps({"status": "SUCCESS", "response": text, "usage": {"total_tokens": 5}}))
"""


def post(port, body=PNG, path="/design", kind="image/png", host=None, length=None):
    c = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
    headers = {"Content-Type": kind, "Host": host or "127.0.0.1:%d" % port, "Content-Length": str(length or len(body))}
    c.request("POST", path, body, headers)
    r = c.getresponse()
    return r.status, r.read().decode()


def health(port):
    c = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
    c.request("GET", "/health")
    return json.loads(c.getresponse().read())


def expect(name, got, want):
    if got != want:
        raise SystemExit("FAIL %s: expected %r, got %r" % (name, want, got))
    print("PASS", name, file=sys.__stdout__)


def wait(condition, seconds=3):
    end = time.monotonic() + seconds
    while not condition() and time.monotonic() < end:
        time.sleep(0.05)
    return condition()


def alive(pid):
    try:
        os.kill(pid, 0)
        return True
    except ProcessLookupError:
        return False


@contextlib.contextmanager
def serving(designer):
    server = Bridge(0, designer)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        yield server.server_port
    finally:
        server.shutdown()
        server.server_close()


def check_requests():
    with serving(FakeDesigner(FIXTURE, 0)) as port:
        expect("a picture gets the fixture", post(port), (200, FIXTURE.read_text(encoding="utf-8")))
        expect("health", health(port), {"status": "ok", "busy": False})
        expect("another host name", post(port, host="evil.example:80")[0], 403)
        expect("another path", post(port, path="/")[0], 404)
        expect("a web form", post(port, kind="text/plain")[0], 415)
        expect("not a picture", post(port, b"GIF89a")[0], 400)
        expect("too large", post(port, length=MAX_PICTURE + 1)[0], 413)
        expect("a length that is not a number", post(port, length="-5")[0], 411)


def check_cli(folder):
    command, mode, pid = folder / "agy", folder / "mode", folder / "pid"
    command.write_text(STUB % (sys.executable, str(folder), str(folder), SECRET, SECRET))
    command.chmod(0o755)
    with serving(CliDesigner("any-model", 2, str(command))) as port:
        for name, want in (("design", (200, '{"parts":[]}')), ("refuse", (422, '{"error": "refused"}')),
                           ("crash", (502, '{"error": "upstream_failed"}')), ("noise", (502, '{"error": "upstream_failed"}')),
                           ("slow", (504, '{"error": "too_slow"}'))):
            mode.write_text(name)
            expect("the CLI: " + name, post(port), want)
        expect("a run over its limit is stopped", alive(int(pid.read_text())), False)

    mode.write_text("slow")
    pid.unlink()
    with serving(CliDesigner("any-model", 20, str(command))) as port:
        c = http.client.HTTPConnection("127.0.0.1", port)
        c.request("POST", "/design", PNG, {"Content-Type": "image/png"})
        expect("the run starts", wait(pid.exists), True)
        expect("one at a time", post(port), (503, '{"error": "busy"}'))
        c.close()
        expect("hanging up frees the bridge", wait(lambda: not health(port)["busy"]), True)
        expect("hanging up stops the run", alive(int(pid.read_text())), False)


def main():
    log = io.StringIO()
    with contextlib.redirect_stdout(log), tempfile.TemporaryDirectory() as folder:
        check_requests()
        check_cli(Path(folder))
    expect("no upstream text in the log", SECRET in log.getvalue(), False)


if __name__ == "__main__":
    main()
