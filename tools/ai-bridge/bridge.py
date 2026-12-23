#!/usr/bin/env python3
"""Local design service for Inkweaver. See docs/ai-designer.md.

python3 tools/ai-bridge/bridge.py          uses your own signed-in Antigravity CLI
python3 tools/ai-bridge/bridge.py --api    asks the Gemini API with your key; every answer costs money
python3 tools/ai-bridge/bridge.py --fake   answers with a fixture and uses no quota
"""
import argparse
import json
import select
import socket
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from api_designer import MODELS, ApiDesigner, Ledger, read_key
from designer import Cancelled, CliDesigner, DesignError, FakeDesigner

MAX_PICTURE = 512 * 1024
PNG = b"\x89PNG\r\n\x1a\n"
FIXTURE = Path(__file__).resolve().parents[2] / "pico/app/src/test/resources/form/design-carp.json"


class Bridge(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, port, designer, keep=None):
        super().__init__(("127.0.0.1", port), Handler)
        self.designer, self.keep = designer, keep
        self.slot = threading.Lock()


class Handler(BaseHTTPRequestHandler):
    timeout = 10  # Seconds a client may stall while it sends.

    def log_message(self, *args):
        pass  # The default log prints request lines from outside.

    def reply(self, status, body):
        data = body.encode("utf-8") if isinstance(body, str) else json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(data)
        self.close_connection = True

    def local(self):
        """A web page that points its own name at this computer still sends that name."""
        return self.headers.get("Host", "").rsplit(":", 1)[0] in ("127.0.0.1", "localhost")

    def do_GET(self):
        if not self.local():
            self.reply(403, {"error": "forbidden"})
        elif self.path == "/health":
            self.reply(200, {"status": "ok", "busy": self.server.slot.locked()})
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
        if not self.local():
            raise DesignError(403, "forbidden")
        if self.path != "/design":
            raise DesignError(404, "not_found")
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
        if not self.server.slot.acquire(blocking=False):
            raise DesignError(503, "busy")
        try:
            text, usage = self.server.designer.design(png, self.gone)
        finally:
            self.server.slot.release()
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
    p.add_argument("--keep", type=Path, help="debug: keep every drawing and answer in this folder")
    way = p.add_mutually_exclusive_group()
    way.add_argument("--api", action="store_true", help="ask the Gemini API")
    way.add_argument("--fake", action="store_true", help="answer with a fixture")
    p.add_argument("--thinking", choices=("minimal", "low", "medium", "high"), default="low", help="thinking level of --api")
    p.add_argument("--daily", type=int, default=40, help="most requests of --api in one day")
    p.add_argument("--ledger", type=Path, default=Path.home() / ".inkweaver/gemini-usage.json", help="where --api counts them")
    p.add_argument("--fixture", default=FIXTURE, help="the answer of --fake")
    p.add_argument("--delay", type=float, default=3, help="seconds before --fake answers")
    a = p.parse_args()
    if a.keep:
        a.keep.mkdir(parents=True, exist_ok=True)
    if a.fake:
        designer, name = FakeDesigner(a.fixture, a.delay), "fake"
    elif a.api:
        designer, name = ApiDesigner(read_key(), a.thinking, a.limit, Ledger(a.ledger, a.daily)), "%s, thinking %s" % (", ".join(m for m, *_ in MODELS), a.thinking)
    else:
        designer, name = CliDesigner(a.model, a.limit), a.model
    server = Bridge(a.port, designer, a.keep)
    print("Inkweaver design bridge on http://127.0.0.1:%d (%s)" % (server.server_port, name), flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
