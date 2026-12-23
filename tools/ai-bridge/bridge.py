#!/usr/bin/env python3
"""Design service for Inkweaver. See docs/ai-designer.md and docs/hosting.md.

python3 tools/ai-bridge/bridge.py          local: uses your signed-in Antigravity CLI
python3 tools/ai-bridge/bridge.py --api    local: asks the Gemini API with your keychain key
python3 tools/ai-bridge/bridge.py --fake   local: answers with a fixture and uses no quota
python3 tools/ai-bridge/bridge.py --hosted hosted: listens on PORT, env-only key and limits
"""
import argparse
import hashlib
import json
import os
import select
import socket
import threading
import time
from collections import deque
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from api_designer import MODELS, ApiDesigner, Ledger, read_key
from designer import Cancelled, CliDesigner, DesignError, FakeDesigner

MAX_PICTURE = 512 * 1024
PNG = b"\x89PNG\r\n\x1a\n"
FIXTURE = Path(__file__).resolve().parents[2] / "pico/app/src/test/resources/form/design-carp.json"
DEFAULT_HOSTED_CONCURRENT = 4
DEFAULT_HOSTED_PER_MINUTE = 6
DEFAULT_HOSTED_TOTAL_USD = 10.0


def _env_bool(name, default=False):
    val = os.environ.get(name)
    if val is None:
        return default
    return val.strip().lower() in ("1", "true", "yes", "on")


def _env_int(name, default):
    val = os.environ.get(name)
    return int(val) if val is not None and val.strip() != "" else default


def _env_float(name, default):
    val = os.environ.get(name)
    return float(val) if val is not None and val.strip() != "" else default


class RateLimiter:
    """In-memory per-caller 60-second sliding window. Stores only salted hashes, pruned continuously."""

    def __init__(self, limit_per_minute, window_sec=60.0):
        self.limit = int(limit_per_minute)
        self.window = float(window_sec)
        self._salt = os.urandom(16)
        self._lock = threading.Lock()
        self._hits = {}

    def allow(self, caller):
        if self.limit <= 0:
            return True
        key = hashlib.sha256(self._salt + caller.encode("utf-8", errors="ignore")).digest()
        now = time.monotonic()
        cutoff = now - self.window
        with self._lock:
            # Drop expired caller entries so memory stays bounded.
            stale = [k for k, q in self._hits.items() if not q or q[-1] < cutoff]
            for k in stale:
                del self._hits[k]
            q = self._hits.get(key)
            if q is None:
                q = deque()
                self._hits[key] = q
            while q and q[0] < cutoff:
                q.popleft()
            if len(q) >= self.limit:
                return False
            q.append(now)
            return True


