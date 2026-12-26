#!/usr/bin/env python3
"""Design service for Inkweaver. See docs/ai-designer.md and docs/hosting.md.

python3 tools/ai-bridge/bridge.py          local: uses your signed-in Antigravity CLI
python3 tools/ai-bridge/bridge.py --api    local: asks the Gemini API with your keychain key
python3 tools/ai-bridge/bridge.py --fake   local: answers with a fixture and uses no quota
python3 tools/ai-bridge/bridge.py --hosted hosted: listens on PORT, env-only key and limits
"""
import argparse
import base64
import datetime
import hashlib
import ipaddress
import json
import os
import select
import socket
import struct
import sys
import threading
import time
import zlib
from collections import deque
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from api_designer import MODELS, ApiDesigner, Ledger, read_key
from designer import Cancelled, CliDesigner, DesignError, FakeDesigner
try:
    from preview_render import render_contact_sheet
    from refine import RefiningDesigner, extract_json_object, has_sculptable_geometry
except ImportError:
    render_contact_sheet = None
    RefiningDesigner = None
    extract_json_object = None
    has_sculptable_geometry = None

MAX_PICTURE = 512 * 1024
MAX_REFINE_BODY = 1_500_000
PNG = b"\x89PNG\r\n\x1a\n"
DEFAULT_HOSTED_CONCURRENT = 4
DEFAULT_HOSTED_PER_MINUTE = 4
DEFAULT_HOSTED_PER_DAY_CALLER = 12
DEFAULT_HOSTED_TOTAL_USD = 10.0
DEFAULT_MAX_CALLER_ENTRIES = 10_000
DEFAULT_HOSTED_CONNECTIONS = 32
DEFAULT_REQUEST_SECONDS = 30.0  # To send a whole request. The app's picture is a few dozen KB.
MAX_SIDE = 1024  # The app draws 768 by 640.
PNG_CHANNELS = {0: 1, 2: 3, 4: 2, 6: 4}


def whole_picture(png):
    """True for a complete 8-bit PNG of a drawing's size. Anything else would only cost money upstream."""
    if not png.startswith(PNG):
        return False
    at, shape, pixels = len(PNG), None, []
    while at + 12 <= len(png):
        size, kind = struct.unpack(">I4s", png[at:at + 8])
        data = png[at + 8:at + 8 + size]
        if len(data) != size or png[at + 8 + size:at + 12 + size] != struct.pack(">I", zlib.crc32(kind + data)):
            return False
        at += 12 + size
        if shape is None:
            if kind != b"IHDR" or size != 13:
                return False
            width, height, depth, colour, _, _, interlace = struct.unpack(">IIBBBBB", data)
            if not (0 < width <= MAX_SIDE and 0 < height <= MAX_SIDE) or depth != 8 or colour not in PNG_CHANNELS or interlace:
                return False
            shape = height * (1 + width * PNG_CHANNELS[colour])
        elif kind == b"IDAT":
            pixels.append(data)
        elif kind == b"IEND":
            # One byte more than expected is enough to know it is too much, however far it would inflate.
            try:
                return at == len(png) and len(zlib.decompressobj().decompress(b"".join(pixels), shape + 1)) == shape
            except zlib.error:
                return False
    return False


def network_of(address):
    """What the per-caller limits count: one IPv4 address, or one IPv6 /64, which a single household holds."""
    try:
        ip = ipaddress.ip_address(address.split("%", 1)[0])
    except ValueError:
        return address
    if ip.version == 4:
        return str(ip)
    return str(ip.ipv4_mapped or ipaddress.ip_network("%s/64" % ip, strict=False))


