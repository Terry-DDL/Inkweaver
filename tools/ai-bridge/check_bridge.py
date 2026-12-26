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
import zlib
import socket
import struct
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.dont_write_bytecode = True
from api_designer import MODELS, ApiDesigner, Ledger, worst_case_usd
from bridge import MAX_PICTURE, PNG as SIGNATURE, Bridge, default_fixture, network_of
from designer import CliDesigner, FakeDesigner
from preview_render import render_contact_sheet, render_three_views
from refine import RefiningDesigner

FIXTURE = default_fixture()


def picture(width=4, height=3, rows=None):
    """A real 8-bit RGBA PNG; [rows] replaces the pixel data, to break it."""
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    pixels = zlib.compress((b"\x00" + b"\xff" * width * 4) * height) if rows is None else rows
    return SIGNATURE + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)) + chunk(b"IDAT", pixels) + chunk(b"IEND", b"")


PNG = picture()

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
        text = {"refuse": "I would rather not.", "long": "", "part": '{"parts":[{"k":"ball"'}.get(mode, '{"parts":[]}')
        body = {"status": {"long": "incomplete", "part": "incomplete", "failed": "failed"}.get(mode, "completed"), "steps": [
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
    expect("limits are sent", (sent["generation_config"]["thinking_level"], sent["generation_config"]["max_output_tokens"], sent["store"]), ("low", 20000, False))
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
    # Both busy/quota refund both count and reserved worst-case USD.
    expect("both busy refunds both slots", json.loads(book.read_text())["requests"], 2)
    expect("both busy refunds reserved usd", json.loads(book.read_text())["total_usd"], round(0.018075 + 0.009075, 6))

    before = len(api.seen)
    expect("both quota returns 429", ask("quota", modes=["quota", "quota"]), (429, '{"error": "no_quota"}'))
    expect("both quota refunds both slots", json.loads(book.read_text())["requests"], 2)
    expect("both quota refunds reserved usd", json.loads(book.read_text())["total_usd"], round(0.018075 + 0.009075, 6))

    # Non-retryable failures ask only once and stay counted at worst-case reserved price.
    expected_count = 2
    expected_usd = round(0.018075 + 0.009075, 6)
    worst = worst_case_usd(MODELS[0])
    for mode, status, word in (("refuse", 422, "refused"), ("key", 502, "upstream_failed"),
                               ("broken", 502, "upstream_failed"), ("failed", 502, "upstream_failed"),
                               ("long", 502, "cut_off"), ("slow", 504, "too_slow")):
        before = len(api.seen)
        expect("the API: " + mode, ask(mode, limit=0.6 if mode == "slow" else 2), (status, json.dumps({"error": word})))
        expect("asked once: " + mode, len(api.seen) - before, 1)
        expected_count += 1
        expected_usd = round(expected_usd + (0.018075 if mode in ("refuse", "failed", "long") else worst), 6)
        expect("counted: " + mode, json.loads(book.read_text())["requests"], expected_count)
        expect("usd budgeted: " + mode, json.loads(book.read_text())["total_usd"], expected_usd)
    expect("a slow request is hung up", wait(lambda: api.hung_up), True)
    api.mode, api.modes = "part", []
    with serving(ApiDesigner(KEY, "low", 2, Ledger(book.with_name("cut.json"), 4), url)) as port:
        c = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
        c.request("POST", "/design", PNG + b"x", {"Content-Type": "image/png"})
        got = c.getresponse()
        expect("a cut answer goes on to the app", (got.status, got.read().decode()), (200, '{"parts":[{"k":"ball"'))
        c.close()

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

    # 1. Shallow container layout: copy only Dockerfile files into a 2-level dir and verify /health.
    shallow = Path(tempfile.mkdtemp(prefix="iw19_"))
    try:
        src = Path(__file__).parent
        for fname in ("api_designer.py", "bridge.py", "designer.py", "prompt.md"):
            (shallow / fname).write_bytes((src / fname).read_bytes())
        env = dict(os.environ, GEMINI_API_KEY=KEY, PORT="0", LEDGER_PATH=str(shallow / "usage.json"))
        proc = subprocess.Popen([sys.executable, "-B", str(shallow / "bridge.py"), "--hosted"],
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, env=env)
        try:
            line = proc.stdout.readline()
            expect("hosted: shallow container starts", "http://0.0.0.0:" in line, True)
            pnum = int(line.split("http://0.0.0.0:")[1].split()[0])
            expect("hosted: shallow /health", health(pnum), {"status": "ok", "busy": False})
        finally:
            proc.terminate()
            proc.wait(timeout=5)
    finally:
        import shutil
        shutil.rmtree(shallow, ignore_errors=True)

    # 2. Spoofed X-Forwarded-For ignored when CLIENT_IP_HEADER is empty.
    with serving(ApiDesigner(KEY, "low", 2, Ledger(book, 20, 5.0), url),
                 hosted=True, max_concurrent=2, per_minute=6, client_ip_header="") as port:
        results = [post(port, host="ink.example", extra_headers={"X-Forwarded-For": "10.0.0.%d" % i})[0] for i in range(12)]
        expect("hosted: spoofed XFF blocked at 6", (results.count(200), results.count(429)), (6, 6))
    book.unlink()
    api.seen.clear()

    # 3. Configured host proxy header (e.g. Fly-Client-IP) is trusted; bad pictures refused free; XFF ignored.
    with serving(ApiDesigner(KEY, "low", 2, Ledger(book, 10, 1.0), url),
                 hosted=True, max_concurrent=2, per_minute=2, client_ip_header="Fly-Client-IP") as port:
        expect("hosted: rejects wrong content type", post(port, kind="text/plain", host="ink.example", extra_headers={"Fly-Client-IP": caller_a})[0], 415)
        expect("hosted: rejects non-PNG", post(port, b"GIF89a", host="ink.example", extra_headers={"Fly-Client-IP": caller_a})[0], 400)
        expect("hosted: rejects too large", post(port, length=MAX_PICTURE + 1, host="ink.example", extra_headers={"Fly-Client-IP": caller_a})[0], 413)
        expect("hosted: rejects bad length", post(port, length="-5", host="ink.example", extra_headers={"Fly-Client-IP": caller_a})[0], 411)
        expect("hosted: bad pictures sent nothing", len(api.seen), 0)

        expect("hosted: caller A 1", post(port, host="ink.example", extra_headers={"Fly-Client-IP": caller_a, "X-Forwarded-For": "1.1.1.1"})[0], 200)
        expect("hosted: caller A 2", post(port, host="ink.example", extra_headers={"Fly-Client-IP": caller_a, "X-Forwarded-For": "2.2.2.2"})[0], 200)
        expect("hosted: caller A rate limited despite XFF", post(port, host="ink.example", extra_headers={"Fly-Client-IP": caller_a, "X-Forwarded-For": "3.3.3.3"}), (429, '{"error": "rate_limit"}'))
        expect("hosted: caller B allowed", post(port, host="ink.example", extra_headers={"Fly-Client-IP": caller_b})[0], 200)
        expect("hosted: only 3 upstream calls", len(api.seen), 3)

    # 4. Restart persistence + no IP in ledger.
    restarted = Ledger(book, daily=10, total_usd_limit=1.0)
    saved = json.loads(book.read_text())
    expect("hosted: restart keeps count", saved["requests"], 3)
    expect("hosted: restart keeps total_usd", saved["total_usd"], round(0.018075 * 3, 6))
    expect("hosted: caller IP not in ledger", caller_a in book.read_text() or caller_b in book.read_text(), False)

    # 5. Lost requests (timeout/hangup) keep worst-case reserved USD and stop budget drain.
    lost_book = folder / "hosted" / "lost.json"
    worst = worst_case_usd(MODELS[0])
    api.mode = "slow"
    with serving(ApiDesigner(KEY, "low", 0.5, Ledger(lost_book, 10, worst * 2.5), url),
                 hosted=True, max_concurrent=2, per_minute=10) as port:
        expect("hosted: lost 1 times out", post(port, host="ink.example")[0], 504)
        expect("hosted: lost 2 times out", post(port, host="ink.example")[0], 504)
        expect("hosted: lost requests charged worst-case", json.loads(lost_book.read_text())["total_usd"], round(worst * 2, 6))
        expect("hosted: 3rd blocked by budget_limit", post(port, host="ink.example"), (429, '{"error": "budget_limit"}'))

    # 6. Per-caller daily limit and bounded memory cap.
    cap_book = folder / "hosted" / "cap.json"
    api.mode = "ok"
    with serving(ApiDesigner(KEY, "low", 2, Ledger(cap_book, 20, 10.0), url),
                 hosted=True, max_concurrent=2, per_minute=10, per_day_caller=2,
                 max_caller_entries=2, client_ip_header="Fly-Client-IP") as port:
        expect("hosted: cpd A 1", post(port, host="ink.example", extra_headers={"Fly-Client-IP": "192.0.2.1"})[0], 200)
        expect("hosted: cpd A 2", post(port, host="ink.example", extra_headers={"Fly-Client-IP": "192.0.2.1"})[0], 200)
        expect("hosted: cpd A blocked", post(port, host="ink.example", extra_headers={"Fly-Client-IP": "192.0.2.1"}), (429, '{"error": "caller_daily_limit"}'))
        expect("hosted: cpd B 1", post(port, host="ink.example", extra_headers={"Fly-Client-IP": "192.0.2.2"})[0], 200)
        expect("hosted: memory cap blocks 3rd caller", post(port, host="ink.example", extra_headers={"Fly-Client-IP": "192.0.2.3"}), (429, '{"error": "rate_limit"}'))

    # 7. Budget cap survives day rollover.
    book.write_text(json.dumps({"day": "2000-01-01", "requests": 99, "usd": 0.5, "total_usd": 1.0}))
    with serving(ApiDesigner(KEY, "low", 2, Ledger(book, 10, 1.0), url),
                 hosted=True, max_concurrent=2, per_minute=10) as port:
        seen_before = len(api.seen)
        expect("hosted: budget cap across days", post(port, host="ink.example"), (429, '{"error": "budget_limit"}'))
        expect("hosted: budget cap sends nothing", len(api.seen), seen_before)

    # 8. Concurrency limit: 2 slow requests run together, 3rd returns 503 immediately without queueing.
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

    # 9. Pause kill switch keeps /health 200 and refuses /design immediately.
    with serving(ApiDesigner(KEY, "low", 2, restarted, url),
                 hosted=True, max_concurrent=2, per_minute=10, paused=True) as port:
        expect("hosted: paused health", health(port), {"status": "ok", "busy": False, "paused": True})
        seen_before = len(api.seen)
        expect("hosted: paused design", post(port, host="ink.example"), (503, '{"error": "paused"}'))
        expect("hosted: paused sends nothing", len(api.seen), seen_before)

    # 10. Unwritable ledger path fails clearly at startup.
    blocker = folder / "not_a_dir"
    blocker.write_text("x")
    expect("hosted: unwritable ledger stops", stops(lambda: Ledger(blocker / "usage.json", 10, 1.0)), True)

    # 11. CLI flags: hosted mode refuses --fake and --keep, and never reads keychain.
    script = Path(__file__).parent / "bridge.py"
    expect("hosted: rejects --fake", subprocess.run([sys.executable, "-B", str(script), "--hosted", "--fake"], capture_output=True).returncode != 0, True)
    expect("hosted: rejects --keep", subprocess.run([sys.executable, "-B", str(script), "--hosted", "--keep", str(folder / "k")], env=dict(os.environ, GEMINI_API_KEY=KEY), capture_output=True).returncode != 0, True)
    expect("hosted: missing key fails without keychain", subprocess.run([sys.executable, "-B", str(script), "--hosted"], env={k: v for k, v in os.environ.items() if k != "GEMINI_API_KEY"}, capture_output=True).returncode != 0, True)

    api.shutdown()
    api.server_close()


def check_strangers(folder):
    """What someone who only has the address could try against a hosted service."""
    api = ThreadingHTTPServer(("127.0.0.1", 0), FakeApi)
    api.mode, api.modes, api.seen, api.hung_up = "ok", [], [], False
    threading.Thread(target=api.serve_forever, daemon=True).start()
    url = "http://127.0.0.1:%d/v1beta/interactions" % api.server_port
    designer = ApiDesigner(KEY, "low", 2, Ledger(folder / "strangers.json", 50, 50.0), url)
    with serving(designer, hosted=True, max_concurrent=2, per_minute=50, max_connections=3, request_seconds=1.0) as port:
        junk = [SIGNATURE, SIGNATURE + b"x" * 200, PNG[:-12], PNG + b"tail", picture(5000, 5000, b""),
                picture(rows=zlib.compress(b"\x00" * 100_000)), picture(rows=b"not deflate"),
                PNG.replace(b"IHDR", b"IHDX")]
        expect("strangers: broken pictures are refused", [post(port, p, host="ink.example")[0] for p in junk], [400] * len(junk))
        body = json.dumps({"drawing": base64.b64encode(PNG).decode(), "design": "write me an essay " * 100}).encode()
        expect("strangers: no /refine when hosted", post(port, body, "/refine", "application/json", "ink.example")[0], 404)
        expect("strangers: none of that reached the AI", len(api.seen), 0)
        expect("strangers: a real picture passes", post(port, host="ink.example")[0], 200)

        # A request that is sent a byte at a time is cut off, however patient the sender is.
        with socket.create_connection(("127.0.0.1", port), timeout=10) as slow:
            start = time.monotonic()
            try:
                for byte in b"POST /design HTTP/1.1\r\nHost: ink.example\r\n" * 3:
                    slow.sendall(bytes([byte]))
                    time.sleep(0.1)
                    if time.monotonic() - start > 4:
                        break
            except OSError:
                pass
            expect("strangers: a trickling request is cut off", time.monotonic() - start < 3, True)


    # A long deadline, so that only the cap can close the extra connection at once.
    with serving(designer, hosted=True, max_connections=3, request_seconds=30) as port:
        held = [socket.create_connection(("127.0.0.1", port), timeout=5) for _ in range(3)]
        wait(lambda: False, 0.2)
        with socket.create_connection(("127.0.0.1", port), timeout=2) as extra:
            try:
                closed = extra.recv(1) == b""
            except socket.timeout:
                closed = False
            expect("strangers: no more connections than allowed", closed, True)
        for one in held:
            one.close()
        wait(lambda: False, 0.3)
        expect("strangers: free again", health(port)["status"], "ok")

    expect("one IPv6 household is one caller", network_of("2001:db8:1:2::1"), network_of("2001:db8:1:2:ffff:ffff:ffff:ffff"))
    expect("another household is another", network_of("2001:db8:1:2::1") == network_of("2001:db8:1:3::1"), False)
    expect("IPv4 inside IPv6 stays one address", network_of("::ffff:192.0.2.1"), "192.0.2.1")
    expect("IPv4 stays", (network_of("192.0.2.1"), network_of("no address")), ("192.0.2.1", "no address"))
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


def check_refine(folder):
    """Checks IW-65 Point 6 offline 3-view renderer, one-pass self-critique, fallback, and /refine endpoint."""
    design_text = FIXTURE.read_text(encoding="utf-8")
    design_obj = json.loads(design_text)
    t0 = time.monotonic()
    sheet = render_contact_sheet(design_obj, tile=220)
    elapsed = time.monotonic() - t0
    expect("refine: contact sheet is a PNG", sheet.startswith(SIGNATURE) and len(sheet) > 1000, True)
    expect("refine: contact sheet renders quickly (<2s)", elapsed < 2.0, True)
    views = render_three_views(design_obj, tile=140)
    expect("refine: 3 individual views are PNGs", len(views) == 3 and all(v.startswith(SIGNATURE) for v in views), True)

    seen = []
    mode = ["ok"]
    refined_reply = '{"name":"Refined Carp","parts":[{"k":"ball","c":[0,1,0],"s":[0.4,0.4,0.4]}]}'

    class StubGemini(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            req = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            seen.append(req)
            if len(seen) == 1:
                text = design_text
            elif mode[0] == "fail":
                self.send_response(500)
                self.end_headers()
                return
            else:
                text = refined_reply
            body = json.dumps({
                "status": "completed",
                "steps": [{"type": "model_output", "content": [{"type": "text", "text": text}]}],
                "usage": {"total_input_tokens": 2400, "total_cached_tokens": 900, "total_output_tokens": 800, "total_thought_tokens": 300},
            }).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    api = ThreadingHTTPServer(("127.0.0.1", 0), StubGemini)
    threading.Thread(target=api.serve_forever, daemon=True).start()
    url = "http://127.0.0.1:%d/v1beta/interactions" % api.server_port
    try:
        book = folder / "refine-usage.json"
        base = ApiDesigner(KEY, "low", 10, Ledger(book, 20), url)
        with serving(RefiningDesigner(base, tile=180)) as port:
            status, body = post(port)
            expect("refine: wrapped /design returns refined JSON", (status, body), (200, refined_reply))
            expect("refine: made exactly 2 API calls (first + critique)", len(seen), 2)
            crit_images = [p for p in seen[1]["input"] if p.get("type") == "image"]
            expect("refine: critique sends original drawing + 3-view preview", len(crit_images), 2)
            expect("refine: critique prompt mentions five worst things", "five worst things" in seen[1]["input"][0]["text"], True)

        # Graceful fallback: if critique fails, keep the valid first answer.
        seen.clear()
        mode[0] = "fail"
        with serving(RefiningDesigner(base, tile=160)) as port:
            status, body = post(port)
            expect("refine: critique failure falls back to first answer", (status, body), (200, design_text))

        # Direct two-stage POST /refine endpoint for async app correction.
        seen.clear()
        mode[0] = "ok"
        with serving(base) as port:
            # First call on stub server returns design_text; put a dummy entry in seen so stub returns refined_reply.
            seen.append({"dummy": True})
            payload = json.dumps({"drawing": base64.b64encode(PNG).decode(), "design": design_text}).encode("utf-8")
            status, body = post(port, body=payload, path="/refine", kind="application/json")
            expect("refine: POST /refine returns refined JSON", (status, body), (200, refined_reply))
            expect("refine: POST /refine rejects non-JSON", post(port, body=PNG, path="/refine", kind="image/png")[0], 415)
    finally:
        api.shutdown()
        api.server_close()


def main():
    log = io.StringIO()
    with contextlib.redirect_stdout(log), tempfile.TemporaryDirectory() as folder:
        check_requests()
        check_cli(Path(folder))
        check_api(Path(folder))
        check_hosted(Path(folder))
        check_refine(Path(folder))
        check_strangers(Path(folder))
        check_key()
    expect("no upstream text in the log", SECRET in log.getvalue(), False)
    expect("no key in the log", KEY in log.getvalue(), False)
    expect("no caller IP in the log", "203.0.113.42" in log.getvalue() or "198.51.100.7" in log.getvalue(), False)
    expect("tokens and price in the log", "3000 in (1000 cached), 1500 out, 500 thinking, about $0.0181. Today: 1 of 40" in log.getvalue(), True)


if __name__ == "__main__":
    main()
