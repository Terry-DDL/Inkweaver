#!/usr/bin/env python3
"""Checks the design bridge without the AI. A small script stands in for the Antigravity CLI, a small server for the Gemini API."""
import base64
import contextlib
import http.client
import io
import json
import os
import subprocess
import sys
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.dont_write_bytecode = True
from api_designer import ApiDesigner, Ledger
from bridge import FIXTURE, MAX_PICTURE, PNG, Bridge
from designer import CliDesigner, FakeDesigner

SECRET = "someone@example.com"
KEY = "test-key-0123456789"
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


def post(port, body=PNG, path="/design", kind="image/png", host=None, length=None, extra_headers=None):
    c = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
    headers = {"Content-Type": kind, "Host": host or "127.0.0.1:%d" % port, "Content-Length": str(length or len(body))}
    if extra_headers:
        headers.update(extra_headers)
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
def serving(designer, **kwargs):
    server = Bridge(0, designer, **kwargs)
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


class FakeApi(BaseHTTPRequestHandler):
    """Speaks like https://ai.google.dev/api/interactions-api. The server holds `mode` (or a per-call list `modes`), and keeps what it was sent."""

    def log_message(self, *args):
        pass

    def do_POST(self):
        s = self.server
        sent = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        s.seen.append((self.path, dict(self.headers), sent))
        mode = s.modes.pop(0) if s.modes else s.mode
        if mode == "slow":
            s.hung_up = self.connection.recv(1) == b""
            return
        status = {"quota": 429, "down": 503, "key": 400}.get(mode, 200)
        text = {"refuse": "I would rather not."}.get(mode, '{"parts":[]}')
        body = {"status": {"long": "incomplete", "failed": "failed"}.get(mode, "completed"), "steps": [
            {"type": "thought", "summary": [{"type": "text", "text": "{thinking}"}]},
            {"type": "model_output", "content": [{"type": "text", "text": text}]}],
            "usage": {"total_input_tokens": 3000, "total_cached_tokens": 1000, "total_output_tokens": 1500, "total_thought_tokens": 500}}
        data = json.dumps(body if status == 200 else {"error": {"message": "%s used %s" % (SECRET, KEY)}}).encode()
        if mode == "broken":
            data = data[:40]
        self.send_response(status)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


def check_api(folder):
    api = ThreadingHTTPServer(("127.0.0.1", 0), FakeApi)
    api.mode, api.modes, api.seen, api.hung_up = "ok", [], [], False
    threading.Thread(target=api.serve_forever, daemon=True).start()
    url = "http://127.0.0.1:%d/v1beta/interactions" % api.server_port
    book = folder / "used" / "day.json"

    def ask(mode, daily=40, limit=2, modes=None, level="low"):
        api.mode = mode
        api.modes = list(modes) if modes else []
        with serving(ApiDesigner(KEY, level, limit, Ledger(book, daily), url)) as port:
            return post(port)

    expect("the API: design", ask("ok"), (200, '{"parts":[]}'))
    path, headers, sent = api.seen[0]
    expect("the key is only in its header", (headers["x-goog-api-key"], KEY in path, KEY in json.dumps(sent)), (KEY, False, False))
    expect("picture and prompt go together", (base64.b64decode(sent["input"][1]["data"]), "JSON" in sent["system_instruction"]), (PNG, True))
    expect("limits are sent", (sent["generation_config"]["thinking_level"], sent["generation_config"]["max_output_tokens"], sent["store"]), ("low", 10000, False))
    # 2000 new, 1000 cached and 2000 written tokens.
    expect("the price of the day", {k: v for k, v in json.loads(book.read_text()).items() if k != "day"}, {"requests": 1, "usd": 0.018075, "total_usd": 0.018075})

    # Busy/quota fall back once to the second model and refund the refused slot.
    before = len(api.seen)
    expect("busy then second model", ask("ok", modes=["down", "ok"], level="minimal"), (200, '{"parts":[]}'))
    expect("two models tried on busy", [x[2]["model"] for x in api.seen[before:]], ["gemini-helium", "gemini-3.8-flash"])
    expect("minimal clamped for gemini-3.8-flash", api.seen[-1][2]["generation_config"]["thinking_level"], "low")
    expect("busy fallback counts once", json.loads(book.read_text())["requests"], 2)
    # Second model price: 2000 * 0.75 + 1000 * 0.075 + 2000 * 3.75 = 9075 / 1e6 = 0.009075
    expect("second model price recorded", json.loads(book.read_text())["usd"], round(0.018075 + 0.009075, 6))

    before = len(api.seen)
    expect("both busy returns 502", ask("down", modes=["down", "down"]), (502, '{"error": "upstream_failed"}'))
    expect("both busy asked both models", len(api.seen) - before, 2)
    expect("both busy refunds both slots", json.loads(book.read_text())["requests"], 2)

    before = len(api.seen)
    expect("both quota returns 429", ask("quota", modes=["quota", "quota"]), (429, '{"error": "no_quota"}'))
    expect("both quota refunds both slots", json.loads(book.read_text())["requests"], 2)

    # Non-retryable failures ask only once and stay counted.
    expected_count = 2
    for mode, status, word in (("refuse", 422, "refused"), ("key", 502, "upstream_failed"),
                               ("broken", 502, "upstream_failed"), ("failed", 502, "upstream_failed"),
                               ("long", 502, "cut_off"), ("slow", 504, "too_slow")):
        before = len(api.seen)
        expect("the API: " + mode, ask(mode, limit=0.6 if mode == "slow" else 2), (status, json.dumps({"error": word})))
        expect("asked once: " + mode, len(api.seen) - before, 1)
        expected_count += 1
        expect("counted: " + mode, json.loads(book.read_text())["requests"], expected_count)
    expect("a slow request is hung up", wait(lambda: api.hung_up), True)

    api.mode, api.modes, api.hung_up = "slow", [], False
    seen_before = len(api.seen)
    with serving(ApiDesigner(KEY, "low", 20, Ledger(book, 40), url)) as port:
        c = http.client.HTTPConnection("127.0.0.1", port)
        c.request("POST", "/design", PNG, {"Content-Type": "image/png"})
        expect("the request starts", wait(lambda: len(api.seen) == seen_before + 1), True)
        c.close()
        expect("hanging up ends the request", wait(lambda: api.hung_up), True)
        expect("and frees the bridge", wait(lambda: not health(port)["busy"]), True)
        expected_count += 1

    expect("every non-refused request counts", json.loads(book.read_text())["requests"], expected_count)
    seen_before = len(api.seen)
    expect("the limit of the day", ask("ok", daily=expected_count), (429, '{"error": "daily_limit"}'))
    expect("nothing was sent", len(api.seen), seen_before)
    book.write_text(json.dumps({"day": "2000-01-01", "requests": expected_count, "usd": 1}))
    expect("a new day", ask("ok", daily=expected_count)[0], 200)
    book.write_text("{")
    expect("a broken count stops the bridge", stops(lambda: Ledger(book, 40)), True)
    api.shutdown()
    api.server_close()