def default_fixture():
    """Resolved lazily so container deployments without repo paths never fail on import."""
    return Path(__file__).resolve().parents[2] / "pico/app/src/test/resources/form/design-carp.json"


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
    """In-memory per-caller minute and daily limits. Stores only salted SHA-256 hashes, capped and pruned."""

    def __init__(self, limit_per_minute, limit_per_day=0, max_entries=DEFAULT_MAX_CALLER_ENTRIES, window_sec=60.0):
        self.per_minute = int(limit_per_minute)
        self.per_day = int(limit_per_day)
        self.max_entries = max(1, int(max_entries))
        self.window = float(window_sec)
        self._salt = os.urandom(16)
        self._lock = threading.Lock()
        self._minute_hits = {}
        self._day = datetime.date.today().isoformat()
        self._day_hits = {}

    def allow(self, caller):
        """Returns None when allowed, or the error code ('rate_limit' or 'caller_daily_limit') when refused."""
        if self.per_minute <= 0 and self.per_day <= 0:
            return None
        key = hashlib.sha256(self._salt + caller.encode("utf-8", errors="ignore")).digest()
        now = time.monotonic()
        cutoff = now - self.window
        today = datetime.date.today().isoformat()
        with self._lock:
            if today != self._day:
                self._day = today
                self._day_hits.clear()

            if self.per_minute > 0:
                stale = [k for k, q in self._minute_hits.items() if not q or q[-1] < cutoff]
                for k in stale:
                    del self._minute_hits[k]
                q = self._minute_hits.get(key)
                if q is None and len(self._minute_hits) >= self.max_entries:
                    return "rate_limit"
                if q is not None:
                    while q and q[0] < cutoff:
                        q.popleft()
                    if len(q) >= self.per_minute:
                        return "rate_limit"

            if self.per_day > 0:
                used = self._day_hits.get(key, 0)
                if used == 0 and len(self._day_hits) >= self.max_entries:
                    return "caller_daily_limit"
                if used >= self.per_day:
                    return "caller_daily_limit"

            if self.per_minute > 0:
                self._minute_hits.setdefault(key, deque()).append(now)
            if self.per_day > 0:
                self._day_hits[key] = self._day_hits.get(key, 0) + 1
            return None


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
        per_day_caller=0,
        max_caller_entries=DEFAULT_MAX_CALLER_ENTRIES,
        client_ip_header="",
        paused=False,
        max_connections=DEFAULT_HOSTED_CONNECTIONS,
        request_seconds=DEFAULT_REQUEST_SECONDS,
    ):
        super().__init__((host, port), Handler)
        self.connections = threading.BoundedSemaphore(max(1, int(max_connections)))
        self.request_seconds = float(request_seconds)
        self.designer = designer
        self.keep = keep
        self.hosted = hosted
        self.paused = paused
        self.client_ip_header = client_ip_header.strip()
        self.max_concurrent = max(1, int(max_concurrent))
        self.slots = threading.BoundedSemaphore(self.max_concurrent)
        self.rate = RateLimiter(per_minute, per_day_caller, max_caller_entries)
        self._count_lock = threading.Lock()
        self._in_flight = 0

    def process_request(self, request, client_address):
        """Every open connection holds a thread, so a hosted service takes only so many."""
        if not self.hosted:
            super().process_request(request, client_address)
        elif not self.connections.acquire(blocking=False):
            self.shutdown_request(request)
        else:
            try:
                super().process_request(request, client_address)
            except BaseException:
                self.connections.release()
                raise

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            if self.hosted:
                self.connections.release()

    def handle_error(self, request, client_address):
        # The default report names the caller's address.
        print("request failed: %s" % type(sys.exc_info()[1]).__name__, flush=True)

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

    def setup(self):
        super().setup()
        self.deadline = None
        if self.server.hosted:
            # The socket timeout starts again with every byte; this one is for the request as a whole.
            self.deadline = threading.Timer(self.server.request_seconds, self.stop_reading)
            self.deadline.daemon = True
            self.deadline.start()

    def stop_reading(self):
        try:
            self.connection.shutdown(socket.SHUT_RD)
        except OSError:
            pass

    def received(self):
        if self.deadline:
            self.deadline.cancel()

    def finish(self):
        self.received()
        super().finish()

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
        """Trusts only the configured host proxy header; otherwise uses the TCP peer address."""
        hdr = self.server.client_ip_header
        if self.server.hosted and hdr:
            raw = self.headers.get(hdr, "").strip()
            if raw:
                # For comma-separated proxy chains, the rightmost value is appended by the host proxy.
                return network_of(raw.rsplit(",", 1)[-1].strip())
        return network_of(self.client_address[0])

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
        # The app never calls /refine, and its free text would be paid for beyond the reserved price.
        if self.path == "/refine" and not self.server.hosted:
            return self.answer_refine()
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
        self.received()
        if len(png) != int(length) or not png.startswith(PNG) or (self.server.hosted and not whole_picture(png)):
            raise DesignError(400, "not_a_png")
        refusal = self.server.rate.allow(self.caller_address())
        if refusal:
            raise DesignError(429, refusal)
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

    def answer_refine(self):
        """Second-stage endpoint so the app can display the first answer while refining it (IW-65)."""
        if self.server.paused:
            raise DesignError(503, "paused")
        if render_contact_sheet is None or not hasattr(self.server.designer, "refine"):
            raise DesignError(404, "not_supported")
        ctype = (self.headers.get("Content-Type") or "").split(";", 1)[0].strip().lower()
        if ctype != "application/json":
            raise DesignError(415, "not_json")
        length = self.headers.get("Content-Length", "")
        if not (length.isascii() and length.isdigit()):
            raise DesignError(411, "length_required")
        if len(length) > 9 or int(length) > MAX_REFINE_BODY:
            raise DesignError(413, "too_large")
        raw = self.rfile.read(int(length))
        try:
            payload = json.loads(raw.decode("utf-8"))
            png = base64.b64decode(payload["drawing"], validate=True)
            first_json = payload["design"] if isinstance(payload["design"], str) else json.dumps(payload["design"])
        except Exception:
            raise DesignError(400, "bad_refine_payload")
        if len(png) > MAX_PICTURE or not png.startswith(PNG):
            raise DesignError(400, "not_a_png")
        parsed = extract_json_object(first_json)
        if not has_sculptable_geometry(parsed):
            raise DesignError(400, "empty_design")
        refusal = self.server.rate.allow(self.caller_address())
        if refusal:
            raise DesignError(429, refusal)
        if not self.server.acquire_slot():
            raise DesignError(503, "busy")
        try:
            t0 = time.monotonic()
            preview = render_contact_sheet(parsed)
            render_ms = round((time.monotonic() - t0) * 1000.0, 1)
            text, usage = self.server.designer.refine(png, first_json, preview, self.gone)
            usage = dict(usage, render_ms=render_ms, preview_bytes=len(preview))
        finally:
            self.server.release_slot()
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
    p.add_argument("--limit", type=float, default=115, help="seconds before a run is stopped")
    p.add_argument("--keep", type=Path, help="debug: keep every drawing and answer in this folder (local only)")
    way = p.add_mutually_exclusive_group()
    way.add_argument("--api", action="store_true", help="local: ask the Gemini API")
    way.add_argument("--fake", action="store_true", help="local: answer with a fixture")
    way.add_argument("--hosted", action="store_true", help="hosted: env-only key and public safety limits")
    p.add_argument("--thinking", choices=("minimal", "low", "medium", "high"), default="medium", help="thinking level of --api/--hosted")
    p.add_argument("--daily", type=int, default=40, help="most requests in one day")
    p.add_argument("--ledger", type=Path, default=Path.home() / ".inkweaver/gemini-usage.json", help="where usage counts are stored")
    p.add_argument("--fixture", default=None, help="the answer of --fake")
    p.add_argument("--delay", type=float, default=3, help="seconds before --fake answers")
    p.add_argument("--refine", action="store_true", help="experimental: render 3 views offline and send one critique pass (IW-65)")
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
        per_day_caller = _env_int("MAX_PER_DAY_PER_CALLER", DEFAULT_HOSTED_PER_DAY_CALLER)
        max_caller_entries = _env_int("MAX_CALLER_ENTRIES", DEFAULT_MAX_CALLER_ENTRIES)
        client_ip_header = os.environ.get("CLIENT_IP_HEADER", "").strip()
        paused = _env_bool("SERVICE_PAUSED", False)
        designer = ApiDesigner(read_key(allow_keychain=False), thinking, limit, Ledger(ledger_path, daily, total_usd))
        host = "0.0.0.0"
        name = "hosted: %s, thinking %s, max=%d, rpm=%d, cpd=%d, daily=%d, cap=$%.2f" % (
            ", ".join(m for m, *_ in MODELS), thinking, max_concurrent, per_minute, per_day_caller, daily, total_usd,
        )
        server = Bridge(port, designer, keep=None, host=host, hosted=True,
                        max_concurrent=max_concurrent, per_minute=per_minute,
                        per_day_caller=per_day_caller, max_caller_entries=max_caller_entries,
                        client_ip_header=client_ip_header, paused=paused)
    else:
        if a.keep:
            a.keep.mkdir(parents=True, exist_ok=True)
        if a.fake:
            designer, name = FakeDesigner(a.fixture or default_fixture(), a.delay), "fake"
        elif a.api:
            designer = ApiDesigner(read_key(allow_keychain=True), a.thinking, a.limit, Ledger(a.ledger, a.daily))
            name = "%s, thinking %s" % (", ".join(m for m, *_ in MODELS), a.thinking)
        else:
            designer, name = CliDesigner(a.model, a.limit), a.model
        if a.refine and RefiningDesigner is not None and hasattr(designer, "refine"):
            designer = RefiningDesigner(designer)
            name += ", +refine"
        server = Bridge(a.port, designer, keep=a.keep)
        host = "127.0.0.1"

    print("Inkweaver design bridge on http://%s:%d (%s)" % (host, server.server_port, name), flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