class Bridge(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(
        self,
        port,
        designer,
        keep=None,
        host="127.0.0.1",
        hosted=False,
        max_concurrent=1,
        per_minute=0,
        paused=False,
    ):
        super().__init__((host, port), Handler)
        self.designer = designer
        self.keep = keep
        self.hosted = hosted
        self.paused = paused
        self.max_concurrent = max(1, int(max_concurrent))
        self.slots = threading.BoundedSemaphore(self.max_concurrent)
        self.rate = RateLimiter(per_minute)
        self._count_lock = threading.Lock()
        self._in_flight = 0

    def is_busy(self):
        with self._count_lock:
            return self._in_flight >= self.max_concurrent

    def acquire_slot(self):
        if not self.slots.acquire(blocking=False):
            return False
        with self._count_lock:
            self._in_flight += 1
        return True

    def release_slot(self):
        with self._count_lock:
            self._in_flight = max(0, self._in_flight - 1)
        self.slots.release()


class Handler(BaseHTTPRequestHandler):
    timeout = 10  # Seconds a client may stall while it sends.

    def log_message(self, *args):
        pass  # Never log request lines, headers, or caller addresses.

    def reply(self, status, body):
        data = body.encode("utf-8") if isinstance(body, str) else json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(data)
        self.close_connection = True

    def allowed_host(self):
        """In local mode, reject other host names so a web page cannot spend quota."""
        if self.server.hosted:
            return True
        return self.headers.get("Host", "").rsplit(":", 1)[0] in ("127.0.0.1", "localhost")

    def caller_address(self):
        forwarded = self.headers.get("X-Forwarded-For", "")
        if self.server.hosted and forwarded:
            return forwarded.split(",", 1)[0].strip()
        return self.client_address[0]

    def do_GET(self):
        if not self.allowed_host():
            self.reply(403, {"error": "forbidden"})
        elif self.path == "/health":
            body = {"status": "ok", "busy": self.server.is_busy()}
            if self.server.paused:
                body["paused"] = True
            self.reply(200, body)
        else:
            self.reply(404, {"error": "not_found"})

    def do_POST(self):
        start = time.monotonic()
        try:
            text, usage = self.answer()
            status, word = 200, "ok"
        except DesignError as e:
            text, usage, status, word = {"error": e.code}, {}, e.status, e.code
        except (Cancelled, TimeoutError, ConnectionError):
            self.close_connection = True
            print("cancelled after %.1f s" % (time.monotonic() - start), flush=True)
            return
        print("%s in %.1f s %s" % (word, time.monotonic() - start, json.dumps(usage) if usage else ""), flush=True)
        try:
            self.reply(status, text)
        except OSError:
            pass  # The app hung up while the answer was on its way.

    def answer(self):
        if not self.allowed_host():
            raise DesignError(403, "forbidden")
        if self.path != "/design":
            raise DesignError(404, "not_found")
        if self.server.paused:
            raise DesignError(503, "paused")
        # A page in a browser cannot send this type here without asking first, so it cannot spend quota.
        if self.headers.get("Content-Type") != "image/png":
            raise DesignError(415, "not_a_png")
        length = self.headers.get("Content-Length", "")
        if not (length.isascii() and length.isdigit()):
            raise DesignError(411, "length_required")
        if len(length) > 9 or int(length) > MAX_PICTURE:
            raise DesignError(413, "too_large")
        png = self.rfile.read(int(length))
        if len(png) != int(length) or not png.startswith(PNG):
            raise DesignError(400, "not_a_png")
        if not self.server.rate.allow(self.caller_address()):
            raise DesignError(429, "rate_limit")
        if not self.server.acquire_slot():
            raise DesignError(503, "busy")
        try:
            text, usage = self.server.designer.design(png, self.gone)
        finally:
            self.server.release_slot()
        if self.server.keep:
            name = time.strftime("%Y%m%d-%H%M%S")
            (self.server.keep / (name + ".png")).write_bytes(png)
            (self.server.keep / (name + ".json")).write_text(text, encoding="utf-8")
        return text, usage

    def gone(self):
        """True once the app has closed the connection, so that no quota is spent on a dropped drawing."""
        if not select.select([self.connection], [], [], 0)[0]:
            return False
        try:
            return self.connection.recv(1, socket.MSG_PEEK) == b""
        except OSError:
            return True


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--port", type=int, default=8787)
    p.add_argument("--model", default="gemini-helium-medium", help="model of the Antigravity CLI")
    p.add_argument("--limit", type=float, default=55, help="seconds before a run is stopped")
    p.add_argument("--keep", type=Path, help="debug: keep every drawing and answer in this folder (local only)")
    way = p.add_mutually_exclusive_group()
    way.add_argument("--api", action="store_true", help="local: ask the Gemini API")
    way.add_argument("--fake", action="store_true", help="local: answer with a fixture")
    way.add_argument("--hosted", action="store_true", help="hosted: env-only key and public safety limits")
    p.add_argument("--thinking", choices=("minimal", "low", "medium", "high"), default="low", help="thinking level of --api/--hosted")
    p.add_argument("--daily", type=int, default=40, help="most requests in one day")
    p.add_argument("--ledger", type=Path, default=Path.home() / ".inkweaver/gemini-usage.json", help="where usage counts are stored")
    p.add_argument("--fixture", default=FIXTURE, help="the answer of --fake")
    p.add_argument("--delay", type=float, default=3, help="seconds before --fake answers")
    a = p.parse_args()

    if a.hosted:
        if a.keep:
            raise SystemExit("STOP: --keep is disabled in --hosted mode.")
        port = _env_int("PORT", a.port)
        thinking = os.environ.get("THINKING_LEVEL", a.thinking).strip()
        if thinking not in ("minimal", "low", "medium", "high"):
            raise SystemExit("STOP: invalid THINKING_LEVEL.")
        limit = _env_float("REQUEST_LIMIT", a.limit)
        daily = _env_int("DAILY_LIMIT", a.daily)
        total_usd = _env_float("TOTAL_USD_LIMIT", DEFAULT_HOSTED_TOTAL_USD)
        ledger_path = Path(os.environ.get("LEDGER_PATH", str(a.ledger)))
        max_concurrent = _env_int("MAX_CONCURRENT", DEFAULT_HOSTED_CONCURRENT)
        per_minute = _env_int("MAX_PER_MINUTE", DEFAULT_HOSTED_PER_MINUTE)
        paused = _env_bool("SERVICE_PAUSED", False)
        designer = ApiDesigner(read_key(allow_keychain=False), thinking, limit, Ledger(ledger_path, daily, total_usd))
        host = "0.0.0.0"
        name = "hosted: %s, thinking %s, max=%d, rpm=%d, daily=%d, cap=$%.2f" % (
            ", ".join(m for m, *_ in MODELS), thinking, max_concurrent, per_minute, daily, total_usd,
        )
        server = Bridge(port, designer, keep=None, host=host, hosted=True,
                        max_concurrent=max_concurrent, per_minute=per_minute, paused=paused)
    else:
        if a.keep:
            a.keep.mkdir(parents=True, exist_ok=True)
        if a.fake:
            designer, name = FakeDesigner(a.fixture, a.delay), "fake"
        elif a.api:
            designer = ApiDesigner(read_key(allow_keychain=True), a.thinking, a.limit, Ledger(a.ledger, a.daily))
            name = "%s, thinking %s" % (", ".join(m for m, *_ in MODELS), a.thinking)
        else:
            designer, name = CliDesigner(a.model, a.limit), a.model
        server = Bridge(a.port, designer, keep=a.keep)
        host = "127.0.0.1"

    print("Inkweaver design bridge on http://%s:%d (%s)" % (host, server.server_port, name), flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