def stops(run):
    try:
        run()
    except SystemExit as e:
        print(e)
        return True
    return False


def check_hosted(folder):
    api = ThreadingHTTPServer(("127.0.0.1", 0), FakeApi)
    api.mode, api.modes, api.seen, api.hung_up = "ok", [], [], False
    threading.Thread(target=api.serve_forever, daemon=True).start()
    url = "http://127.0.0.1:%d/v1beta/interactions" % api.server_port
    book = folder / "hosted" / "usage.json"
    caller_a = "203.0.113.42"
    caller_b = "198.51.100.7"

    # Hosted mode accepts non-localhost Host, rejects bad pictures before charging or rate limiting.
    with serving(ApiDesigner(KEY, "low", 2, Ledger(book, 10, 1.0), url),
                 hosted=True, max_concurrent=2, per_minute=2) as port:
        expect("hosted: rejects wrong content type", post(port, kind="text/plain", host="ink.example", extra_headers={"X-Forwarded-For": caller_a})[0], 415)
        expect("hosted: rejects non-PNG", post(port, b"GIF89a", host="ink.example", extra_headers={"X-Forwarded-For": caller_a})[0], 400)
        expect("hosted: rejects too large", post(port, length=MAX_PICTURE + 1, host="ink.example", extra_headers={"X-Forwarded-For": caller_a})[0], 413)
        expect("hosted: rejects bad length", post(port, length="-5", host="ink.example", extra_headers={"X-Forwarded-For": caller_a})[0], 411)
        expect("hosted: bad pictures sent nothing", len(api.seen), 0)

        # Per-caller rate limit: 2 allowed for caller_a, 3rd refused; caller_b still allowed.
        expect("hosted: caller A 1", post(port, host="ink.example", extra_headers={"X-Forwarded-For": caller_a})[0], 200)
        expect("hosted: caller A 2", post(port, host="ink.example", extra_headers={"X-Forwarded-For": caller_a})[0], 200)
        expect("hosted: caller A rate limited", post(port, host="ink.example", extra_headers={"X-Forwarded-For": caller_a}), (429, '{"error": "rate_limit"}'))
        expect("hosted: caller B allowed", post(port, host="ink.example", extra_headers={"X-Forwarded-For": caller_b})[0], 200)
        expect("hosted: only 3 upstream calls", len(api.seen), 3)

    # Restart persistence: new Ledger on same file preserves requests and total_usd.
    restarted = Ledger(book, daily=10, total_usd_limit=1.0)
    saved = json.loads(book.read_text())
    expect("hosted: restart keeps count", saved["requests"], 3)
    expect("hosted: restart keeps total_usd", saved["total_usd"], round(0.018075 * 3, 6))
    expect("hosted: caller IP not in ledger", caller_a in book.read_text() or caller_b in book.read_text(), False)

    # Budget cap survives day rollover.
    book.write_text(json.dumps({"day": "2000-01-01", "requests": 99, "usd": 0.5, "total_usd": 1.0}))
    with serving(ApiDesigner(KEY, "low", 2, Ledger(book, 10, 1.0), url),
                 hosted=True, max_concurrent=2, per_minute=10) as port:
        seen_before = len(api.seen)
        expect("hosted: budget cap across days", post(port, host="ink.example"), (429, '{"error": "budget_limit"}'))
        expect("hosted: budget cap sends nothing", len(api.seen), seen_before)

    # Concurrency limit: 2 slow requests run together, 3rd returns 503 immediately without queueing.
    book.write_text(json.dumps({"day": "2000-01-01", "requests": 0, "usd": 0.0, "total_usd": 0.0}))
    api.mode = "slow"
    seen_before = len(api.seen)
    with serving(ApiDesigner(KEY, "low", 20, Ledger(book, 10, 10.0), url),
                 hosted=True, max_concurrent=2, per_minute=10) as port:
        c1 = http.client.HTTPConnection("127.0.0.1", port)
        c2 = http.client.HTTPConnection("127.0.0.1", port)
        c1.request("POST", "/design", PNG, {"Content-Type": "image/png", "Host": "ink.example"})
        c2.request("POST", "/design", PNG, {"Content-Type": "image/png", "Host": "ink.example"})
        expect("hosted: two requests run at once", wait(lambda: len(api.seen) == seen_before + 2), True)
        expect("hosted: health reports busy at cap", health(port)["busy"], True)
        expect("hosted: third request refused immediately", post(port, host="ink.example"), (503, '{"error": "busy"}'))
        c1.close()
        c2.close()
        expect("hosted: health clears after hangup", wait(lambda: not health(port)["busy"]), True)

    # Pause kill switch keeps /health 200 and refuses /design immediately.
    with serving(ApiDesigner(KEY, "low", 2, restarted, url),
                 hosted=True, max_concurrent=2, per_minute=10, paused=True) as port:
        expect("hosted: paused health", health(port), {"status": "ok", "busy": False, "paused": True})
        seen_before = len(api.seen)
        expect("hosted: paused design", post(port, host="ink.example"), (503, '{"error": "paused"}'))
        expect("hosted: paused sends nothing", len(api.seen), seen_before)

    # CLI flags: hosted mode refuses --fake and --keep, and never reads keychain.
    script = Path(__file__).parent / "bridge.py"
    expect("hosted: rejects --fake", subprocess.run([sys.executable, "-B", str(script), "--hosted", "--fake"], capture_output=True).returncode != 0, True)
    expect("hosted: rejects --keep", subprocess.run([sys.executable, "-B", str(script), "--hosted", "--keep", str(folder / "k")], env=dict(os.environ, GEMINI_API_KEY=KEY), capture_output=True).returncode != 0, True)
    expect("hosted: missing key fails without keychain", subprocess.run([sys.executable, "-B", str(script), "--hosted"], env={k: v for k, v in os.environ.items() if k != "GEMINI_API_KEY"}, capture_output=True).returncode != 0, True)

    api.shutdown()
    api.server_close()


def check_key():
    """In a process of its own, without a keychain, so that no real key is ever read here."""
    def start(key):
        code = "import os, api_designer as a; a.os.path.exists = lambda p: False; print('ready', len(a.read_key()))"
        run = subprocess.run([sys.executable, "-B", "-c", code], cwd=Path(__file__).parent, env=dict(os.environ, GEMINI_API_KEY=key), capture_output=True, text=True)
        print(run.stdout, run.stderr)
        return run.returncode, "security add-generic-password" in run.stderr
    expect("a key", start(KEY)[0], 0)
    expect("no key", start(""), (1, True))
    expect("a key with a line break inside", start(KEY + "\nX: 1"), (1, True))


def main():
    log = io.StringIO()
    with contextlib.redirect_stdout(log), tempfile.TemporaryDirectory() as folder:
        check_requests()
        check_cli(Path(folder))
        check_api(Path(folder))
        check_hosted(Path(folder))
        check_key()
    expect("no upstream text in the log", SECRET in log.getvalue(), False)
    expect("no key in the log", KEY in log.getvalue(), False)
    expect("no caller IP in the log", "203.0.113.42" in log.getvalue() or "198.51.100.7" in log.getvalue(), False)
    expect("tokens and price in the log", "3000 in (1000 cached), 1500 out, 500 thinking, about $0.0181. Today: 1 of 40" in log.getvalue(), True)


if __name__ == "__main__":
    main()
